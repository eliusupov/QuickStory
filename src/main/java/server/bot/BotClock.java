package server.bot;

/** The bot's wall clock; tests swap in a manual one so sims run without sleeping. */
public final class BotClock {
    private static volatile boolean manual;
    private static volatile long t;

    private BotClock() {
    }

    /** A sim's fake clock: nothing waits on the wall clock. */
    public static boolean manual() {
        return manual;
    }

    public static long now() {
        return manual ? t : System.currentTimeMillis();
    }

    public static void useManual(long start) {
        t = Math.max(start, t); // never back: static bot timers (heal gap, retry) keep earlier sims' stamps
        manual = true;
    }

    public static void advance(long ms) {
        t += ms;
        server.TimerManager.getInstance().runDue(); // a sim's server timers (TimerManager.useSimClock) move with it
    }

    public static void useSystem() {
        manual = false;
    }
}
