package server.bot.shop;

import client.Character;
import constants.game.ExpTable;
import server.bot.Bot;
import server.bot.BotEvents;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** owner: a bot looks ahead in time, not levels: from the server's minutes per level and his own pace against them (LEVEL events), the play hours until he reaches a level. */
public final class BotPace {
    private static final double KEEP = 0.9; // the moving average: weight of what was known before a new level-up
    private static final Map<Integer, Double> PER_LEVEL = new ConcurrentHashMap<>(); // level reached -> the server's minutes for it
    private static final Map<Integer, Double> PACE = new ConcurrentHashMap<>(); // char id -> his minutes over the server's at the same levels
    private static volatile boolean loaded;
    private static final java.util.concurrent.atomic.AtomicBoolean STARTED = new java.util.concurrent.atomic.AtomicBoolean();

    private BotPace() {
    }

    /** He reached `level` after `mins` minutes of play on the level before. */
    public static void level(int charId, int level, int mins) {
        if (!ready() || mins <= 0) { // before the read is in: the LEVEL event is in bot_event, read at the next start
            return;
        }
        double server = PER_LEVEL.merge(level, (double) mins, (old, x) -> KEEP * old + (1 - KEEP) * x);
        PACE.merge(charId, mins / server, (old, x) -> KEEP * old + (1 - KEEP) * x);
    }

    /** Play hours until he is `level`: 0 when he is there, infinite while nobody has levelled yet. */
    public static double hoursTo(Character c, int level) {
        if (level <= c.getLevel()) {
            return 0;
        }
        if (!ready() || Double.isInfinite(minutes(c.getLevel() + 1))) {
            return Double.POSITIVE_INFINITY;
        }
        double mins = 0;
        for (int l = c.getLevel() + 1; l <= level; l++) {
            mins += minutes(l);
        }
        double done = Math.min(1, c.getExp() / (double) Math.max(1, ExpTable.getExpNeededForLevel(c.getLevel())));
        return (mins - done * minutes(c.getLevel() + 1)) * PACE.getOrDefault(c.getId(), 1.0) / 60;
    }

    // ponytail: a level nobody has reached yet takes as long as the nearest one below; scale by the exp table if high levels read too cheap
    private static double minutes(int level) {
        for (int l = level; l > 0; l--) {
            Double m = PER_LEVEL.get(l);
            if (m != null) {
                return m;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    static void clear() {
        PER_LEVEL.clear();
        PACE.clear();
        loaded = true;
    }

    /** True once the server's pace is read; the first call starts the read (11-43 s on bot_event) on its own thread: a tick never waits on it. */
    private static boolean ready() {
        if (!loaded && STARTED.compareAndSet(false, true)) {
            Thread t = new Thread(BotPace::load, "bot-pace");
            t.setDaemon(true);
            t.start();
        }
        return loaded;
    }

    private static void load() {
        synchronized (BotPace.class) {
            if (loaded) {
                return;
            }
            Map<Integer, double[]> lv = new HashMap<>();
            Map<Integer, Map<Integer, Integer>> mine = new HashMap<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT char_id, a, b FROM bot_event WHERE kind = ? AND b > 0 ORDER BY id DESC LIMIT 200000")) {
                ps.setInt(1, BotEvents.Kind.LEVEL.ordinal());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        double[] s = lv.computeIfAbsent(rs.getInt(2), k -> new double[2]);
                        s[0] += rs.getInt(3);
                        s[1]++;
                        mine.computeIfAbsent(rs.getInt(1), k -> new HashMap<>()).put(rs.getInt(2), rs.getInt(3));
                    }
                }
            } catch (SQLException | RuntimeException e) {
                Bot.log.warn("[bot] level pace not loaded: {}", e.toString());
                loaded = true;
                return;
            }
            lv.forEach((level, s) -> PER_LEVEL.put(level, s[0] / s[1]));
            mine.forEach((id, levels) -> PACE.put(id, levels.entrySet().stream().mapToDouble(e -> e.getValue() / PER_LEVEL.get(e.getKey())).average().orElse(1)));
            loaded = true;
        }
    }
}
