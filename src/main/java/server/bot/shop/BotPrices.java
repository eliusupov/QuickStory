package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.Item;
import server.ItemInformationProvider;
import server.bot.BotClock;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Market price per item id: model, demand and sale memory. In memory, lost on restart. */
public final class BotPrices {
    private static final double SHOP_SHARE = 0.75;
    private static final double FLOOR_OVER_NPC = 1.1;
    private static final double PRESSURE_MIN = 0.5;
    private static final double PRESSURE_MAX = 3.0;
    private static final long PRESSURE_HALF_LIFE_MS = 3_600_000;
    private static final int MEMORY = 8;
    private static final double MEMORY_WEIGHT = 0.7;
    private static final double OUTLIER_LO = 0.5;
    private static final double OUTLIER_HI = 2;
    private static final double SPREAD = 0.2;
    private static final double PERCEIVED = 0.1;
    private static final long SEEN_MS = 3_600_000;

    /** Item data; tests inject their own. */
    interface Source {
        int shopPrice(int id);

        long npcSell(int id);

        long farm(int id);

        /** 1 + weight x roll quality for an equip by its own class, else 1. */
        double quality(Item item);

        long now();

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

        public double quality(Item item) {
            if (!(item instanceof Equip e)) {
                return 1;
            }
            double model = model(e.getItemId());
            return BotValue.touched(e) && model > 0 ? BotValue.scrolled(e, BotValue.ownJob(e.getItemId(), 0)) / model
                    : 1 + BotValue.QUALITY_WEIGHT * BotValue.rollQuality(e, BotTrade.REAL.reqJob(e.getItemId()));
        }

        public long now() {
            return BotClock.now();
        }

        public long cap(int id) {
            return BotValue.cap(id);
        }
    };

    static volatile Source src = REAL;

    private static final Map<Integer, ArrayDeque<Double>> sales = new ConcurrentHashMap<>();
    private static final Map<Integer, Set<Integer>> wants = new HashMap<>();
    private static final Map<Integer, Integer> wanters = new ConcurrentHashMap<>();
    private static final Map<Integer, Map<Integer, Long>> seen = new ConcurrentHashMap<>();
    /** Eased supply/demand multiplier per item: {value, stamp of last easing}. */
    private static final Map<Integer, double[]> pressure = new ConcurrentHashMap<>();

    private BotPrices() {
    }

    private static double model(int id) {
        int shop = src.shopPrice(id);
        return shop > 0 ? shop * SHOP_SHARE : src.farm(id);
    }

    /** Per unit (per full stack for stars and bullets). */
    public static long fair(Item item) {
        int id = item.getItemId();
        double model = model(id);
        double mixed = model * pressure(id);
        ArrayDeque<Double> q = sales.get(id);
        if (q != null) {
            double[] v;
            synchronized (q) {
                v = q.stream().mapToDouble(Double::doubleValue).sorted().toArray();
            }
            if (v.length > 0) {
                double med = (v[(v.length - 1) / 2] + v[v.length / 2]) / 2;
                med = Math.max(OUTLIER_LO * model, Math.min(OUTLIER_HI * model, med));
                double w = MEMORY_WEIGHT * Math.min(1, v.length / (double) MEMORY);
                mixed = (1 - w) * mixed + w * med;
            }
        }
        double x = Math.max(floor(id), mixed * src.quality(item));
        long cap = BotValue.touched(item) ? -1 : src.cap(id);
        return Math.round(cap > 0 ? Math.min(cap - 1, x) : x);
    }

    /** Scarce climbs, flooded sinks: sqrt of wanters over listings, eased toward it by an hour half-life. */
    private static double pressure(int id) {
        double raw = Math.sqrt((wanters.getOrDefault(id, 0) + 1.0) / (listed(id) + 1.0));
        double target = Math.max(PRESSURE_MIN, Math.min(PRESSURE_MAX, raw));
        long now = src.now();
        return pressure.compute(id, (k, s) -> {
            if (s == null) {
                return new double[]{1, now};
            }
            double keep = Math.pow(0.5, Math.max(0, now - s[1]) / (double) PRESSURE_HALF_LIFE_MS);
            return new double[]{target + (s[0] - target) * keep, Math.max(now, s[1])};
        })[0];
    }

    /** 0.8 .. 1.2 x fair. */
    public static BotTrade.Band range(Item item) {
        long f = fair(item);
        return new BotTrade.Band(Math.round(f * (1 - SPREAD)), Math.round(f * (1 + SPREAD)));
    }

    /** Fair x (1 +- 10%), fixed per bot and item. */
    public static long perceived(Character bot, Item item) {
        double u = new Random(bot.getId() * 31L + item.getItemId()).nextDouble() * 2 - 1;
        return Math.round(fair(item) * (1 + PERCEIVED * u));
    }

    /** Nobody lists under what an NPC pays. */
    public static long floor(int itemId) {
        return Math.round(src.npcSell(itemId) * FLOOR_OVER_NPC);
    }

    /** A stall or trade sale; price is the total for qty. */
    public static void sold(Item item, int qty, long price) {
        if (qty <= 0 || price <= 0) {
            return;
        }
        double norm = price / (double) qty / src.quality(item);
        double model = model(item.getItemId());
        if (model <= 0 || norm < OUTLIER_LO * model || norm > OUTLIER_HI * model) {
            return;
        }
        ArrayDeque<Double> q = sales.computeIfAbsent(item.getItemId(), k -> new ArrayDeque<>());
        synchronized (q) {
            q.addLast(norm);
            if (q.size() > MEMORY) {
                q.removeFirst();
            }
        }
    }

    /** Items that have changed hands: the ones that resell. */
    static Set<Integer> traded() {
        return Set.copyOf(sales.keySet());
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

    /** A bot walked up to this owner's stall and saw the item listed (supply). */
    public static void seen(int ownerId, int itemId) {
        seen.computeIfAbsent(itemId, k -> new ConcurrentHashMap<>()).put(ownerId, src.now());
    }

    private static int listed(int id) {
        Map<Integer, Long> m = seen.get(id);
        if (m == null) {
            return 0;
        }
        long cut = src.now() - SEEN_MS;
        m.values().removeIf(t -> t < cut);
        return m.size();
    }

    static void reset() {
        sales.clear();
        wants.clear();
        wanters.clear();
        seen.clear();
        pressure.clear();
        src = REAL;
    }
}
