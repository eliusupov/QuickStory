package server.bot.shop;

import client.Character;
import client.inventory.Item;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** What a bot wants, sells and pays: Feature B implements it, trade chat only asks. */
public interface BotMarket {
    BotMarket BASIC = new Basic();
    /** The join swaps in Feature B's class. */
    AtomicReference<BotMarket> impl = new AtomicReference<>(BASIC);

    /** null = not interested. */
    Interest interest(Character bot, BotOrders.Order o);

    List<Offer> sells(Character bot);

    List<Want> wants(Character bot);

    /** Also answers price checks. */
    BotTrade.Band price(Character bot, Item item, BotOrders.Side side);

    boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet);

    void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok);

    record Interest(BotOrders.Side side, Item item, int itemId, int qty, long open, long limit) {
    }

    record Offer(Item item, int qty, long ask, long floor) {
    }

    record Want(BotOrders.Target target, int qty, long open, long limit) {
    }

    /** Today's logic only. */
    final class Basic implements BotMarket {
        @Override
        public Interest interest(Character bot, BotOrders.Order o) {
            return null;
        }

        @Override
        public List<Offer> sells(Character bot) {
            return List.of();
        }

        @Override
        public List<Want> wants(Character bot) {
            return List.of();
        }

        @Override
        public BotTrade.Band price(Character bot, Item item, BotOrders.Side side) {
            return null;
        }

        @Override
        public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
            return false;
        }

        @Override
        public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
        }
    }
}
