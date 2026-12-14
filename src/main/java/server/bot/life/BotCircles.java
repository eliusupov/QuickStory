package server.bot.life;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bot friendships (I5): stable circles of 3-5 bots, the same every time. A bot's circle is the bots whose seed bucket is his: the bucket mixes the player type, the level band and the
 * home map his history gives (his id's hash picks the map among his level band's). No state, so it survives restarts. Circle mates on one map chat to each other where a real player can see.
 */
public final class BotCircles {
    // behaviour, not game data
    static final int LEVEL_BAND = 10, BUCKETS = 6; // about 4 bots of one type and level band share a bucket
    static final long CHAT_GAP_MS = 6 * 60_000L;
    static final int CHAT_PCT = 20;

    private static final Map<Long, Long> LAST = new ConcurrentHashMap<>();

    private BotCircles() {
    }

    static void clear() {
        LAST.clear();
    }

    /** The circle key: same player type, same level band, and one of BUCKETS buckets of the id hash. */
    static long circle(int id, int level) {
        return ((level / LEVEL_BAND) * 8L + BotPersona.of(id).type().ordinal()) * BUCKETS + Math.floorMod(mix(id), BUCKETS);
    }

    private static int mix(long x) {
        long h = x * 0x9E3779B97F4A7C15L;
        return (int) (h ^ (h >>> 32));
    }

    /** True when the two are in one circle (given their levels). */
    static boolean mates(int a, int levelA, int b, int levelB) {
        return a != b && circle(a, levelA) == circle(b, levelB);
    }

    /** Ties of one party member: the circle mates among the others. */
    public static int tie(int id, List<Integer> party) {
        return levels.tie(id, party);
    }

    /** Who knows a bot's level; the server fills it, tests stub it. */
    interface Levels {
        int tie(int id, List<Integer> party);
    }

    static volatile Levels levels = (id, party) -> {
        server.bot.Bot me = server.bot.BotRoster.BOTS.get(id);
        int n = 0;
        for (int o : party) {
            server.bot.Bot b = server.bot.BotRoster.BOTS.get(o);
            if (me != null && b != null && me.bot() != null && b.bot() != null && mates(id, me.bot().getLevel(), o, b.bot().getLevel())) {
                n++;
            }
        }
        return n;
    };

    private static final String[][] TALK = {
            {"gg this map is easy", "yea so many mobs", "need pots soon"},
            {"lets go to another map?", "brb need to sell", "ok follow me"},
            {"lol", "nice one", "u lvl yet?", "almost lvl"}};

    /** A line of their small talk. */
    public static boolean smallTalk(String line) {
        for (String[] pool : TALK) {
            if (java.util.Arrays.asList(pool).contains(line)) {
                return true;
            }
        }
        return false;
    }

    /** Two circle mates on a screen with a real player may chat: one says a line to the other, rarely. */
    static void chat(BotSocialLife.Who p, List<BotSocialLife.Who> screen, Random r, long now, List<BotSocialLife.Act> out) {
        if (screen.size() < 2 || r.nextInt(100) >= CHAT_PCT) {
            return;
        }
        List<BotSocialLife.Who> free = new ArrayList<>(screen.stream().filter(BotSocialLife.Who::free).toList());
        for (int i = 0; i < free.size(); i++) {
            for (int j = i + 1; j < free.size(); j++) {
                BotSocialLife.Who a = free.get(i), b = free.get(j);
                long c = circle(a.id(), a.level());
                Long last = LAST.get(c);
                if (c == circle(b.id(), b.level()) && (last == null || now - last >= CHAT_GAP_MS)) {
                    LAST.put(c, now);
                    String[] pool = TALK[r.nextInt(TALK.length)];
                    out.add(new BotSocialLife.Act(a.id(), p.id(), false, BotSocialLife.pick(pool, r), "circle chat"));
                    return;
                }
            }
        }
    }
}
