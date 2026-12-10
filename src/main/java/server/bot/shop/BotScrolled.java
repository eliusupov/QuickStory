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
    /** On the luck part (successes above what the failures say was expected) this much more, growing with the share of slots landed net of failures. */
    static final double PERFECT_X = 1;
    /** Each success above the expected count is worth this many extra scrolls. */
    static final double LUCK = 1;

    /** The scroll a seller used for this equip: Item.wz data and its shop price. */
    record Typical(BotScrolls.Scroll scroll, long price) {
    }

    private static final Map<Long, Typical> TYPICAL = new ConcurrentHashMap<>();
    private static final Map<Long, Typical> GAMBLE = new ConcurrentHashMap<>();
    private static final Typical NONE = new Typical(null, 0);

    private BotScrolled() {
    }

    /**
     * clean x (1 - DEAD_SLOT x failed / tuc) + done x price / success + lucky x price / success x (LUCK + PERFECT_X x ((done - failed) / tuc)^2) + clean x QUALITY_WEIGHT x statQ.
     * What sure scrolls cost is all a sure-scrolled item is worth. Luck is the successes above attempts x gamble (the success % of the scroll that fails), only when a slot failed,
     * and statQ, the roll quality above what the sure scrolls give (below zero: chaos or a bad roll).
     */
    static long value(long clean, int tuc, int open, int done, long price, int success, int gamble, double statQ) {
        int attempts = Math.max(done, tuc - open);
        int failed = attempts - done;
        double perSuccess = price * 100.0 / Math.max(1, success);
        double lucky = failed > 0 ? Math.max(0, done - attempts * gamble / 100.0) : 0;
        double share = Math.max(0, done - failed) / (double) Math.max(1, tuc);
        double v = clean * (1 - DEAD_SLOT * failed / Math.max(1, tuc)) + done * perSuccess + lucky * perSuccess * (LUCK + PERFECT_X * share * share)
                + clean * BotValue.QUALITY_WEIGHT * statQ;
        return Math.max(0, Math.round(v));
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
        BotScrolls.Scroll g = gamble(e.getItemId(), job).scroll();
        return value(clean, tuc, e.getUpgradeSlots(), e.getLevel(), t.price(), success, g == null ? 100 : g.success(), q - expected);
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
