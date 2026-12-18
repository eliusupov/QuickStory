package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import server.ItemInformationProvider;
import server.Trade;
import config.YamlConfig;
import constants.id.ItemId;
import server.bot.BotClock;
import server.bot.life.BotCashUse;

import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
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
    /** Cash-item uses he tries per project (the handler spaces them 3 s apart), and clean slates he spends on one piece. */
    static final int HAMMER_TRIES = 12, SLATES_MAX = 5;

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

    /** One project per bot: char id -> {equip id, the id of his own piece it displaced, hammers planned, cash-item tries, slates used}. */
    private static final Map<Integer, int[]> PROJECTS = new ConcurrentHashMap<>();
    /** Clean equips he bought at the Free Market for a project: char id -> item ids, adopted at his next gear visit. */
    private static final Map<Integer, Set<Integer>> EXPECT = new ConcurrentHashMap<>();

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

    /** A project: the equip, the hammers to put in first (each +1 slot, paid in NX, counted at their mesos cost), the expected profit and what it costs. */
    record Plan(int id, int hammers, long profit, long cost) {
    }

    /** Hammers he can put in: what he holds and his spare NX buy, when the market knows what one costs. */
    static int hammers(Character c) {
        return BotSlots.hammerMesos() > 0 ? Math.min(BotSlots.HAMMER_MAX, BotCashUse.can(c, BotCashUse.HAMMER)) : 0;
    }

    /** The best number of hammers (0 to `hammers`) for this clean equip bought at `buy` and gambled on with the shop's scroll; null when none pays within the budget. */
    static Plan plan(Character c, int id, long buy, long spendable, int hammers) {
        return plan(c, id, buy, spendable, hammers, null);
    }

    /**
     * owner: everyone strives for a better piece (a 5 attack glove tries for 8, for 10). `keep`: what wearing an outcome instead of his own is worth to him; an
     * outcome counts as the more of its sale and that, so the same sum says when to try again and when to stop.
     */
    static Plan plan(Character c, int id, long buy, long spendable, int hammers, java.util.function.ToLongFunction<Equip> keep) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        int tuc = BotScrolled.tuc(id);
        BotScrolled.Typical t = tuc > 0 && BotGear.slotOf(id) != 0 && BotGear.genderFits(id, c.getGender()) && BotGear.canWear(c, id)
                ? BotScrolled.gamble(id, BotValue.ownJob(id, c.getJob().getId())) : null;
        if (t == null || t.scroll() == null) {
            return null;
        }
        return evaluate((Equip) ii.getEquipById(id), t.scroll(), t.price(), buy, spendable, hammers, Math.max(0, BotSlots.hammerMesos()), keep);
    }

    /** The plan for this clean equip: each hammer count from 0 to `hammers` priced through BotWorth, the hammer at `hammer` mesos. */
    static Plan evaluate(Equip clean, BotScrolls.Scroll scroll, long scrollPrice, long buy, long spendable, int hammers, long hammer) {
        return evaluate(clean, scroll, scrollPrice, buy, spendable, hammers, hammer, null);
    }

    static Plan evaluate(Equip clean, BotScrolls.Scroll scroll, long scrollPrice, long buy, long spendable, int hammers, long hammer, java.util.function.ToLongFunction<Equip> keep) {
        int id = clean.getItemId();
        int tuc = BotScrolled.tuc(id);
        Plan best = null;
        for (int h = 0; h <= (BotSlots.hammerable(clean) ? hammers : 0); h++) {
            int n = tuc + h;
            if (buy + n * scrollPrice > BUDGET * spendable) {
                continue;
            }
            long[] values = new long[n + 1];
            boolean kept = false;
            for (int k = 0; k <= n; k++) {
                Equip made = outcome(clean, scroll, k, h);
                long mine = keep == null ? 0 : keep.applyAsLong(made);
                values[k] = Math.max(BotPrices.fair(made), mine);
                kept |= mine > 0;
            }
            if (keep != null && !kept) {
                continue; // nothing he would wear himself: selling them is the craftsman's trade
            }
            long profit = profit(buy + h * hammer, n, scrollPrice, scroll.success(), values);
            if (profit > 0 && (best == null || profit > best.profit())) {
                best = new Plan(id, h, profit, buy + h * hammer + n * scrollPrice);
            }
        }
        return best;
    }

    /** The clean equip of the shop list (id -> price) he can wear and gamble on with the shop's scroll, rolled by what each returns per meso (BotGear.roll, saving the alternative); null when none pays or he saves. */
    static Plan choose(Character c, Map<Integer, Long> equips, long spendable) {
        int hammers = hammers(c);
        java.util.List<BotGear.Mob> mobs = BotGear.atLevel(c.getLevel());
        java.util.function.ToLongFunction<Equip> keep = craftsman(c.getId()) ? null : e -> BotGear.gain(c, mobs, e, spendable);
        java.util.List<Plan> plans = new java.util.ArrayList<>();
        for (Map.Entry<Integer, Long> e : new java.util.TreeMap<>(equips).entrySet()) {
            Plan p = room(c, e.getKey()) ? plan(c, e.getKey(), e.getValue(), spendable, hammers, keep) : null;
            if (p != null) {
                plans.add(p);
            }
        }
        int at = BotGear.roll(BotGear.draw(c.getId(), 0), true, plans.stream().mapToDouble(p -> (double) (p.profit() + p.cost()) / Math.max(1, p.cost())).toArray());
        return at < 0 ? null : plans.get(at);
    }

    static int pick(Character c, Map<Integer, Long> equips, long spendable) {
        Plan p = choose(c, equips, spendable);
        return p == null ? 0 : p.id();
    }

    /**
     * Most he pays at the Free Market for this clean equip to craft it (the project's expected profit at that price is still positive), 0 when he is no crafter, holds a
     * project or the piece is not a clean one he can use. A price within the limit marks the id so his next visit adopts the piece.
     */
    static long fmLimit(Character c, Item item, long price, long spendable) {
        if (!(item instanceof Equip e) || !craftsman(c.getId()) || BotScrolled.touched(e) || e.getVicious() > 0 || PROJECTS.containsKey(c.getId()) || !room(c, e.getItemId())) {
            return 0;
        }
        Plan p = plan(c, e.getItemId(), price, spendable, hammers(c));
        long shop = BotValue.shopPrice(e.getItemId());
        if (p == null || shop > 0 && price >= shop) { // an NPC sells it for no more: he buys it there
            return 0;
        }
        EXPECT.computeIfAbsent(c.getId(), k -> ConcurrentHashMap.newKeySet()).add(e.getItemId());
        return price + p.profit();
    }

    /** The clean equip he bought for a project becomes it: marked, its scrolls set aside; false when none is in the bag or it no longer pays. */
    static boolean adopt(Character c, long spendable) {
        Set<Integer> ids = EXPECT.get(c.getId());
        for (Item it : ids == null ? java.util.List.<Item>of() : c.getInventory(InventoryType.EQUIP).list()) {
            if (!(it instanceof Equip e) || !ids.contains(e.getItemId()) || BotScrolled.touched(e) || e.getVicious() > 0) {
                continue;
            }
            Plan p = plan(c, e.getItemId(), 0, spendable, hammers(c));
            ids.remove(e.getItemId());
            if (p != null) {
                BotScrolled.Typical t = BotScrolled.gamble(p.id(), BotValue.ownJob(p.id(), c.getJob().getId()));
                mark(c, p.id(), (long) (BotScrolled.tuc(p.id()) + p.hammers()) * t.price(), p.hammers());
                spent(c, BotPrices.fair(e));
                return true;
            }
        }
        return false;
    }

    /** The item after its slots are used, k of them landed (the others failed, their slots gone). */
    static Equip outcome(Equip clean, BotScrolls.Scroll s, int k) {
        return outcome(clean, s, k, 0);
    }

    static Equip outcome(Equip clean, BotScrolls.Scroll s, int k, int hammers) {
        Equip x = BotScrolled.withScrolls(clean, s, k);
        x.setLevel((byte) k);
        x.setUpgradeSlots((byte) 0);
        x.setVicious((short) hammers);
        return x;
    }

    /** The scroll for the project's next free slot, and whether a white scroll goes with it. */
    record Use(int scroll, boolean white) {
    }

    /**
     * His shop scroll, or a chaos scroll of the shop's stock when its expected gain is higher and pays after the fee (BOT-MARKET-DESIGN 2.6), with a white scroll when the
     * slot it saves is worth more than it costs. prices = what the scroll shops ask.
     */
    static Use next(Equip p, BotScrolled.Typical t, Map<Integer, Long> prices) {
        double best = t.scroll() == null ? Double.NEGATIVE_INFINITY : BotSlots.scrollEv(p, t.scroll(), t.price());
        Use use = t.scroll() == null ? null : new Use(t.scroll().id(), false);
        long white = prices.getOrDefault(ItemId.WHITE_SCROLL, -1L);
        for (int id : new TreeSet<>(prices.keySet())) {
            BotScrolls.Scroll s = id / 10000 == 204 ? BotScrolls.scroll(id) : null;
            if (s == null || !s.chaos() || !BotScrolls.scrollFits(id, p.getItemId())) {
                continue;
            }
            int range = YamlConfig.config.server.CHSCROLL_STAT_RANGE;
            for (boolean w : new boolean[]{false, true}) {
                if (w && (white <= 0 || !BotSlots.whiteWorth(p, s.success(), white))) {
                    continue;
                }
                double ev = BotSlots.chaosEv(p, s.success(), range, prices.get(id), white, w);
                if (ev > best && BotSlots.pays(ev)) {
                    best = ev;
                    use = new Use(id, w);
                }
            }
        }
        return use;
    }

    /** The clean slate that most gains on his finished project's failed slot (owned ones at their market value, the shops' at their price), or null when none pays. */
    static BotSlots.Slate slate(Character c, Equip p, Map<Integer, Long> prices) {
        int[] m = PROJECTS.get(c.getId());
        if (m == null || m[4] >= SLATES_MAX) {
            return null;
        }
        Set<Integer> ids = new TreeSet<>(prices.keySet());
        for (Item it : c.getInventory(InventoryType.USE)) {
            ids.add(it.getItemId());
        }
        BotSlots.Slate best = null;
        double most = 0;
        for (int id : ids) {
            BotSlots.Slate s = BotSlots.slate(id);
            if (s == null) {
                continue;
            }
            long price = c.getInventory(InventoryType.USE).findById(id) != null ? BotWorth.unit(new Item(id, (short) 0, (short) 1))[0] : prices.getOrDefault(id, -1L);
            double ev = price < 0 ? 0 : BotSlots.slateEv(p, s, price);
            if (ev > most && BotSlots.pays(ev)) {
                best = s;
                most = ev;
            }
        }
        return best;
    }

    static void slated(Character c) {
        PROJECTS.get(c.getId())[4]++;
    }

    /** Hammers the project still wants in; one cash-item try is counted, and none are left after HAMMER_TRIES. */
    static int hammersLeft(Character c, Equip p) {
        int[] m = PROJECTS.get(c.getId());
        return m == null || ++m[3] > HAMMER_TRIES ? 0 : Math.max(0, m[2] - p.getVicious());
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
        mark(c, itemId, cost, 0);
    }

    static void mark(Character c, int itemId, long cost, int hammers) {
        PROJECTS.put(c.getId(), new int[]{itemId, 0, hammers, 0, 0});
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
        if (m != null && m[0] == item.getItemId() && item instanceof Equip e && e.getUpgradeSlots() > 0) {
            return true;
        }
        return m == null && item instanceof Equip e && EXPECT.getOrDefault(c.getId(), Set.of()).contains(e.getItemId()) && !BotScrolled.touched(e);
    }

    static void reset() {
        PROJECTS.clear();
        BOOKS.clear();
        STOCK.clear();
        EXPECT.clear();
        BotBudget.reset();
    }
}
