package server.bot.shop;

import client.inventory.Equip;
import server.ItemInformationProvider;
import server.bot.life.BotBuild;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** What a scrolled equip sells for: BotWorth.instance prices it; here the maths (luck premium, point price, roll tail) and the scroll helpers. */
final class BotScrolled {
    /** The scroll a seller used for this equip: Item.wz data and its shop price. */
    record Typical(BotScrolls.Scroll scroll, long price) {
    }

    private static final Map<Long, Typical> TYPICAL = new ConcurrentHashMap<>();
    private static final Map<Long, Typical> GAMBLE = new ConcurrentHashMap<>();
    private static final Typical NONE = new Typical(null, 0);

    private BotScrolled() {
    }

    /** P(at least k successes in n tries at chance p). */
    static double atLeast(int k, int n, double p) {
        if (p >= 1) {
            return k <= n ? 1 : 0;
        }
        double sum = 0;
        double term = Math.pow(1 - p, n);
        for (int i = 0; i <= n; i++) {
            if (i >= k) {
                sum += term;
            }
            term = i == n ? 0 : term * (n - i) / (i + 1) * p / (1 - p);
        }
        return Math.min(1, sum);
    }

    /**
     * 1 + m x (1 / P - 1): to own one k-of-n item a crafter makes 1 / P of them and resells the rest, each at one markdown step (BotAsk.MARKDOWN) under the price.
     * p = 1 (sure scrolls) has P = 1 and no premium.
     */
    static double rarity(double tail) {
        return 1 + (1 - BotAsk.MARKDOWN) * (1 / Math.max(tail, 1e-9) - 1);
    }

    static double rarity(int k, int n, double p) {
        return k <= 0 || p >= 1 ? 1 : rarity(atLeast(k, n, p));
    }

    /** What a crafter must get for one point to break even: clean item and tuc scrolls of this price and chance (percent), each landing gain points. */
    static double perPoint(long clean, int tuc, long scrollPrice, int success, int gain) {
        int n = Math.max(1, tuc);
        return (clean + n * (double) scrollPrice) / (n * success / 100.0 * gain);
    }

    /** P(the summed base rolls of stats with these ranges reach at least points); each stat rolls uniformly in -r..r (ItemInformationProvider.getRandStat). */
    static double rollTail(int[] ranges, int points) {
        double[] dist = {1};
        int offset = 0;
        double outcomes = 1;
        for (int r : ranges) {
            outcomes *= 2 * r + 1;
            double[] next = new double[dist.length + 2 * r];
            for (int i = 0; i < dist.length; i++) {
                for (int d = 0; d <= 2 * r; d++) {
                    next[i + d] += dist[i] / (2 * r + 1);
                }
            }
            dist = next;
            offset -= r;
        }
        double tail = 0;
        for (int i = 0; i < dist.length; i++) {
            if (i + offset >= points) {
                tail += dist[i];
            }
        }
        return Math.max(tail, 1 / outcomes);
    }

    static int tuc(int itemId) {
        Map<String, Integer> s = ItemInformationProvider.getInstance().getEquipStats(itemId);
        return s == null ? 0 : s.getOrDefault("tuc", 0);
    }

    /** At least one slot used. */
    static boolean touched(Equip e) {
        return e.getLevel() > 0 || e.getUpgradeSlots() < tuc(e.getItemId());
    }

    /** Market value of one such equip (BotWorth.instance); job no longer matters to it. */
    static long of(Equip e, int job) {
        return BotWorth.instance(e);
    }

    /** The item as a plain scroll user would have it: base stats plus n scrolls' gain. */
    static Equip withScrolls(Equip e, BotScrolls.Scroll s, int n) {
        Map<String, Integer> b = ItemInformationProvider.getInstance().getEquipStats(e.getItemId());
        BotGear.Stats g = s.gain();
        Equip x = (Equip) e.copy();
        x.setStr((short) (b.getOrDefault("STR", 0) + n * g.str()));
        x.setDex((short) (b.getOrDefault("DEX", 0) + n * g.dex()));
        x.setInt((short) (b.getOrDefault("INT", 0) + n * g.intl()));
        x.setLuk((short) (b.getOrDefault("LUK", 0) + n * g.luk()));
        x.setWatk((short) (b.getOrDefault("PAD", 0) + n * g.watk()));
        x.setMatk((short) (b.getOrDefault("MAD", 0) + n * g.matk()));
        return x;
    }

    /** The shop scroll that fits the equip and adds attack (class attack first), cheapest per success: what sure scrolls cost; none when no shop scroll fits. */
    static Typical typical(int itemId, int job) {
        boolean mage = mage(itemId, job);
        return TYPICAL.computeIfAbsent(((long) itemId << 1) | (mage ? 1 : 0), k -> pick(itemId, mage, false));
    }

    /** The shop scroll that can fail without destroying the item (success under 100%), by the same pick: what a gambler uses; none when no shop sells one. */
    static Typical gamble(int itemId, int job) {
        boolean mage = mage(itemId, job);
        return GAMBLE.computeIfAbsent(((long) itemId << 1) | (mage ? 1 : 0), k -> pick(itemId, mage, true));
    }

    private static boolean mage(int itemId, int job) {
        BotBuild.Branch b = BotBuild.branch(job, itemId / 10000);
        return b != null && b.main() == 256;
    }

    private static Typical pick(int itemId, boolean mage, boolean gamble) {
        Typical best = NONE;
        boolean bestAttack = false;
        long bestCost = Long.MAX_VALUE;
        for (Map.Entry<Integer, Integer> p : BotValue.shopPrices().entrySet()) {
            BotScrolls.Scroll s = p.getKey() / 10000 == 204 ? BotScrolls.scroll(p.getKey()) : null;
            if (s == null || s.chaos() || gamble && (s.success() >= 100 || s.cursed() > 0 || !BotValue.scrollShop().contains(s.id())) || !BotScrolls.scrollFits(s.id(), itemId)) {
                continue;
            }
            boolean attack = (mage ? s.gain().matk() : s.gain().watk()) > 0;
            long cost = p.getValue() * 100L / s.success();
            if (attack && !bestAttack || attack == bestAttack && cost < bestCost) {
                best = new Typical(s, p.getValue());
                bestAttack = attack;
                bestCost = cost;
            }
        }
        return best;
    }
}
