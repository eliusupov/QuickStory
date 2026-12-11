package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import server.ItemInformationProvider;
import server.Trade;
import server.bot.BotClock;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** Scrolling for profit: a greedy trader buys a clean equip an NPC sells and gambles with the shop's scrolls on it, on his body, lists it at the scrolled value. */
public final class BotCraft {
    // behaviour, not game data
    /** Share of the greedy traders (a fifth of the bots) who craft: one bot in ten. */
    static final double SHARE = 0.5;
    /** Most of his spendable mesos one project (equip + scrolls) may cost. */
    static final double BUDGET = 0.3;
    /** Share of the scrolled value he counts on getting (a sale takes a while, a stall undercuts). */
    static final double SELL = 0.9;

    /** How long a project's mesos stay set aside (BotBudget) if he never finishes it. */
    static final long HOLD_MS = 30 * 60_000L;
    /** Unsold finished pieces one crafter holds: one, and one more for every STOCK_PER_CLOSES closes the ledger shows for the kind (demand, not hope). */
    static final int STOCK_PER_CLOSES = 4, STOCK_MAX = 4;

    /** Per crafter: spent on equips and scrolls, earned by his sales and NPC sales of failures, pieces finished and sold. */
    record Books(long spent, long earned, int made, int sold) {
        long profit() {
            return earned - spent;
        }
    }

    private static final Map<Integer, Books> BOOKS = new ConcurrentHashMap<>();
    /** Finished pieces not yet sold: char id -> item id -> count. */
    private static final Map<Integer, Map<Integer, Integer>> STOCK = new ConcurrentHashMap<>();
    private static final Object KEY = new Object();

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
            if (!room(c, id)) {
                continue;
            }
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

    /** Pieces of his own making he still holds unsold. */
    static int stock(Character c) {
        return STOCK.getOrDefault(c.getId(), Map.of()).values().stream().mapToInt(Integer::intValue).sum();
    }

    /** He may start another project of this kind: what he holds unsold is under what demand allows. */
    static boolean room(Character c, int itemId) {
        return stock(c) < allowed(itemId);
    }

    /** The unsold pieces of this kind he may hold: one, one more per STOCK_PER_CLOSES closes the ledger shows. */
    static int allowed(int itemId) {
        return Math.min(STOCK_MAX, 1 + BotLedger.closes(itemId) / STOCK_PER_CLOSES);
    }

    /** `cost`: the equip and every scroll of the project, set aside from his spendable mesos until it is over. */
    static void mark(Character c, int itemId, long cost) {
        PROJECTS.put(c.getId(), new int[]{itemId, 0});
        BotBudget.hold(c.getId(), KEY, cost, BotClock.now() + HOLD_MS);
        spent(c, cost);
    }

    static void spent(Character c, long mesos) {
        BOOKS.merge(c.getId(), new Books(mesos, 0, 0, 0), (a, b) -> new Books(a.spent() + b.spent(), a.earned(), a.made(), a.sold()));
    }

    public static Books books(int charId) {
        return BOOKS.getOrDefault(charId, new Books(0, 0, 0, 0));
    }

    /** The project is over: a piece with a landed scroll is stock for the stall, a clean one (no scroll took) goes to the NPC for its price. */
    static void finished(Character c, Equip e) {
        if (e.getLevel() > 0) {
            STOCK.computeIfAbsent(c.getId(), k -> new ConcurrentHashMap<>()).merge(e.getItemId(), 1, Integer::sum);
            BOOKS.merge(c.getId(), new Books(0, 0, 1, 0), (a, b) -> new Books(a.spent(), a.earned(), a.made() + 1, a.sold()));
        } else {
            BOOKS.merge(c.getId(), new Books(0, ItemInformationProvider.getInstance().getPrice(e.getItemId(), 1), 0, 0), (a, b) -> new Books(a.spent(), a.earned() + b.earned(), a.made(), a.sold()));
        }
    }

    /** A sale of one of his own pieces (stall or trade), `price` what reached him after the fee. Called where a bot's shop sells. */
    public static void sold(int charId, int itemId, int qty, int price) {
        Map<Integer, Integer> stock = STOCK.get(charId);
        if (stock == null || stock.getOrDefault(itemId, 0) < qty) {
            return;
        }
        stock.merge(itemId, -qty, Integer::sum);
        BOOKS.merge(charId, new Books(0, price, 0, qty), (a, b) -> new Books(a.spent(), a.earned() + b.earned(), a.made(), a.sold() + b.sold()));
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
        BotBudget.release(c.getId(), KEY);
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
        BOOKS.clear();
        STOCK.clear();
        BotBudget.reset();
    }
}
