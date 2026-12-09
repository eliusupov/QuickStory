package server.bot.shop;

import client.Character;
import server.bot.Bot;
import server.bot.brain.BotBrain;

/** Trade lines in chat, bots answering orders, the whisper haggle. */
public final class BotTradeChat {
    private BotTradeChat() {
    }

    /** True = a trade line, handled here; the brain never sees it. */
    public static boolean heard(Character speaker, String text, BotBrain.Chat chat, Character target) {
        return false;
    }

    /** Skips orders posted by a bot when c is a bot: BotBrowse answers those through BotDeal.between. */
    public static void scan(Bot b, Character c, long now) {
    }
}
