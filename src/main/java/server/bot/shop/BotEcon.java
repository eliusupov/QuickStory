package server.bot.shop;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Feature B's market. */
public final class BotEcon implements BotMarket {
    // behaviour, not game data
    /** A named price over this many times his limit: not worth a whisper. */
    static final double TOO_DEAR = 1.3;
    static final int SHOP_SLOTS = 16;
    /** Items of one ad he judges (an ad can name a whole family). */
    static final int JUDGED_MAX = 6;

    @Override
    public Interest interest(Character bot, BotOrders.Order o) {
        return look(bot, o).in();
    }

    @Override
    public String why(Character bot, BotOrders.Order o) {
        return look(bot, o).why();
    }

    private record Look(Interest in, String why) {
    }

    private Look look(Character bot, BotOrders.Order o) {
        if (o == null || BotPlan.sameAccount(bot, o.posterId())) {
            return new Look(null, "not wanted");
        }
        BotPlan plan = BotPlan.of(bot);
        if (plan.spendable() <= 0 && o.side() == BotOrders.Side.SELL) {
            return new Look(null, "cant afford");
        }
        int qty = Math.max(1, o.qty());
        long named = o.price() * (o.each() ? qty : 1);
        if (o.side() == BotOrders.Side.SELL) {
            for (Want w : plan.wants()) {
                w = learned(bot, w);
                int id = w.target().ids().stream().filter(i -> fits(o.target(), i)).findFirst().orElse(0);
                if (id == 0) {
                    continue;
                }
                long limit = w.limit();
                if (limit <= 0 || named > TOO_DEAR * limit) {
                    return new Look(null, "overpriced");
                }
                return new Look(new Interest(BotOrders.Side.BUY, item(id, qty), id, qty, w.open(), limit), null);
            }
            return judged(bot, o, qty, named);
        }
        if (o.side() == BotOrders.Side.BUY) {
            Offer best = sells(bot).stream().filter(s -> fits(o.target(), s.item().getItemId())).min(Comparator.comparingLong(Offer::ask)).orElse(null);
            if (best == null) {
                return new Look(null, "not wanted");
            }
            if (o.price() > 0 && BotMerchant.is(bot.getId()) && !BotMerchant.sellsInto(named, best.floor(), total(bot, best.item()))) {
                return new Look(null, "overpriced");
            }
            return new Look(new Interest(BotOrders.Side.SELL, best.item(), best.item().getItemId(), best.qty(), best.ask(), best.floor()), null);
        }
        return new Look(null, "not wanted");
    }

    /** What he would use or resell, judged at his own opening bid (a lowball of fair, or under the named price) like a stall's listing; the haggle does the rest. */
    private static Look judged(Character bot, BotOrders.Order o, int qty, long named) {
        String why = "not wanted";
        int tried = 0;
        for (int id : o.target().ids()) {
            if (tried++ >= JUDGED_MAX) {
                break;
            }
            Item item = item(id, qty);
            long open = BotMerchant.bid(total(bot, item));
            open = named > 0 ? Math.min(open, Math.round(BotPlan.OPEN * named)) : open;
            BotPlan.Verdict v = BotPlan.judge(bot, item, qty, open, o.posterId());
            if (v.kind() == BotPlan.Kind.SKIP) {
                why = open > BotPlan.of(bot).spendable() ? "cant afford" : why;
            } else if (named > TOO_DEAR * v.limit()) {
                why = "overpriced";
            } else {
                return new Look(new Interest(BotOrders.Side.BUY, item, id, qty, Math.min(open, v.limit()), v.limit()), null);
            }
        }
        return new Look(null, why);
    }

    @Override
    public List<Offer> sells(Character bot) {
        boolean merchant = BotMerchant.is(bot.getId());
        double cut = merchant ? 0 : quickCut(BotValue.shortOfMesos(bot), BotPlan.of(bot).saving(), bot.getId());
        List<Offer> out = new ArrayList<>();
        for (BotTrade.Priced p : BotAsk.quote(bot, forSale(bot), BotTrade.REAL, new Random(bot.getId()))) {
            Item it = p.item();
            if (merchant) {
                out.add(BotMerchant.offer(bot, it, p.price(), total(bot, it)));
                continue;
            }
            long npc = BotPrices.floor(it.getItemId()) * Math.round(Math.max(1, BotPlan.units(bot, it.getItemId(), Math.max(1, it.getQuantity()))));
            long ask = quickAsk(p.price(), cut, npc);
            out.add(new Offer(it, it.getQuantity(), ask, Math.min(ask, floor(bot, it))));
        }
        return out;
    }

    // owner: a bot that wants mesos now trades by chat 20-30% under the shops (deeper the more urgent); a patient one asks the shop price
    static final double SAVING_CUT = 0.20, SHORT_CUT = 0.25, CUT_SPREAD = 0.05;

    /** Share off the shop ask for a quick sale: 0 when he can wait; short of his potion reserve 25-30%; saving for an item 20-25%. Fixed per bot, so his price holds still. */
    static double quickCut(boolean shortOfMesos, boolean saving, int botId) {
        if (!shortOfMesos && !saving) {
            return 0;
        }
        return (shortOfMesos ? SHORT_CUT : SAVING_CUT) + CUT_SPREAD * new Random(botId).nextDouble();
    }

    /** The quick-sale ask: the shop ask less the cut, never under what the NPC pays. */
    static long quickAsk(long shopAsk, double cut, long npc) {
        return cut <= 0 ? shopAsk : Math.max(npc, BotTrade.roundDown(Math.round(shopAsk * (1 - cut))));
    }

    /** The valuables he keeps to sell, most valuable first, at most a shop's worth. */
    static List<Item> forSale(Character bot) {
        List<Item> keep = new ArrayList<>();
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            for (Item it : bot.getInventory(t)) {
                if (BotValue.fate(bot, it) == BotValue.Fate.KEEP && BotPlan.tradeable(it) && !BotDesire.keeps(bot, it)) {
                    keep.add(it);
                }
            }
        }
        keep.sort(Comparator.comparingLong((Item it) -> -total(bot, it)));
        return keep.subList(0, Math.min(SHOP_SLOTS, keep.size()));
    }

    /** One plan per bot: what he asks players for never names what he holds for sale. */
    @Override
    public List<Want> wants(Character bot) {
        List<Want> all = new ArrayList<>();
        BotPlan.of(bot).wants().forEach(w -> all.add(learned(bot, w)));
        if (BotMerchant.is(bot.getId())) {
            all.addAll(BotMerchant.wants(bot));
        }
        Set<Integer> held = new HashSet<>();
        forSale(bot).forEach(it -> held.add(it.getItemId()));
        all.removeIf(w -> w.target().ids().stream().anyMatch(held::contains));
        return all;
    }

    @Override
    public BotTrade.Band price(Character bot, Item item, BotOrders.Side side) {
        long t = total(bot, item);
        long lo = Math.round(BotPlan.LO * t), hi = Math.round(BotPlan.HI * t);
        BotOrders.Cat c = BotPlan.cat(item.getItemId());
        long npc = Math.round(BotPrices.floor(item.getItemId()) * BotPlan.units(bot, item.getItemId(), Math.max(1, item.getQuantity())));
        if (side == BotOrders.Side.SELL) {
            lo = Math.max(lo, npc); // bots sold each other a Lama Staff for 56k that an NPC buys for 80k
            return new BotTrade.Band(lo, Math.max(lo, BotLearn.ask(bot.getId(), c, hi, hi, npc)));
        }
        return new BotTrade.Band(overNpc(BotLearn.bid(bot.getId(), c, lo, hi), hi, npc), hi);
    }

    /** A bid opens over what an NPC pays, as far as his limit goes: under it the seller just sells to the NPC. */
    static long overNpc(long bid, long limit, long npc) {
        return Math.max(bid, Math.min(limit, npc));
    }

    /** His own bid learned: the opening number moves with how his bids fared, never past his limit. */
    private static Want learned(Character bot, Want w) {
        BotOrders.Cat c = w.target().ids().isEmpty() ? w.target().cat() : BotPlan.cat(w.target().ids().iterator().next());
        long bid = BotLearn.bid(bot.getId(), c, w.open(), w.limit());
        if (w.target().ids().size() == 1) {
            int id = w.target().ids().iterator().next();
            bid = overNpc(bid, w.limit(), Math.round(BotPrices.floor(id) * BotPlan.units(bot, id, Math.max(1, w.qty()))));
        }
        return new Want(w.target(), w.qty(), bid, w.limit());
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
        boolean own = BotPlan.sameAccount(bot, partnerId);
        if (gave.size() == 1 && got.isEmpty() && gotMesosNet > 0) { // ponytail: only a one-item-for-mesos deal has a price
            if (!own) {
                BotPrices.close(gave.get(0), gave.get(0).getQuantity(), gotMesosNet, partnerId, "trade");
            }
        } else if (got.size() == 1 && gave.isEmpty() && gaveMesos > 0) {
            if (!own) {
                BotPrices.close(got.get(0), got.get(0).getQuantity(), gaveMesos, partnerId, "trade");
            }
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
