package server.bot.life;

import java.util.Random;

/** A short break the way a player takes one: "brb", off for a few to tens of minutes, "back". Paced by persona; counted in server-up time. */
final class BotBreak {
    static final int MIN_MIN = 3, MAX_MIN = 45, FRESH_MIN = 10; // he plays this long after a login before the first break
    private static final String[] LEAVE = {"brb", "brb 5 min", "gtg dinner, back later", "afk a sec", "gtg eat, brb", "brb bathroom", "one sec brb", "phone, brb", "gtg for a bit, back later"};
    private static final String[] BACK = {"back", "im back", "bk", "back sry", "ok back", "back, what did i miss"};

    private BotBreak() {
    }

    /** Chance per minute in 1/10000: about 0.1% to 0.3%, so around 3% of the roster is out at any time. */
    static int chance(BotPersona.Persona p) {
        return 10 + (p.talk() + p.social()) / 10;
    }

    /** Mostly a few minutes, sometimes tens; the sociable stay away longer. */
    static int minutes(BotPersona.Persona p, Random r) {
        int base = r.nextInt(10) < 7 ? 3 + r.nextInt(13) : 15 + r.nextInt(MAX_MIN - 14);
        return Math.max(MIN_MIN, Math.min(MAX_MIN, (int) (base * (0.6 + p.social() / 100.0))));
    }

    static String leave(Random r) {
        return LEAVE[r.nextInt(LEAVE.length)];
    }

    static String back(Random r) {
        return BACK[r.nextInt(BACK.length)];
    }
}
