package server.bot.shop;

import client.Character;
import client.inventory.Item;
import server.Trade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The merchant persona: a few FAIR or GREEDY bots who buy what others list well under fair and relist it, over BotPlan's flip path and BotAsk's stall prices. Stock and its cost are in memory. */
public final class BotMerchant {
    // behaviour, not game data
    static final int SHARE_PCT = 10; // of the FAIR and GREEDY bots: 8% of all
    /** Items held at most, how often he spots a bargain, his buy limit as a share of what he perceives. */
    static final BotPlan.Flip FLIP = new BotPlan.Flip(6, 0.9, 0.85);
    /** Most of his mesos (stock at cost included) that may be stock. */
    static final double TIED = 0.4;
    /** One-on-one: his first bid as a share of fair, his first ask (110-125%), the least he takes (of fair), his share of the gap conceded a round, B> adverts at most. */
    static final double LOWBALL = 0.65, ASK_LO = 1.10, ASK_SPAN = 0.15, HOLD = 0.95, STEP = 0.2;
    static final int ADVERTS = 3;

    private static final Map<Integer, Map<Integer, Long>> COST = new ConcurrentHashMap<>(); // unit cost of what he holds

    private BotMerchant() {
    }

    public static boolean is(int charId) {
        return BotTrade.trader(charId) != BotTrade.Trader.GENEROUS && new Random(charId * 0x9E3779B97F4A7C15L).nextInt(100) < SHARE_PCT;
    }

    /** A flip he bought: its cost is the floor of his resale. */
    public static void bought(Character c, Item item, long paid) {
        int id = item.getItemId();
        if (is(c.getId()) && BotPlan.flipping(c, id)) {
            long unit = Math.round(paid / BotPlan.units(c, id, Math.max(1, item.getQuantity())));
            COST.computeIfAbsent(c.getId(), k -> new ConcurrentHashMap<>()).merge(id, unit, Math::max);
        }
    }

    static void sold(int charId, int itemId) {
        Map<Integer, Long> mine = COST.get(charId);
        if (mine != null) {
            mine.remove(itemId);
        }
    }

    /** The least he lists a unit for: cost plus the fee on the sale; 0 for what he did not buy to resell. */
    static long floor(int charId, int itemId) {
        long cost = COST.getOrDefault(charId, Map.of()).getOrDefault(itemId, 0L);
        long ask = cost;
        for (int i = 0; cost > 0 && i < 2; i++) {
            ask = cost + Trade.getFee(ask);
        }
        return ask;
    }

    /** His first bid on a seller's item: a lowball of fair, under his flip limit. */
    static long bid(long fair) {
        return BotTrade.roundDown(Math.round(LOWBALL * fair));
    }

    /** What he asks first: 110-125% of fair, fixed per merchant. */
    static long ask(int charId, long fair) {
        return BotTrade.roundUp(Math.round((ASK_LO + ASK_SPAN * new Random(charId * 31L).nextDouble()) * fair));
    }

    /** The least he takes for the item: cost plus fee or 95% of fair, whichever is more; a stale one goes for the usual band. */
    static long hold(int charId, int itemId, long fair, double units) {
        long least = Math.round(BotPrices.least(itemId) * units);
        if (BotAsk.stale(charId, itemId)) {
            return Math.max(least, Math.round(BotPlan.LO * fair));
        }
        return Math.max(least, Math.max(Math.round(floor(charId, itemId) * units), Math.round(HOLD * fair)));
    }

    /** His sale offer: opens high, concedes down to hold. */
    static BotMarket.Offer offer(Character c, Item it, long stall, long fair) {
        long open = Math.max(stall, ask(c.getId(), fair));
        long hold = hold(c.getId(), it.getItemId(), fair, BotPlan.units(c, it.getItemId(), Math.max(1, it.getQuantity())));
        return new BotMarket.Offer(it, it.getQuantity(), open, Math.min(open, hold));
    }

    /** He sells into a bid only above resale value plus the fee on it, and never under his floor. */
    static boolean sellsInto(long bid, long floor, long fair) {
        return bid > Math.max(floor, fair + Trade.getFee(fair));
    }

    /** B> adverts: what resells (has changed hands), priced at his flip limit, the dearest first. */
    static List<BotMarket.Want> wants(Character c) {
        BotPlan plan = BotPlan.of(c);
        List<BotMarket.Want> out = new ArrayList<>();
        for (int id : BotPrices.traded()) {
            Item it = BotEcon.item(id, 1);
            long seen = BotPrices.perceived(c, it);
            long cap = Math.round(FLIP.buy() * seen) - Trade.getFee(seen);
            long limit = cap > 0 && BotItems.exists(id) && BotPlan.tradeable(it) ? BotPlan.flipLimit(c, id, seen, cap, plan) : 0;
            if (limit > 0) {
                out.add(new BotMarket.Want(new BotOrders.Target(Set.of(id), BotPlan.cat(id), 0, 0, 0, ""), 1, limit, limit));
            }
        }
        out.sort(Comparator.comparingLong(BotMarket.Want::limit).reversed());
        return out.subList(0, Math.min(ADVERTS, out.size()));
    }

    /** He haggles in small steps: the share of the gap he concedes a round. */
    static double concede(int charId, double base) {
        return is(charId) ? Math.min(base, STEP) : base;
    }

    static void pace(Character c, BotTrade.Talk t) {
        t.concede = concede(c.getId(), t.concede);
    }

    /** His short lines; null = the usual wording. */
    static String line(BotTrade.Reply r, BotTrade.Talk t, Random rng) {
        String p = num(r.price());
        boolean last = t.buying ? t.ask >= t.limit : t.ask <= t.floor;
        String[] pool = switch (r.kind()) {
            case COUNTER -> t.buying ? new String[]{"thats too much, " + p, "c/o? " + p, p + "?", p + " max"}
                    : last ? new String[]{"i can do " + p + " final", p + " final"} : new String[]{"i can do " + p, "how bout " + p, p + " lowest"};
            case QUOTE -> new String[]{p, p + " ok?"};
            case FINAL -> new String[]{p + " final", p + " lowest"};
            case ACCEPT -> new String[]{"deal " + p, "ok " + p, "ok deal"};
            case DECLINE -> new String[]{"no ty", "nah", "pass"};
            default -> null;
        };
        return pool == null ? null : pool[rng.nextInt(pool.length)];
    }

    /** 450k, 1.2m; exact digits when the short form would round. */
    static String num(long x) {
        boolean round = x >= 1_000_000 ? x % 100_000 == 0 : x >= 1_000 && x % 1_000 == 0;
        return round ? BotTradeChat.fmt(x) : String.valueOf(x);
    }

    /** Cost of the stock he still holds. */
    static long tied(Character c) {
        long sum = 0;
        Map<Integer, Long> mine = COST.getOrDefault(c.getId(), Map.of());
        for (Map.Entry<Integer, Long> e : mine.entrySet()) {
            int qty = c.getItemQuantity(e.getKey(), false);
            if (qty == 0) {
                mine.remove(e.getKey());
            }
            sum += Math.round(e.getValue() * BotPlan.units(c, e.getKey(), qty));
        }
        return sum;
    }

    /** A purchase of this price keeps his stock within TIED of his mesos. */
    static boolean room(Character c, long price) {
        long tied = tied(c);
        return tied + price <= TIED * (c.getMeso() + tied);
    }

    static void reset() {
        COST.clear();
    }
}
