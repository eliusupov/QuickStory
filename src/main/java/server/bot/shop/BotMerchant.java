package server.bot.shop;

import client.Character;
import client.inventory.Item;
import server.Trade;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** The merchant persona: a few FAIR or GREEDY bots who buy what others list well under fair and relist it, over BotPlan's flip path and BotAsk's stall prices. Stock and its cost are in memory. */
public final class BotMerchant {
    // behaviour, not game data
    static final int SHARE_PCT = 10; // of the FAIR and GREEDY bots: 8% of all
    /** Items held at most, how often he spots a bargain, his buy limit as a share of what he perceives. */
    static final BotPlan.Flip FLIP = new BotPlan.Flip(6, 0.9, 0.7);
    /** Most of his mesos (stock at cost included) that may be stock. */
    static final double TIED = 0.4;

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
