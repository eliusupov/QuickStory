package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.bot.BotClock;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Market price per item id: the model drawn toward the ledger, the persona noise, the listings seen. */
public final class BotPrices {
    private static final double SHOP_SHARE = 0.75;
    private static final double FLOOR_OVER_NPC = 1.1;
    private static final double SPREAD = 0.2;
    private static final double PERCEIVED = 0.1;
    private static final double PERCEIVED_NOOB = 0.25;
    private static final double PERCEIVED_MERCHANT = 0.03;
    private static final int NOOB_LEVEL = 30;
    private static final long SEEN_MS = 3_600_000;

    /** Item data; tests inject their own. */
    interface Source {
        int shopPrice(int id);

        long npcSell(int id);

        long farm(int id);

        /** 1 + weight x roll quality for an equip by its own class, else 1. */
        double quality(Item item);

        long now();

        default int slotMax(int id) {
            return 1;
        }

        /** WZ price of recharging one missing star or bullet. */
        default double unitPrice(int id) {
            return 0;
        }

        /** The most a clean copy is worth, -1 for none. */
        default long cap(int id) {
            return shopPrice(id);
        }
    }

    static final Source REAL = new Source() {
        public int shopPrice(int id) {
            return BotValue.marketShopPrice(id);
        }

        public long npcSell(int id) {
            return Math.max(0, ItemInformationProvider.getInstance().getPrice(id, 1));
        }

        public long farm(int id) {
            return BotValue.value(id);
        }

        /**
         * This copy's worth over a clean one's today (BotWorth), so a scrolled or lucky copy sold at its own worth is a sale at the price. Before, a scrolled copy was measured
         * against the item's starting estimate: once the price had moved from it, such a sale read as a bargain (price above the estimate) or as demand at any price (below it).
         */
        public double quality(Item item) {
            if (!(item instanceof Equip)) {
                return 1;
            }
            long clean = BotWorth.fair(item.getItemId());
            return clean > 0 ? BotWorth.unit(item)[0] / (double) clean : 1;
        }

        public long now() {
            return BotClock.now();
        }

        public long cap(int id) {
            return BotValue.cap(id);
        }

        public int slotMax(int id) {
            return ItemInformationProvider.getInstance().getSlotMax(null, id);
        }

        public double unitPrice(int id) {
            return ItemInformationProvider.getInstance().getUnitPrice(id);
        }
    };

    static volatile Source src = REAL;

    private static final Map<Integer, Set<Integer>> wants = new HashMap<>();
    private static final Map<Integer, Integer> wanters = new ConcurrentHashMap<>();
    private static final Map<Integer, Map<Integer, Long>> seen = new ConcurrentHashMap<>();

    private BotPrices() {
    }

    private static double model(int id) {
        int shop = src.shopPrice(id);
        return shop > 0 ? shop * SHOP_SHARE : src.farm(id);
    }

    /** Per unit (per full stack for stars and bullets): the model, drawn toward the ledger as its confidence grows. */
    public static long fair(Item item) {
        if (src == REAL) {
            return BotWorth.unit(item)[0];
        }
        int id = item.getItemId();
        long learned = BotLedger.price(id);
        double c = learned > 0 ? BotLedger.confidence(id) : 0;
        double clean = (1 - c) * model(id) + c * learned;
        double x = Math.max(floor(id), clean * src.quality(item));
        long cap = storeCap(item);
        return Math.round(Math.min(cap, x));
    }

    /** {floor, ceiling (-1 none), starting estimate} of a clean copy: the market's limits (BotLedger). */
    static long[] limits(int id) {
        if (src == REAL) {
            return BotWorth.limits(id);
        }
        long cap = src.cap(id);
        return new long[]{floor(id), cap > 0 ? cap - 1 : -1, Math.round(model(id))};
    }

    /** BotValue's comparison; with injected test data nothing compares. */
    static boolean better(int a, int b) {
        return src == REAL && BotValue.better(a, b);
    }

    /** BotWorth's low..high; with injected test data 0.8 .. 1.2 x fair. */
    public static BotTrade.Band range(Item item) {
        if (src == REAL) {
            long[] u = BotWorth.unit(item);
            return new BotTrade.Band(u[1], u[2]);
        }
        long f = fair(item);
        return new BotTrade.Band(Math.round(f * (1 - SPREAD)), Math.round(f * (1 + SPREAD)));
    }

    /** Most an average-or-worse copy is worth: BotWorth's store cap, or with injected test data the source's cap less 1. */
    static long storeCap(Item item) {
        if (src == REAL) {
            return BotWorth.storeCap(item);
        }
        long cap = BotWorth.overStore(item) ? -1 : src.cap(item.getItemId());
        return cap > 0 ? cap - 1 : Long.MAX_VALUE;
    }

    /** Fair x (1 +- width of his persona), fixed per bot and item. */
    public static long perceived(Character bot, Item item) {
        double width = BotMerchant.is(bot.getId()) ? PERCEIVED_MERCHANT : bot.getLevel() < NOOB_LEVEL ? PERCEIVED_NOOB : PERCEIVED;
        double u = new Random(bot.getId() * 31L + item.getItemId()).nextDouble() * 2 - 1;
        long p = Math.round(fair(item) * (1 + width * u)), cap = storeCap(item);
        return p <= cap ? p : Math.round(cap * (1 - width * (u + 1) / 2)); // owner: a range, not every seller at the cap
    }

    // ponytail: stall owner+item -> when the market last heard it was too dear, grows with listings; emptied of the old ones past DEAR_MAX
    private static final Map<Long, Long> DEAR = new ConcurrentHashMap<>();
    private static final int DEAR_MAX = 20_000;

    /**
     * A buyer with a use for a listing left it for its price (ask and worth: the listing's totals). The market hears it when the ask was at or under the copy's worth,
     * once per stall, item and ten minutes: a listing is one voice however many walk past it, as a copy sells once.
     */
    public static void dear(int sellerId, int itemId, long ask, long worth) {
        if (ask > worth) {
            return;
        }
        long now = src.now(), key = ((long) sellerId << 32) | itemId;
        Long last = DEAR.get(key);
        if (last != null && now - last < BotLedger.TICK_MS) {
            return;
        }
        if (DEAR.size() > DEAR_MAX) {
            DEAR.values().removeIf(t -> now - t >= BotLedger.TICK_MS);
        }
        DEAR.put(key, now);
        BotLedger.dear(itemId);
    }

    /** owner: a white scroll never goes for less than this (Inkwell sells it at 2.5m); 0 = no such floor. */
    static long least(int itemId) {
        return itemId == constants.id.ItemId.WHITE_SCROLL ? 500_000 : 0;
    }

    /** Nobody lists under what an NPC pays, nor under the owner's floor. */
    public static long floor(int itemId) {
        return Math.max(least(itemId), Math.round(src.npcSell(itemId) * FLOOR_OVER_NPC));
    }

    /** A stall or trade sale; price is the total for qty. */
    public static void sold(Item item, int qty, long price) {
        close(item, qty, price, 0, "stall");
    }

    /** A close for the ledger, by clean unit price; counterparty 0 = unknown. */
    public static void close(Item item, int qty, long price, int counterpartyId, String venue) {
        if (qty <= 0 || price <= 0) {
            return;
        }
        double q = src.quality(item);
        int id = item.getItemId();
        // a short stack of stars or bullets is the full set less its recharge; the ledger keeps the full set's price
        double each = ItemConstants.isRechargeable(id) ? price + BotWorth.recharge(qty, src.slotMax(id), src.unitPrice(id)) : price / (double) qty;
        BotLedger.close(id, Math.round(each / (q > 0 ? q : 1)), qty, counterpartyId, venue);
    }

    /** Items that have changed hands: the ones that resell. */
    static Set<Integer> traded() {
        return BotLedger.traded();
    }

    /** The ids a bot's current plan names (demand). */
    public static void want(int charId, Set<Integer> ids) {
        synchronized (wants) {
            Set<Integer> old = ids.isEmpty() ? wants.remove(charId) : wants.put(charId, Set.copyOf(ids));
            if (old != null) {
                old.forEach(i -> wanters.merge(i, -1, Integer::sum));
            }
            ids.forEach(i -> wanters.merge(i, 1, Integer::sum));
        }
    }

    /** The ids his current plan names: what he looks for in the Free Market. */
    public static Set<Integer> wantedBy(int charId) {
        synchronized (wants) {
            return wants.getOrDefault(charId, Set.of());
        }
    }

    /** A bot walked up to this owner's stall and saw the item listed (supply). */
    public static void seen(int ownerId, int itemId) {
        seen.computeIfAbsent(itemId, k -> new ConcurrentHashMap<>()).put(ownerId, src.now());
    }

    /** Bots whose plan wants the item now (demand). */
    static int wanted(int id) {
        return wanters.getOrDefault(id, 0);
    }

    /** True when some stall other than this owner's listed the item lately (supply he competes with). */
    static boolean othersList(int id, int ownerId) {
        listed(id);
        Map<Integer, Long> m = seen.get(id);
        return m != null && m.keySet().stream().anyMatch(o -> o != ownerId);
    }

    public static int listed(int id) {
        Map<Integer, Long> m = seen.get(id);
        if (m == null) {
            return 0;
        }
        long cut = src.now() - SEEN_MS;
        m.values().removeIf(t -> t < cut);
        return m.size();
    }

    static void reset() {
        wants.clear();
        wanters.clear();
        seen.clear();
        DEAR.clear();
        src = REAL;
        BotLedger.reset();
    }
}
