package server.bot.shop;

import client.Character;
import client.inventory.Item;

import java.util.Set;

/** Market price per item id: model, demand and sale memory. */
public final class BotPrices {
    private BotPrices() {
    }

    /** Per unit (per full stack for stars and bullets). */
    public static long fair(Item item) {
        return 0;
    }

    /** 0.8 .. 1.2 x fair. */
    public static BotTrade.Band range(Item item) {
        return new BotTrade.Band(0, 0);
    }

    public static long perceived(Character bot, Item item) {
        return 0;
    }

    public static long floor(int itemId) {
        return 0;
    }

    /** A stall or trade sale; price is the total for qty. */
    public static void sold(Item item, int qty, long price) {
    }

    /** The ids a bot's current plan names (demand). */
    public static void want(int charId, Set<Integer> ids) {
    }
}
