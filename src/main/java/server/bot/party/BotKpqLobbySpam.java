package server.bot.party;

import java.util.Random;

/** A lobby bot's chat the way players spam it: a burst of 3-6 lines a few seconds apart, a pause, then again. */
final class BotKpqLobbySpam {
    static final int MIN_LINES = 3, MAX_LINES = 6;
    static final long LINE_MIN_MS = 3000, LINE_MAX_MS = 6000, PAUSE_MIN_MS = 20_000, PAUSE_MAX_MS = 60_000, FIRST_MAX_MS = 30_000;
    private static final int LEADER_PCT = 30, REPEAT_PCT = 30, TYPO_PCT = 12;

    // %1$s job, %2$d level, %3$d-%4$d level band, %5$s a job he wants
    private static final String[] JOINER = {"LF KPQ lv %2$d %1$s", "lvl %2$d %1$s lf kpq pls inv", "anyone kpq?", "plz inv me kpq T_T", "kpq?",
            "lv%2$d %1$s lf kpq", "%1$s %2$d lf kpq pls inv", "any kpq party? lv %2$d %1$s", "inv me kpq pls", "lf kpq party %2$d %1$s"};
    private static final String[] LEADER = {"kpq lf 1 more!!", "need 2 for kpq", "LFG KPQ %3$d-%4$d", "kpq party lf %5$s", "lf 2 more kpq",
            "kpq lf %5$s pls", "LF 3 KPQ %3$d-%4$d", "kpq starting soon lf 1", "need 1 more kpq pm me"};
    private static final String[] WANTED = {"mage", "cleric", "sin", "warrior", "bowman", "thief"};
    private static final String[] NOOB = {"beginner", "noob"};

    private boolean leader;
    private int left;
    private long at = -1;
    private String last;

    boolean due(long now, Random rnd) {
        if (at < 0) {
            at = now + (long) (rnd.nextDouble() * FIRST_MAX_MS);
            leader = rnd.nextInt(100) < LEADER_PCT;
        }
        return now >= at;
    }

    /** His next line (job null = beginner); schedules the one after. */
    String say(int level, String job, long now, Random rnd) {
        left = left == 0 ? MIN_LINES + rnd.nextInt(MAX_LINES - MIN_LINES + 1) : left;
        String line = last != null && rnd.nextInt(100) < REPEAT_PCT ? last : typo(make(level, job, rnd), rnd);
        last = line;
        left--;
        at = now + (left == 0 ? span(PAUSE_MIN_MS, PAUSE_MAX_MS, rnd) : span(LINE_MIN_MS, LINE_MAX_MS, rnd));
        return line;
    }

    private String make(int level, String job, Random rnd) {
        String[] t = leader ? LEADER : JOINER;
        int lo = (level - 1) / 10 * 10 + 1;
        return String.format(t[rnd.nextInt(t.length)], job != null ? job : NOOB[rnd.nextInt(NOOB.length)], level, lo, lo + 9, WANTED[rnd.nextInt(WANTED.length)]);
    }

    /** Now and then two neighbouring letters swap, as in a fast hand. */
    private static String typo(String line, Random rnd) {
        int i = rnd.nextInt(line.length() - 1);
        if (rnd.nextInt(100) >= TYPO_PCT || !Character.isLetter(line.charAt(i)) || !Character.isLetter(line.charAt(i + 1))) {
            return line;
        }
        return line.substring(0, i) + line.charAt(i + 1) + line.charAt(i) + line.substring(i + 2);
    }

    private static long span(long lo, long hi, Random rnd) {
        return lo + (long) (rnd.nextDouble() * (hi - lo));
    }
}
