package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import server.ItemInformationProvider;
import server.Trade;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** Scrolling for profit: a greedy trader buys a clean equip an NPC sells and gambles with the shop's scrolls on it, on his body, lists it at the scrolled value. */
final class BotCraft {
    // behaviour, not game data
    /** Share of the greedy traders (a fifth of the bots) who craft: one bot in ten. */
    static final double SHARE = 0.5;
    /** Most of his spendable mesos one project (equip + scrolls) may cost. */
    static final double BUDGET = 0.3;
    /** Share of the scrolled value he counts on getting (a sale takes a while, a stall undercuts). */
    static final double SELL = 0.9;

    /** One project per bot: char id -> {equip id, the id of his own piece it displaced}. */
    private static final Map<Integer, int[]> PROJECTS = new ConcurrentHashMap<>();

    private BotCraft() {
    }

    static boolean craftsman(int charId) {
        return BotTrade.trader(charId) == BotTrade.Trader.GREEDY && new Random(charId * 0x9E3779B97F4A7C15L).nextDouble() < SHARE;
    }

    /** Chance of k successes in n scrolls at success%. */
    static double chance(int n, int k, int success) {
        double p = success / 100.0;
        double c = 1;
        for (int i = 1; i <= k; i++) {
            c *= (n - k + i) / (double) i;
        }
        return c * Math.pow(p, k) * Math.pow(1 - p, n - k);
    }

    /** Expected profit: the finished item's value over the successes (values[k] for k landed), less the haircut, the fee, the equip and every scroll used (one per slot). */
    static long profit(long buy, int slots, long scrollPrice, int success, long[] values) {
        double ev = 0;
        for (int k = 0; k <= slots; k++) {
            ev += chance(slots, k, success) * (Math.round(SELL * values[k]) - Trade.getFee(values[k]));
        }
        return Math.round(ev) - buy - slots * scrollPrice;
    }

    /** Positive expected profit within the budget. */
    static boolean worth(long buy, int slots, long scrollPrice, int success, long[] values, long spendable) {
        return buy + slots * scrollPrice <= BUDGET * spendable && profit(buy, slots, scrollPrice, success, values) > 0;
    }

    /** The clean equip of the shop list (id -> price) he can wear and gamble on with the shop's scroll for the best expected profit; 0 when none pays. */
    static int pick(Character c, Map<Integer, Long> equips, long spendable) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        int best = 0;
        long most = 0;
        for (Map.Entry<Integer, Long> e : equips.entrySet()) {
            int id = e.getKey();
            int tuc = BotScrolled.tuc(id);
            BotScrolled.Typical t = tuc > 0 && BotGear.slotOf(id) != 0 && BotGear.genderFits(id, c.getGender()) && BotGear.canWear(c, id)
                    ? BotScrolled.gamble(id, BotValue.ownJob(id, c.getJob().getId())) : null;
            if (t == null || t.scroll() == null) {
                continue;
            }
            long[] values = new long[tuc + 1];
            for (int k = 0; k <= tuc; k++) {
                values[k] = BotPrices.fair(outcome((Equip) ii.getEquipById(id), t.scroll(), k));
            }
            long profit = profit(e.getValue(), tuc, t.price(), t.scroll().success(), values);
            if (profit > most && worth(e.getValue(), tuc, t.price(), t.scroll().success(), values, spendable)) {
                best = id;
                most = profit;
            }
        }
        return best;
    }

    /** The item after its slots are used, k of them landed (the others failed, their slots gone). */
    static Equip outcome(Equip clean, BotScrolls.Scroll s, int k) {
        Equip x = BotScrolled.withScrolls(clean, s, k);
        x.setLevel((byte) k);
        x.setUpgradeSlots((byte) 0);
        return x;
    }

    static void mark(Character c, int itemId) {
        PROJECTS.put(c.getId(), new int[]{itemId, 0});
    }

    /** The piece his project displaced (0: the slot was empty). */
    static void displaced(Character c, int itemId) {
        PROJECTS.get(c.getId())[1] = itemId;
    }

    static int displaced(Character c) {
        return PROJECTS.get(c.getId())[1];
    }

    static void release(Character c) {
        PROJECTS.remove(c.getId());
    }

    /** His project: on his body, or in the bag with slots left; a marked one that is gone is forgotten. */
    static Equip project(Character c) {
        int[] m = PROJECTS.get(c.getId());
        if (m == null) {
            return null;
        }
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIPPED, InventoryType.EQUIP}) {
            if (c.getInventory(t).findById(m[0]) instanceof Equip e && (t == InventoryType.EQUIPPED || e.getUpgradeSlots() > 0)) {
                return e;
            }
        }
        release(c);
        return null;
    }

    /** A project in the bag with slots left is kept for the visit that scrolls it. */
    static boolean holds(Character c, Item item) {
        int[] m = PROJECTS.get(c.getId());
        return m != null && m[0] == item.getItemId() && item instanceof Equip e && e.getUpgradeSlots() > 0;
    }

    static void reset() {
        PROJECTS.clear();
    }
}
