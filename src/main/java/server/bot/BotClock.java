package server.bot;

/** The bot's wall clock; tests swap in a manual one so sims run without sleeping. */
public final class BotClock {
    private static volatile boolean manual;
    private static volatile long t;

    private BotClock() {
    }

    public static long now() {
        return manual ? t : System.currentTimeMillis();
    }

    public static void useManual(long start) {
        t = start;
        manual = true;
    }

    public static void advance(long ms) {
        t += ms;
    }

    public static void useSystem() {
        manual = false;
    }
}
