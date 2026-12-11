package server.bot.shop;

import server.bot.BotClock;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Mesos a bot has promised and set aside (an agreed deal, a crafting project): BotPlan.reserve counts them, so ten promises cannot spend the same money. A hold ends when released or at its expiry. */
public final class BotBudget {
    private record Hold(long amount, long until) {
    }

    private static final Map<Integer, Map<Object, Hold>> HOLDS = new ConcurrentHashMap<>();

    private BotBudget() {
    }

    /** Sets `amount` aside under `key` (a second hold under the same key replaces the first) until `until` (BotClock ms). */
    public static void hold(int botId, Object key, long amount, long until) {
        HOLDS.computeIfAbsent(botId, k -> new ConcurrentHashMap<>()).put(key, new Hold(Math.max(0, amount), until));
    }

    public static void release(int botId, Object key) {
        Map<Object, Hold> m = HOLDS.get(botId);
        if (m != null) {
            m.remove(key);
        }
    }

    /** Mesos set aside now. */
    public static long held(int botId) {
        Map<Object, Hold> m = HOLDS.get(botId);
        if (m == null) {
            return 0;
        }
        long now = BotClock.now();
        m.values().removeIf(h -> h.until() <= now);
        return m.values().stream().mapToLong(Hold::amount).sum();
    }

    /** What one hold sets aside, 0 if none. */
    public static long held(int botId, Object key) {
        Map<Object, Hold> m = HOLDS.get(botId);
        Hold h = m == null ? null : m.get(key);
        return h == null || h.until() <= BotClock.now() ? 0 : h.amount();
    }

    static void reset() {
        HOLDS.clear();
    }
}
