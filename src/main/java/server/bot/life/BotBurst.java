package server.bot.life;

import java.util.Random;

/** How players spam chat: a burst of 3-6 lines a few seconds apart, then a long pause. */
public final class BotBurst {
    public static final int MIN_LINES = 3, MAX_LINES = 6;
    public static final long LINE_MIN_MS = 3000, LINE_MAX_MS = 6000, PAUSE_MIN_MS = 20_000, PAUSE_MAX_MS = 60_000;

    private int left;

    /** True before the first line of a burst. */
    public boolean starts() {
        return left == 0;
    }

    /** One line was said: the ms until the next. */
    public long said(Random rnd) {
        left = left == 0 ? MIN_LINES + rnd.nextInt(MAX_LINES - MIN_LINES + 1) : left;
        left--;
        return left == 0 ? span(PAUSE_MIN_MS, PAUSE_MAX_MS, rnd) : span(LINE_MIN_MS, LINE_MAX_MS, rnd);
    }

    private static long span(long lo, long hi, Random rnd) {
        return lo + (long) (rnd.nextDouble() * (hi - lo));
    }
}
