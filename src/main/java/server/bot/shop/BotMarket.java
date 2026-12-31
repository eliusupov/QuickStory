package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotRoster;
import server.bot.fight.BotFight;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/** What a bot wants, sells and pays: Feature B implements it, trade chat only asks. */
public interface BotMarket {
    BotMarket BASIC = new Basic();
    /** The join swaps in Feature B's class. */
    AtomicReference<BotMarket> impl = new AtomicReference<>(BASIC);

    /** null = not interested. */
    Interest interest(Character bot, BotOrders.Order o);

    /** Why interest is null, for the ad log. */
    default String why(Character bot, BotOrders.Order o) {
        return "not wanted";
    }

    List<Offer> sells(Character bot);

    List<Want> wants(Character bot);

    /** Also answers price checks. */
    BotTrade.Band price(Character bot, Item item, BotOrders.Side side);

    boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet);

    void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok);

    /** Bounds for one session, frozen by the caller; totals, gross mesos as typed in the window. */
    default Haggle haggle(Character bot, Item instance, BotOrders.Side botSide, Relation rel, Venue venue) {
        BotTrade.Band b = price(bot, instance, botSide);
        boolean sells = botSide == BotOrders.Side.SELL;
        long open = sells ? b.ceil() : b.floor();
        long walk = sells ? b.floor() : b.ceil();
        return new Haggle(open, (open + walk) / 2, walk, 3, 0);
    }

    default boolean relist(Character bot, Item item, long newPrice) {
        return false;
    }

    /** His own memory of the cheapest listing seen, null if none. */
    default Seen cheapestSeen(Character bot, int itemId) {
        return null;
    }

    /** Unit cost he paid, -1 unknown. */
    default long cost(Character bot, Item item) {
        return -1;
    }

    default void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok, String reason, long myLast, long hisLast) {
        done(bot, partnerId, gave, gaveMesos, got, gotMesosNet, ok);
    }

    record Interest(BotOrders.Side side, Item item, int itemId, int qty, long open, long limit) {
    }

    record Offer(Item item, int qty, long ask, long floor) {
    }

    record Want(BotOrders.Target target, int qty, long open, long limit) {
    }

    /** walk is absolute; target is where to stop conceding early, never a bound. */
    record Haggle(long open, long target, long walk, int patience, double confidence) {
    }

    record Relation(int deals, boolean friend, boolean buddy, boolean party, boolean guild, int score, boolean scammy) {
    }

    record Seen(long unitPrice, int channel, int room, int ageMin) {
    }

    enum Venue { TRADE, STALL, ORDER }

    /** Today's logic only. */
    final class Basic implements BotMarket {
        private static final InventoryType[] BAGS = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};
        private static final int STAR = 2070000;

        public Seen cheapestSeen(Character bot, int itemId) {
            return BotAsk.cheapest(bot.getId(), itemId);
        }

        private static int job(Character bot) {
            return bot.getJob().getId();
        }

        private static BotTrade.Trader trader(Character bot) {
            return BotTrade.trader(bot.getId());
        }

        private static List<Item> keep(Character bot) {
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            List<Item> out = new ArrayList<>();
            for (InventoryType t : BAGS) {
                for (Item it : bot.getInventory(t)) {
                    if (!ii.isUnmerchable(it.getItemId()) && !ii.isDropRestricted(it.getItemId()) && BotValue.fate(bot, it) == BotValue.Fate.KEEP && !BotValue.junkEtc(it.getItemId()) && !BotDesire.keeps(bot, it)) {
                        out.add(it);
                    }
                }
            }
            return out;
        }

        private static boolean claw(Character bot) {
            return BotFight.weaponType(BotShopData.weaponId(bot)) == 47;
        }

        @Override
        public Interest interest(Character bot, BotOrders.Order o) {
            if (o.side() == BotOrders.Side.BUY) {
                for (Offer f : sells(bot)) {
                    if (o.target().fits(f.item().getItemId())) {
                        return new Interest(BotOrders.Side.SELL, f.item(), f.item().getItemId(), f.qty(), f.ask(), f.floor());
                    }
                }
                return null;
            }
            if (o.side() != BotOrders.Side.SELL) {
                return null;
            }
            for (int id : o.target().ids()) {
                Item it = ItemConstants.getInventoryType(id) == InventoryType.EQUIP
                        ? ItemInformationProvider.getInstance().getEquipById(id) : new Item(id, (short) 0, (short) Math.max(1, o.qty()));
                BotTrade.Band b = price(bot, it, BotOrders.Side.BUY);
                Bot bb = BotRoster.BOTS.get(bot.getId());
                boolean ok = it instanceof Equip
                        ? bb != null && bb.shopper.upgrade(bot, List.of(it), List.of(b.ceil())) >= 0
                        : BotSupply.fairStar(bot, it, b.ceil());
                if (ok) {
                    return new Interest(BotOrders.Side.BUY, it, id, it.getQuantity(), b.floor(), b.ceil());
                }
            }
            return null;
        }

        @Override
        public List<Offer> sells(Character bot) {
            List<Offer> out = new ArrayList<>();
            for (Item it : keep(bot)) {
                BotTrade.Band b = price(bot, it, BotOrders.Side.SELL);
                out.add(new Offer(it, it.getQuantity(), BotTrade.ask(trader(bot), BotTrade.REAL, BotTrade.Memory.NONE, it, job(bot)), b.floor()));
            }
            return out;
        }

        @Override
        public List<Want> wants(Character bot) {
            if (!claw(bot)) {
                return List.of();
            }
            Item ref = new Item(STAR, (short) 0, (short) ItemInformationProvider.getInstance().getSlotMax(bot.getClient(), STAR));
            BotTrade.Band b = price(bot, ref, BotOrders.Side.BUY);
            return List.of(new Want(new BotOrders.Target(Set.of(), BotOrders.Cat.STAR, job(bot), bot.getLevel(), 0, null),
                    ref.getQuantity(), b.floor(), b.ceil()));
        }

        @Override
        public BotTrade.Band price(Character bot, Item item, BotOrders.Side side) {
            return BotTrade.band(trader(bot), BotTrade.REAL, item, job(bot));
        }

        @Override
        public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
            return worth(bot, give) + giveMesos <= worth(bot, get) + getMesosNet;
        }

        private static long worth(Character bot, List<Item> items) {
            long sum = 0;
            for (Item it : items) {
                sum += Math.round(BotValue.value(it, job(bot)) * BotTrade.units(BotTrade.REAL, it));
            }
            return sum;
        }

        @Override
        public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
        }
    }
}
