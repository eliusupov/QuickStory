package server.bot.shop;

import constants.inventory.ItemConstants;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.TimerManager;
import server.bot.BotRoster;
import server.bot.BotUptime;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The market's own price per item id (owner): one price, persisted in `bot_price`, moved at most once per 10 minutes by the balance of what happened to the copies on sale.
 * For it: each copy sold at the price. Against it: each listing at or under it that a buyer with a use for it left for its price, a buyer who could not pay
 * (never under what he had; a sale outweighs him), and, a quarter each, every copy its seller gave up on unsold. FULL outcomes on one side move it 10%, fewer or a mixed
 * ten minutes their share, an even one nothing; nobody looking leaves it. How long a copy waited for a buyer to walk past says nothing, so a thin market holds its price.
 * It never leaves the NPC floor and the store ceiling, and starts at BotWorth's estimate (capped at what the median bot has for items no store sells).
 */
public final class BotLedger {
    private static final Logger log = LoggerFactory.getLogger(BotLedger.class);
    private static final long DAY_MS = 24L * 3_600_000;
    static final long TICK_MS = 10L * 60_000;
    static final double STEP = 0.1;
    /** A sale this far under the price is a bargain (BotAsk's mistakes sell at 10-25%), not demand. */
    static final double SALE_SHARE = 0.85;
    /** A copy its seller gave up on, unsold down its whole ladder, against a sale at the price: most copies of a thin item never meet their buyer, so one alone says little. */
    static final double GIVE_UP = 0.25;
    /** Outcomes on one side in ten minutes that move the price the whole STEP; one sale alone is no trend. */
    static final int FULL = 3;
    /** Sales an item needs to count in the [econ] price index. */
    static final int LIQUID_CLOSES = 8;
    private static final long HOUR_MS = 3_600_000L;
    /** With no store ceiling, scarcity alone lifts a price this far over the last price a sale or a markdown set, no further: an Old Raggedy Cape nobody listed went from 167k to 3b in a day. */
    static final double SCARCE_MAX = 2;

    record Row(int item, long price, double weight, int closes, long updated) {
    }

    /** Clock, limits and storage; tests inject their own. */
    interface Source {
        long now();

        /** {floor, ceiling (<= 0 none), starting estimate} of a clean copy. */
        long[] limits(int itemId);

        List<Row> load();

        void save(List<Row> rows);

        /** a is strictly better than b in every way that matters (stats, needs, slots); false when they are not comparable. */
        default boolean better(int a, int b) {
            return false;
        }
    }

    static final Source REAL = new Source() {
        public long now() {
            return BotUptime.now();
        }

        public long[] limits(int itemId) {
            return BotPrices.limits(itemId);
        }

        public boolean better(int a, int b) {
            return BotPrices.better(a, b);
        }

        public List<Row> load() {
            List<Row> out = new ArrayList<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT item, price, weight, closes, updated FROM bot_price");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Row(rs.getInt(1), rs.getLong(2), rs.getDouble(3), rs.getInt(4), rs.getLong(5)));
                }
            } catch (SQLException | RuntimeException e) {
                log.warn("bot_price not read: {}", e.toString());
            }
            return out;
        }

        public void save(List<Row> rows) {
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("INSERT INTO bot_price (item, price, weight, closes, updated) VALUES (?,?,?,?,?) "
                         + "ON DUPLICATE KEY UPDATE price = VALUES(price), weight = VALUES(weight), closes = VALUES(closes), updated = VALUES(updated)")) {
                for (Row r : rows) {
                    ps.setInt(1, r.item());
                    ps.setLong(2, r.price());
                    ps.setDouble(3, r.weight());
                    ps.setInt(4, r.closes());
                    ps.setLong(5, r.updated());
                    ps.addBatch();
                }
                ps.executeBatch();
            } catch (SQLException | RuntimeException e) {
                log.warn("bot_price not saved: {}", e.toString());
            }
        }
    };

    static volatile Source src = REAL;

    /** One item: its price and what the current 10 minutes saw (copies sold at the price, listings left for their price, copies given up on; the most a buyer who could not pay had, -1 none). */
    private static final class Entry {
        long price, anchor; // anchor: the last price a sale or a markdown set (saved in bot_price.weight)
        int closes;
        long updated;
        int at, dear, gone;
        long had = -1;
    }

    private static final Map<Integer, Entry> rows = new ConcurrentHashMap<>();
    private static final Set<Integer> dirty = ConcurrentHashMap.newKeySet();
    private static final Set<String> pairs = new HashSet<>();
    private static long pairDay = -1;

    private BotLedger() {
    }

    /** Reads the table, starts the 10-minute move and write, and the hourly [econ] line. */
    public static void start() {
        load();
        restart();
        TimerManager.getInstance().register(() -> {
            tick();
            flush();
        }, TICK_MS, TICK_MS);
        TimerManager.getInstance().register(() -> log.info(econLine(botMesos(), BotRoster.bots().size())), HOUR_MS, HOUR_MS);
    }

    private static long botMesos() {
        long sum = 0;
        for (server.bot.Bot b : BotRoster.bots()) {
            sum += b.bot().getMeso();
        }
        return sum;
    }

    /** Median price over the items sold LIQUID_CLOSES times or more; {median, count}, {0, 0} when none. */
    static long[] index() {
        List<Long> p = new ArrayList<>();
        for (Entry e : rows.values()) {
            synchronized (e) {
                if (e.closes >= LIQUID_CLOSES && e.price > 0) {
                    p.add(e.price);
                }
            }
        }
        if (p.isEmpty()) {
            return new long[]{0, 0};
        }
        p.sort(null);
        int n = p.size();
        return new long[]{n % 2 == 1 ? p.get(n / 2) : (p.get(n / 2 - 1) + p.get(n / 2)) / 2, n};
    }

    static String econLine(long botMesos, int bots) {
        long[] ix = index();
        return String.format("[econ] last hour: bots=%d mesos=%d price index=%d over %d liquid items", bots, botMesos, ix[0], ix[1]);
    }

    static void load() {
        for (Row r : src.load()) {
            if (r.price() <= 0) {
                continue;
            }
            Entry e = new Entry();
            e.price = r.price();
            e.anchor = r.weight() > 1 ? Math.round(r.weight()) : 0;
            e.closes = r.closes();
            e.updated = r.updated();
            rows.put(r.item(), e);
        }
    }

    /** Once: equips with no store ceiling saved before prices had an anchor climbed on scarcity alone; over SCARCE_MAX x the estimate they restart at it. */
    static void restart() {
        rows.forEach((id, e) -> {
            if (e.anchor > 0) {
                return;
            }
            try {
                long[] l = src.limits(id);
                long est = Math.max(1, clamp(l[2], l));
                if (id / 1_000_000 == 1 && l[1] <= 0 && e.price > SCARCE_MAX * est) {
                    log.info("[runaway] {} at {} restarts at {}", id, e.price, est);
                    e.price = est;
                    e.updated = src.now();
                }
            } catch (RuntimeException x) {
                log.warn("[runaway] {} not checked: {}", id, x.toString());
            }
            e.anchor = e.price;
            dirty.add(id);
        });
    }

    public static void flush() {
        List<Row> out = new ArrayList<>();
        for (Integer id : new ArrayList<>(dirty)) {
            dirty.remove(id);
            Entry e = rows.get(id);
            if (e != null) {
                synchronized (e) {
                    out.add(new Row(id, e.price, e.anchor, e.closes, e.updated));
                }
            }
        }
        if (!out.isEmpty()) {
            src.save(out);
        }
    }

    /** Ids that have closed at least once: the ones that resell. */
    static Set<Integer> traded() {
        Set<Integer> out = new HashSet<>();
        rows.forEach((id, e) -> {
            if (e.closes > 0) {
                out.add(id);
            }
        });
        return out;
    }

    /** Sales seen of the item. */
    static int closes(int itemId) {
        Entry e = rows.get(itemId);
        if (e == null) {
            return 0;
        }
        synchronized (e) {
            return e.closes;
        }
    }

    /** The market's price per piece (per full stack for stars and bullets), -1 = the market has not met the item yet. */
    public static long price(int itemId) {
        Entry e = rows.get(itemId);
        if (e == null) {
            return -1;
        }
        synchronized (e) {
            return e.price;
        }
    }

    /** 1 once the market has its own price for the item, else 0. */
    public static double confidence(int itemId) {
        return price(itemId) > 0 ? 1 : 0;
    }

    private static Entry entry(int itemId) {
        Entry e = rows.get(itemId);
        if (e != null) {
            return e;
        }
        long[] l = src.limits(itemId);
        Entry n = new Entry();
        n.price = n.anchor = Math.max(1, clamp(l[2], l));
        n.updated = src.now();
        Entry old = rows.putIfAbsent(itemId, n);
        dirty.add(itemId);
        return old != null ? old : n;
    }

    private static long clamp(long v, long[] l) {
        return Math.max(l[0], l[1] > 0 ? Math.min(l[1], v) : v);
    }

    /** Every sale: stall or merchant sale, completed trade, filled order. unitPrice is per piece; a buyer raises an item at most once a day. */
    public static void close(int itemId, long unitPrice, int qty, int counterpartyId, String venue) {
        if (unitPrice <= 0 || qty <= 0) {
            return;
        }
        boolean first = counterpartyId <= 0 || firstToday(itemId, counterpartyId, src.now());
        Entry e = entry(itemId);
        synchronized (e) {
            e.closes++;
            if (first && unitPrice >= SALE_SHARE * e.price) {
                e.at++;
            }
        }
        dirty.add(itemId);
    }

    /** A buyer wanted the item at a stall and could not pay: had is the most he could pay per piece. */
    public static void wanted(int itemId, long had) {
        Entry e = entry(itemId);
        synchronized (e) {
            e.had = Math.max(e.had, Math.max(0, had));
        }
    }

    /** A buyer with a use for the item left a listing at or under the price for what it cost (BotPrices.dear). */
    public static void dear(int itemId) {
        Entry e = entry(itemId);
        synchronized (e) {
            e.dear++;
        }
    }

    /** A seller gave up on a copy nobody bought down its whole ladder (BotAsk). */
    public static void gaveUp(int itemId) {
        Entry e = entry(itemId);
        synchronized (e) {
            e.gone++;
        }
    }

    /** The 10-minute move of every item by what its copies met: sold at the price, left for their price or given up on. */
    static void tick() {
        for (Map.Entry<Integer, Entry> m : rows.entrySet()) {
            Entry e = m.getValue();
            long had;
            int at, dear, gone;
            synchronized (e) {
                at = e.at;
                dear = e.dear;
                gone = e.gone;
                had = e.had;
                e.at = e.dear = e.gone = 0;
                e.had = -1;
            }
            double up = at, down = dear + GIVE_UP * gone + (had >= 0 && at == 0 ? 1 : 0); // a sale outweighs a buyer who could not pay
            // owner: scarcity lifts a price too: wanted by someone, nobody listing it, nothing sold, left or given up on
            boolean scarce = up == 0 && down == 0 && BotPrices.wanted(m.getKey()) > 0 && BotPrices.listed(m.getKey()) == 0;
            if (up == down && !scarce) { // nobody looked, or as many sold at the price as were left: supply meets demand
                continue;
            }
            long[] l = src.limits(m.getKey());
            if (scarce && l[1] <= 0 && e.price >= SCARCE_MAX * e.anchor) {
                continue;
            }
            // owner: the move is as big as the market is one-sided, by what happened to the copies on sale
            double net = scarce ? 1 : (up - down) / Math.max(FULL, up + down);
            synchronized (e) {
                long next = net > 0 ? Math.round(Math.ceil(e.price * (1 + STEP * net))) : Math.max(Math.round(e.price * (1 + STEP * net)), Math.min(had, e.price));
                e.price = Math.max(1, clamp(next, l));
                if (!scarce) {
                    e.anchor = e.price;
                }
                e.updated = src.now();
            }
            dirty.add(m.getKey());
        }
        ladder();
    }

    private static final int AMMO_IDS = 20; // Item.wz: stars are 2070000-2070018, bullets fewer

    /** owner: a better item never costs less than a worse one; a broken pair meets at its sales-weighted price, so scarcity moves a price only inside the gap. */
    static void ladder() {
        for (int w : List.copyOf(rows.keySet())) { // a better star or bullet nobody has sold yet counts too, at its estimate
            int first = w / 1000 * 1000;
            for (int b = first; ItemConstants.isRechargeable(w) && b < first + AMMO_IDS; b++) {
                if (!rows.containsKey(b) && src.better(b, w) && price(w) > src.limits(b)[2]) {
                    entry(b);
                }
            }
        }
        Map<Integer, List<Integer>> families = new HashMap<>();
        for (int id : rows.keySet()) {
            int f = family(id);
            if (f > 0) {
                families.computeIfAbsent(f, k -> new ArrayList<>()).add(id);
            }
        }
        for (List<Integer> ids : families.values()) {
            for (int b : ids) {
                for (int w : ids) {
                    if (b != w && src.better(b, w)) {
                        meet(b, rows.get(b), w, rows.get(w));
                    }
                }
            }
        }
    }

    private static void meet(int b, Entry better, int w, Entry worse) {
        long pb, pw;
        int cb, cw;
        synchronized (better) {
            pb = better.price;
            cb = better.closes;
        }
        synchronized (worse) {
            pw = worse.price;
            cw = worse.closes;
        }
        if (pb >= pw) {
            return;
        }
        boolean gone = ItemConstants.isRechargeable(b) && BotPrices.listed(b) == 0; // owner: only what is on the market counts: better stars nobody sells do not hold these down
        long p = gone ? pw : cb + cw == 0 ? (pb + pw) / 2 : Math.round(((double) cb * pb + (double) cw * pw) / (cb + cw));
        set(b, better, p);
        set(w, worse, p);
        log.info("[ladder] {} under worse {}: {} / {} meet at {}", b, w, pb, pw, p);
    }

    private static void set(int id, Entry e, long p) {
        long[] l = src.limits(id);
        synchronized (e) {
            e.price = Math.max(1, clamp(p, l));
            e.anchor = Math.min(e.anchor, e.price); // meeting a pricier neighbour is no sale: it never raises the anchor
            e.updated = src.now();
        }
        dirty.add(id);
    }

    /** Items that compare: one kind of ammo (stars, bullets, bow or crossbow arrows) or one kind of equip; -1 for the rest. */
    static int family(int id) {
        if (ItemConstants.isRechargeable(id) || ItemConstants.isArrow(id)) {
            return id / 1000;
        }
        return id / 1_000_000 == 1 ? id / 10_000 : -1;
    }

    /** One raise per buyer and item a day. */
    private static synchronized boolean firstToday(int itemId, int cp, long now) {
        long day = now / DAY_MS;
        if (day != pairDay) {
            pairs.clear();
            pairDay = day;
        }
        return pairs.add(itemId + ":" + cp);
    }

    /** Bots log in over the first minutes after a start: a median read then (a few hundred mesos) would cap every scrolled copy for a whole tick. */
    static final long MEDIAN_MS = 60_000;
    private static volatile long medianAt;
    private static volatile long median = Long.MAX_VALUE;

    /** What the median bot has; refreshed every minute, no cap while fewer than 10 bots are on. */
    public static long median() {
        long now = System.currentTimeMillis();
        if (medianAt == 0 || now - medianAt > MEDIAN_MS) {
            List<Long> m = new ArrayList<>();
            for (server.bot.Bot b : BotRoster.bots()) {
                m.add((long) b.bot().getMeso());
            }
            long v = median(m);
            if (v > 0) {
                median = v;
                medianAt = now;
            }
        }
        return median;
    }

    /** The median of the mesos, at least 1; 0 for fewer than 10 bots. */
    static long median(List<Long> mesos) {
        if (mesos.size() < 10) {
            return 0;
        }
        List<Long> m = new ArrayList<>(mesos);
        m.sort(null);
        return Math.max(1, m.get(m.size() / 2));
    }

    /** The S-th highest buyer limit (S units listed), the highest when none is listed, low when S exceeds the buyers; never above ceil. */
    public static long clearing(List<Long> buyerLimits, int unitsListed, long low, long ceil) {
        List<Long> sorted = new ArrayList<>(buyerLimits);
        sorted.sort(java.util.Comparator.reverseOrder());
        int s = Math.max(1, unitsListed);
        long p = s > sorted.size() ? low : sorted.get(s - 1);
        return Math.min(ceil, Math.max(low, p));
    }

    static void reset() {
        rows.clear();
        dirty.clear();
        synchronized (BotLedger.class) {
            pairs.clear();
            pairDay = -1;
        }
        src = REAL;
    }
}
