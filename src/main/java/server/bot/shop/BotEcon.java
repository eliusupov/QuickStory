package server.bot.shop;

import client.Character;
import client.inventory.Item;

import java.util.List;

/** Feature B's market. */
public final class BotEcon implements BotMarket {
    @Override
    public Interest interest(Character bot, BotOrders.Order o) {
        return BASIC.interest(bot, o);
    }

    @Override
    public List<Offer> sells(Character bot) {
        return BASIC.sells(bot);
    }

    @Override
    public List<Want> wants(Character bot) {
        return BASIC.wants(bot);
    }

    @Override
    public BotTrade.Band price(Character bot, Item item, BotOrders.Side side) {
        return BASIC.price(bot, item, side);
    }

    @Override
    public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
        return BASIC.acceptable(bot, give, giveMesos, get, getMesosNet);
    }

    @Override
    public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
        BASIC.done(bot, partnerId, gave, gaveMesos, got, gotMesosNet, ok);
    }
}
