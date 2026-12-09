package server.bot.shop;

import client.Character;
import client.inventory.Item;

import java.util.List;
import java.util.Random;

/** Stall asks: fair x trader, undercut, reprice, mistakes. */
public final class BotAsk {
    private BotAsk() {
    }

    public static List<BotTrade.Priced> list(Character c, List<Item> keep, BotTrade.Values v, Random rng) {
        return BotTrade.shopList(keep, BotTrade.trader(c.getId()), v, c.getJob().getId(), rng);
    }
}
