package server.bot.shop;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/** Feature B's market. */
public final class BotEcon implements BotMarket {
    // behaviour, not game data
    /** A named price over this many times his limit: not worth a whisper. */
    static final double TOO_DEAR = 1.3;
    static final int SHOP_SLOTS = 16;

    @Override
    public Interest interest(Character bot, BotOrders.Order o) {
        if (o == null || BotPlan.sameAccount(bot, o.posterId())) {
            return null;
        }
        BotPlan plan = BotPlan.of(bot);
        if (plan.spendable() <= 0) {
            return null;
        }
        int qty = Math.max(1, o.qty());
        long named = o.price() * (o.each() ? qty : 1);
        if (o.side() == BotOrders.Side.SELL) {
            for (Want w : plan.wants()) {
                int id = w.target().ids().stream().filter(i -> fits(o.target(), i)).findFirst().orElse(0);
                if (id == 0) {
                    continue;
                }
                long limit = w.limit();
                if (limit <= 0 || named > TOO_DEAR * limit) {
                    return null;
                }
                return new Interest(BotOrders.Side.BUY, item(id, qty), id, qty, w.open(), limit);
            }
            return flip(bot, o, qty, named);
        }
        if (o.side() == BotOrders.Side.BUY) {
            Offer best = sells(bot).stream().filter(s -> fits(o.target(), s.item().getItemId())).min(Comparator.comparingLong(Offer::ask)).orElse(null);
            if (best == null || o.price() > 0 && BotMerchant.is(bot.getId()) && !BotMerchant.sellsInto(named, best.floor(), total(bot, best.item()))) {
                return null;
            }
            return new Interest(BotOrders.Side.SELL, best.item(), best.item().getItemId(), best.qty(), best.ask(), best.floor());
        }
        return null;
    }

    /** A merchant answers any S> for an item he can flip: he lowballs under fair (or under the named price) and haggles up to his flip limit. */
    private static Interest flip(Character bot, BotOrders.Order o, int qty, long named) {
        if (!BotMerchant.is(bot.getId())) {
            return null;
        }
        for (int id : o.target().ids()) {
            Item item = item(id, qty);
            long open = BotMerchant.bid(total(bot, item));
            open = named > 0 ? Math.min(open, Math.round(BotPlan.OPEN * named)) : open;
            BotPlan.Verdict v = BotPlan.judge(bot, item, qty, open, o.posterId());
            if (v.kind() == BotPlan.Kind.FLIP && named <= TOO_DEAR * v.limit()) {
                return new Interest(BotOrders.Side.BUY, item, id, qty, open, v.limit());
            }
        }
        return null;
    }

    @Override
    public List<Offer> sells(Character bot) {
        if (BotValue.shortOfMesos(bot)) {
            return List.of();
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<Item> keep = new ArrayList<>();
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            for (Item it : bot.getInventory(t)) {
                if (BotValue.fate(bot, it) == BotValue.Fate.KEEP && !it.isUntradeable() && !ii.isCash(it.getItemId())) {
                    keep.add(it);
                }
            }
        }
        keep.sort(Comparator.comparingLong((Item it) -> -total(bot, it)));
        keep = keep.subList(0, Math.min(SHOP_SLOTS, keep.size()));
        List<Offer> out = new ArrayList<>();
        for (BotTrade.Priced p : BotAsk.list(bot, keep, BotTrade.REAL, new Random(bot.getId()))) {
            out.add(BotMerchant.is(bot.getId()) ? BotMerchant.offer(bot, p.item(), p.price(), total(bot, p.item()))
                    : new Offer(p.item(), p.item().getQuantity(), p.price(), Math.min(p.price(), floor(bot, p.item()))));
        }
        return out;
    }

    @Override
    public List<Want> wants(Character bot) {
        List<Want> own = BotPlan.of(bot).wants();
        if (!BotMerchant.is(bot.getId())) {
            return own;
        }
        List<Want> all = new ArrayList<>(own);
        all.addAll(BotMerchant.wants(bot));
        return all;
    }

    @Override
    public BotTrade.Band price(Character bot, Item item, BotOrders.Side side) {
        long t = total(bot, item);
        return new BotTrade.Band(Math.round(BotPlan.LO * t), Math.round(BotPlan.HI * t));
    }

    @Override
    public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
        long in = getMesosNet;
        for (Item it : get) {
            in += total(bot, it);
        }
        long out = giveMesos;
        for (Item it : give) {
            out += floor(bot, it);
        }
        long after = bot.getMeso() - giveMesos + getMesosNet;
        return in >= out && (after >= BotPlan.reserve(bot) || after >= bot.getMeso());
    }

    @Override
    public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
        if (!ok) {
            return;
        }
        gave.forEach(it -> {
            BotPlan.sold(bot.getId(), it.getItemId());
            BotAsk.sold(bot.getId(), it.getItemId());
        });
        if (gave.size() == 1 && got.isEmpty() && gotMesosNet > 0) { // ponytail: only a one-item-for-mesos deal has a price
            BotPrices.sold(gave.get(0), gave.get(0).getQuantity(), gotMesosNet);
        } else if (got.size() == 1 && gave.isEmpty() && gaveMesos > 0) {
            BotPrices.sold(got.get(0), got.get(0).getQuantity(), gaveMesos);
            BotMerchant.bought(bot, got.get(0), gaveMesos);
        }
        BotPlan.stale(bot.getId());
    }

    /** Perceived value of the whole item (its quantity). */
    private static long total(Character bot, Item it) {
        return Math.round(BotPrices.perceived(bot, it) * BotPlan.units(bot, it.getItemId(), Math.max(1, it.getQuantity())));
    }

    /** Least he takes for the item: perceived lo, never under the NPC floor. */
    private static long floor(Character bot, Item it) {
        long units = Math.round(Math.max(1, BotPlan.units(bot, it.getItemId(), Math.max(1, it.getQuantity()))));
        return Math.max(BotPrices.floor(it.getItemId()) * units, Math.round(BotPlan.LO * total(bot, it)));
    }

    private static boolean fits(BotOrders.Target t, int id) {
        if (!t.ids().isEmpty()) {
            return t.fits(id);
        }
        BotOrders.Cat c = BotPlan.cat(id);
        return t.cat() == c || t.cat() == BotOrders.Cat.EQUIP && (c == BotOrders.Cat.WEAPON || c == BotOrders.Cat.ARMOR);
    }

    static Item item(int id, int qty) {
        return ItemConstants.getInventoryType(id) == InventoryType.EQUIP ? ItemInformationProvider.getInstance().getEquipById(id) : new Item(id, (short) 0, (short) qty);
    }
}
