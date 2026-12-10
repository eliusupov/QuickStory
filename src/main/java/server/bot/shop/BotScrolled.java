package server.bot.shop;

import client.inventory.Equip;
import server.ItemInformationProvider;
import server.bot.life.BotBuild;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** What a scrolled equip sells for: the clean value, the scrolls that landed, a luck premium; dead slots cost. */
final class BotScrolled {
    // behaviour, not game data
    /** Share of the clean value lost when every slot failed. */
    static final double DEAD_SLOT = 0.5;
    /** A perfect item (every slot landed) sells for this much more than its parts; a failed slot takes from it. */
    static final double PERFECT_X = 0.5;
    /** Each success above the expected count is worth this many extra scrolls. */
    static final double LUCK = 1;

    /** The scroll a seller used for this equip: Item.wz data and its shop price. */
    record Typical(BotScrolls.Scroll scroll, long price) {
    }

    private static final Map<Long, Typical> TYPICAL = new ConcurrentHashMap<>();
    private static final Typical NONE = new Typical(null, 0);

    private BotScrolled() {
    }

    /**
     * (clean x (1 - DEAD_SLOT x failed / tuc) + (done + LUCK x lucky) x price / success) x (1 + PERFECT_X x ((done - failed) / tuc)^2) + clean x QUALITY_WEIGHT x statQ,
     * lucky = successes above attempts x success; statQ = the roll quality above what the scrolls alone give (below zero: chaos or a bad roll).
     */
    static long value(long clean, int tuc, int open, int done, long price, int success, double statQ) {
        int attempts = Math.max(done, tuc - open);
        int failed = attempts - done;
        double perSuccess = price * 100.0 / Math.max(1, success);
        double lucky = Math.max(0, done - attempts * success / 100.0);
        double share = Math.max(0, done - failed) / (double) Math.max(1, tuc);
        double parts = clean * (1 - DEAD_SLOT * failed / Math.max(1, tuc)) + (done + LUCK * lucky) * perSuccess;
        return Math.max(0, Math.round(parts * (1 + PERFECT_X * share * share) + clean * BotValue.QUALITY_WEIGHT * statQ));
    }

    static int tuc(int itemId) {
        Map<String, Integer> s = ItemInformationProvider.getInstance().getEquipStats(itemId);
        return s == null ? 0 : s.getOrDefault("tuc", 0);
    }

    /** At least one slot used. */
    static boolean touched(Equip e) {
        return e.getLevel() > 0 || e.getUpgradeSlots() < tuc(e.getItemId());
    }

    static long of(Equip e, int job) {
        long clean = BotValue.value(e.getItemId());
        double q = BotValue.rollQuality(e, job);
        int tuc = tuc(e.getItemId());
        if (!touched(e)) {
            return Math.max(0, Math.round(clean * (1 + BotValue.QUALITY_WEIGHT * q)));
        }
        Typical t = typical(e.getItemId(), job);
        BotScrolls.Scroll s = t.scroll();
        int success = s == null ? 100 : s.success();
        double expected = s == null ? 0 : BotValue.rollQuality(withScrolls(e, s, e.getLevel()), job);
        return value(clean, tuc, e.getUpgradeSlots(), e.getLevel(), t.price(), success, q - expected);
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

    /** The shop scroll that fits the equip and adds attack (class attack first), cheapest per success; none when no shop scroll fits. */
    static Typical typical(int itemId, int job) {
        BotBuild.Branch b = BotBuild.branch(job, itemId / 10000);
        boolean mage = b != null && b.main() == 256;
        return TYPICAL.computeIfAbsent(((long) itemId << 1) | (mage ? 1 : 0), k -> pick(itemId, mage));
    }

    private static Typical pick(int itemId, boolean mage) {
        Typical best = NONE;
        boolean bestAttack = false;
        long bestCost = Long.MAX_VALUE;
        for (Map.Entry<Integer, Integer> p : BotValue.shopPrices().entrySet()) {
            BotScrolls.Scroll s = p.getKey() / 10000 == 204 ? BotScrolls.scroll(p.getKey()) : null;
            if (s == null || s.chaos() || !BotScrolls.scrollFits(s.id(), itemId)) {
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
