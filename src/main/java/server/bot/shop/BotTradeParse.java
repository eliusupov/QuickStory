package server.bot.shop;

import java.util.List;

/** Trade chat text -> orders, no LLM. */
public final class BotTradeParse {
    private BotTradeParse() {
    }

    /** Poster / place fields left 0. */
    public static List<BotOrders.Order> parse(String text, boolean publicChat) {
        return List.of();
    }
}
