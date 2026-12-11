package server.bot.brain;

import client.Character;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.bot.BotUptime;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** What each bot remembers of each real player (bot_player): trades, help, kill steals, a short score. Loaded per player once, written behind. */
public final class BotRelation {
    private static final Logger log = LoggerFactory.getLogger(BotRelation.class);

    // behaviour, not game data
    public static final int FRIEND = 3, SCAMMER_STRIKES = 2, SCORE_MAX = 10;
    private static final String[] REFUSE = {"no", "lol no", "not trading w u", "nope, not u", "no thx"};

    public enum Event {
        FAIR_DEAL(1, "you made a fair deal with him", 6), GIFT(1, "he gave you a gift", 6), HELPED_HIM(1, "you helped him", 5), HELPED_ME(1, "he helped you", 6),
        LOWBALL(-1, "he lowballed you", 5), KS(-1, "he stole your kill", 5), SCAM(-2, "he tried to scam you", 9);

        final int score, importance;
        final String memory;

        Event(int score, String memory, int importance) {
            this.score = score;
            this.memory = memory;
            this.importance = importance;
        }
    }

    public record Row(String name, long firstMet, long lastSeen, int deals, long mesos, long lastPrice, long gifted,
                      int fair, int scammy, int lowballed, int helpedHim, int helpedMe, int ks, int score) {
        public static final Row NONE = new Row("", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

        public boolean known() {
            return firstMet > 0;
        }

        public boolean friend() {
            return score >= FRIEND && scammy == 0;
        }

        public boolean scammer() {
            return scammy >= SCAMMER_STRIKES;
        }

        Row with(Event e, long now) {
            int s = Math.max(-SCORE_MAX, Math.min(SCORE_MAX, score + e.score));
            return switch (e) {
                case FAIR_DEAL -> new Row(name, firstMet, now, deals, mesos, lastPrice, gifted, fair + 1, scammy, lowballed, helpedHim, helpedMe, ks, s);
                case GIFT -> new Row(name, firstMet, now, deals, mesos, lastPrice, gifted, fair, scammy, lowballed, helpedHim, helpedMe, ks, s);
                case HELPED_HIM -> new Row(name, firstMet, now, deals, mesos, lastPrice, gifted, fair, scammy, lowballed, helpedHim + 1, helpedMe, ks, s);
                case HELPED_ME -> new Row(name, firstMet, now, deals, mesos, lastPrice, gifted, fair, scammy, lowballed, helpedHim, helpedMe + 1, ks, s);
                case LOWBALL -> new Row(name, firstMet, now, deals, mesos, lastPrice, gifted, fair, scammy, lowballed + 1, helpedHim, helpedMe, ks, s);
                case KS -> new Row(name, firstMet, now, deals, mesos, lastPrice, gifted, fair, scammy, lowballed, helpedHim, helpedMe, ks + 1, s);
                case SCAM -> new Row(name, firstMet, now, deals, mesos, lastPrice, gifted, fair, scammy + 1, lowballed, helpedHim, helpedMe, ks, s);
            };
        }

        /** One short line of true facts for the model prompt; empty when he does not know him. */
        public String line(long now) {
            if (!known()) {
                return "";
            }
            List<String> p = new ArrayList<>();
            p.add(name.isEmpty() ? "you have met" : name);
            long days = Math.max(0, (Math.min(now, BotUptime.now()) - lastSeen) / 86_400_000L); // lastSeen is in up-time
            p.add(days == 0 ? "seen today" : "last seen " + days + (days == 1 ? " day ago" : " days ago"));
            p.add(scammer() ? "he tried to scam you" : friend() ? "a friend" : score < 0 ? "you do not like him" : "ok");
            if (fair > 0) {
                p.add(fair + (fair == 1 ? " fair trade" : " fair trades"));
            }
            if (lowballed > 0) {
                p.add("he lowballs");
            }
            if (helpedHim > 0) {
                p.add("you helped him");
            }
            if (helpedMe > 0) {
                p.add("he helped you");
            }
            if (ks > 0) {
                p.add("he steals your kills");
            }
            return "You know him: " + String.join("; ", p) + ".";
        }
    }

    /** Tests replace it to run the writes at once. */
    static Executor writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-relation");
        t.setDaemon(true);
        return t;
    });

    private static final Map<Long, Row> CACHE = new ConcurrentHashMap<>();
    private static final Set<Integer> LOADED = ConcurrentHashMap.newKeySet();

    private BotRelation() {
    }

    private static long key(int botId, int playerId) {
        return ((long) botId << 32) | (playerId & 0xffffffffL);
    }

    /** A restart or a test. */
    public static void clear() {
        CACHE.clear();
        LOADED.clear();
    }

    public static String refusal(Random r) {
        return REFUSE[r.nextInt(REFUSE.length)];
    }

    /** Waits for the player's rows on first use, except on a tick thread, which gets NONE until the background read is in; for the deal and chat threads. */
    public static Row get(int botId, int playerId) {
        if (!LOADED.contains(playerId) && Thread.currentThread().getName().startsWith("bot-tick")) {
            writer.execute(() -> ensure(playerId));
            return Row.NONE;
        }
        return load(botId, playerId);
    }

    /** What a change builds on: always the stored row, so a write never starts from a default. */
    private static Row load(int botId, int playerId) {
        ensure(playerId);
        return CACHE.getOrDefault(key(botId, playerId), Row.NONE);
    }

    /** Never waits: the tick thread. Unknown until the player's rows are in. */
    public static Row peek(int botId, int playerId) {
        if (!LOADED.contains(playerId)) {
            writer.execute(() -> ensure(playerId));
            return Row.NONE;
        }
        return CACHE.getOrDefault(key(botId, playerId), Row.NONE);
    }

    /** Bots that know this player (a row in his cache); never waits. */
    public static List<Integer> knownBots(int playerId) {
        if (!LOADED.contains(playerId)) {
            writer.execute(() -> ensure(playerId));
            return List.of();
        }
        List<Integer> out = new ArrayList<>();
        CACHE.forEach((k, r) -> {
            if ((int) (k & 0xffffffffL) == playerId && r.known()) {
                out.add((int) (k >>> 32));
            }
        });
        return out;
    }

    public static Row note(int botId, Character player, Event e) {
        int was = load(botId, player.getId()).score();
        Row n = change(botId, player, row -> row.with(e, BotUptime.now()));
        BotMemory.add(botId, player.getId(), e == Event.SCAM ? BotMemory.Kind.RUDE : BotMemory.Kind.KIND, e.memory, e.importance);
        server.bot.life.BotRep.spread(botId, player, e);
        server.bot.BotTalk.emit(botId, player.getId(), player.getMapId(), server.bot.BotTalk.Kind.RELATION, server.bot.BotTalk.Chan.WORLD, n.score() - was, n.score(), 0,
                e.name().toLowerCase() + ": score " + was + " -> " + n.score() + (n.scammer() ? ", scammer" : n.friend() ? ", friend" : ""), null);
        return n;
    }

    /** What the deal engine remembers; saved only when it changed. */
    public static void deals(int botId, Character player, int deals, long mesos, long lastPrice, long gifted) {
        Row old = load(botId, player.getId());
        if (old.deals() == deals && old.mesos() == mesos && old.lastPrice() == lastPrice && old.gifted() == gifted || deals == 0 && gifted == 0 && !old.known()) {
            return;
        }
        if (deals > old.deals()) {
            BotMemory.add(botId, player.getId(), BotMemory.Kind.DEAL, "deal " + deals + " with him: " + Math.max(0, mesos - old.mesos()) + " mesos, last price " + lastPrice, 6);
        }
        change(botId, player, r -> new Row(r.name(), r.firstMet(), BotUptime.now(), deals, mesos, lastPrice, gifted, r.fair(), r.scammy(), r.lowballed(), r.helpedHim(), r.helpedMe(), r.ks(), r.score()));
    }

    /** He talked with this player: a first talk makes him known (name, first met), a later one moves last-seen. */
    public static void meet(int botId, Character player) {
        if (load(botId, player.getId()).known()) {
            seen(botId, player.getId());
        } else {
            change(botId, player, r -> r);
        }
    }

    /** He was seen: last-seen moves only for someone already known. */
    public static void seen(int botId, int playerId) {
        Row r = load(botId, playerId);
        long now = BotUptime.now();
        if (r.known() && now - r.lastSeen() > 3_600_000L) {
            Row n = new Row(r.name(), r.firstMet(), now, r.deals(), r.mesos(), r.lastPrice(), r.gifted(), r.fair(), r.scammy(), r.lowballed(), r.helpedHim(), r.helpedMe(), r.ks(), r.score());
            CACHE.put(key(botId, playerId), n);
            save(botId, playerId, n);
        }
    }

    private static Row change(int botId, Character player, java.util.function.UnaryOperator<Row> f) {
        Row old = load(botId, player.getId());
        long now = BotUptime.now();
        Row base = old.known() ? old : new Row(player.getName(), now, now, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        Row n = f.apply(base);
        n = new Row(player.getName(), n.firstMet(), n.lastSeen(), n.deals(), n.mesos(), n.lastPrice(), n.gifted(), n.fair(), n.scammy(), n.lowballed(), n.helpedHim(), n.helpedMe(), n.ks(), n.score());
        CACHE.put(key(botId, player.getId()), n);
        save(botId, player.getId(), n);
        return n;
    }

    private static synchronized void ensure(int playerId) {
        if (LOADED.contains(playerId)) {
            return;
        }
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT bot_id, name, first_met, last_seen, deals, mesos, last_price, gifted, fair, scammy, lowballed, helped_him, helped_me, ks, score FROM bot_player WHERE player_id = ?")) {
            ps.setInt(1, playerId);
            try (ResultSet rs = ps.executeQuery()) {
                long now = BotUptime.now();
                while (rs.next()) {
                    long met = Math.min(rs.getLong(3), now), last = Math.min(rs.getLong(4), now); // a wall-clock stamp from before the up-time clock counts as fresh
                    Row r = new Row(rs.getString(2), met, last, rs.getInt(5), rs.getLong(6), rs.getLong(7), rs.getLong(8),
                            rs.getInt(9), rs.getInt(10), rs.getInt(11), rs.getInt(12), rs.getInt(13), rs.getInt(14), rs.getInt(15));
                    if (CACHE.putIfAbsent(key(rs.getInt(1), playerId), r) == null && last != rs.getLong(4)) {
                        save(rs.getInt(1), playerId, r);
                    }
                }
            }
            LOADED.add(playerId);
        } catch (SQLException | RuntimeException e) {
            log.debug("bot_player not read for {}: {}", playerId, e.toString());
        }
    }

    private static void save(int botId, int playerId, Row r) {
        writer.execute(() -> {
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("INSERT INTO bot_player (bot_id, player_id, name, first_met, last_seen, deals, mesos, last_price, gifted, fair, scammy, lowballed, helped_him, helped_me, ks, score) "
                         + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE name = VALUES(name), last_seen = VALUES(last_seen), deals = VALUES(deals), mesos = VALUES(mesos), last_price = VALUES(last_price), "
                         + "gifted = VALUES(gifted), fair = VALUES(fair), scammy = VALUES(scammy), lowballed = VALUES(lowballed), helped_him = VALUES(helped_him), helped_me = VALUES(helped_me), ks = VALUES(ks), score = VALUES(score)")) {
                ps.setInt(1, botId);
                ps.setInt(2, playerId);
                ps.setString(3, r.name());
                ps.setLong(4, r.firstMet());
                ps.setLong(5, r.lastSeen());
                ps.setInt(6, r.deals());
                ps.setLong(7, r.mesos());
                ps.setLong(8, r.lastPrice());
                ps.setLong(9, r.gifted());
                ps.setInt(10, r.fair());
                ps.setInt(11, r.scammy());
                ps.setInt(12, r.lowballed());
                ps.setInt(13, r.helpedHim());
                ps.setInt(14, r.helpedMe());
                ps.setInt(15, r.ks());
                ps.setInt(16, r.score());
                ps.executeUpdate();
            } catch (SQLException | RuntimeException e) {
                log.warn("[bot {}] bot_player not saved for {}: {}", botId, playerId, e.toString());
            }
        });
    }
}
