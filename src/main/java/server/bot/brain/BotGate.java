package server.bot.brain;

import java.util.Random;
import java.util.regex.Pattern;

/**
 * The one gate between the scripted answer and the model for a line that reaches the brain: an exact greeting, thanks, brb or goodbye is answered from a pool (no LLM); everything else
 * (questions, banter, orders, trade talk, anything unclear) needs the model. Same shape as the trade reader's Reading: byRule and needsModel.
 */
final class BotGate {
    private BotGate() {
    }

    record Reading(String intent, String reply, boolean byRule, boolean needsModel) {
        static final Reading MODEL = new Reading("free-form", "", false, true);
    }

    private static final Pattern HI = Pattern.compile("(?i)^\\W*(?:hi+|hey+|yo+|hello+|sup|wassup|wsp|heya|hai|hullo)(?:\\s+(?:there|all|guys|man|bro))?\\W*$");
    private static final Pattern THANKS = Pattern.compile("(?i)^\\W*(?:ty|tyvm|thx|thanks|thank you|thanks a lot|tysm|thank u)(?:\\s+(?:man|bro|mate|a lot|so much))?\\W*$");
    private static final Pattern BRB = Pattern.compile("(?i)^\\W*(?:brb|afk|one sec|sec|gtg|g2g)\\W*$");
    private static final Pattern BYE = Pattern.compile("(?i)^\\W*(?:bye+|cya|c ya|see ya|ltr|later|gn|night|nn)\\W*$");
    private static final Pattern GG = Pattern.compile("(?i)^\\W*(?:gg|gz|grats|congrats|nice|nice one)\\W*$");
    private static final Pattern NP = Pattern.compile("(?i)^\\W*(?:np|no prob|no problem|yw|welcome)\\W*$");
    private static final String[] HI_POOL = {"hey", "yo", "sup", "hi", "hey hey"}, HI_AGAIN = {"yo again", "hey u again", "sup again", "oh hey"},
            NP_POOL = {"np", "np :)", "no prob", "anytime"}, BRB_POOL = {"k", "ok", "kk", "ok np"}, BYE_POOL = {"cya", "bye", "ltr", "gn"}, GG_POOL = {"ty", "ty lol", "thx", "gg"};

    /** known: he has met this player before. */
    static Reading read(String text, boolean known, Random r) {
        String t = text.strip();
        if (HI.matcher(t).matches()) {
            return rule("greet", pick(known ? HI_AGAIN : HI_POOL, r));
        }
        if (THANKS.matcher(t).matches()) {
            return rule("thanks", pick(NP_POOL, r));
        }
        if (BRB.matcher(t).matches()) {
            return rule("brb", pick(BRB_POOL, r));
        }
        if (BYE.matcher(t).matches()) {
            return rule("bye", pick(BYE_POOL, r));
        }
        if (GG.matcher(t).matches()) {
            return rule("gg", pick(GG_POOL, r));
        }
        return Reading.MODEL;
    }

    /** A thanks, a "np" or a gg: the end of an exchange, answered once, never line by line. */
    static boolean closer(String text) {
        String t = text.strip();
        return THANKS.matcher(t).matches() || GG.matcher(t).matches() || NP.matcher(t).matches();
    }

    private static Reading rule(String intent, String reply) {
        return new Reading(intent, reply, true, false);
    }

    private static String pick(String[] pool, Random r) {
        return pool[r.nextInt(pool.length)];
    }
}
