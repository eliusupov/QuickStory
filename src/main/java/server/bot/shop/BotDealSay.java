package server.bot.shop;

import server.bot.brain.BotVoice.Register;
import server.bot.shop.BotDealFsm.SayKey;

import java.util.Map;

/** The one mouth: a say-key and exact numbers become a line in a register. */
public final class BotDealSay {
    private BotDealSay() {
    }

    /** null = no line yet; the caller falls back. vars carry raw numbers and names; trader is the bot's id (persona). */
    public static String say(SayKey key, Register reg, int trader, Map<String, Object> vars, int seed) {
        return null;
    }
}
