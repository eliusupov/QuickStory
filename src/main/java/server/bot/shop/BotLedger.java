package server.bot.shop;

import client.inventory.Item;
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

/** What closed deals say an item is worth, per item id: decayed weighted mean, persisted in `bot_price`. */
public final class BotLedger {
    private static final Logger log = LoggerFactory.getLogger(BotLedger.class);
    private static final long HALF_LIFE_MS = 24L * 3_600_000;
    private static final long DAY_MS = 24L * 3_600_000;
    private static final long FLUSH_MS = 10L * 60_000;
    /** Weights of one close, of a listing or ad price seen, of a clearing price. */
    private static final double CLOSE_WEIGHT = 1;
    private static final double SEEN_WEIGHT = 0.1;
    private static final double CLEAR_WEIGHT = 1;
    /** Eight independent closes weigh as much as the model. */
    private static final double PRIOR_WEIGHT = 8;
    private static final double SOURCE_SHARE = 0.25;
    private static final int SOURCES_FOR_SHARE = 4;
    private static final double OUTLIER_LO = 0.5;
    private static final double OUTLIER_HI = 2;
    /** Same bar as BotWorth's trade-based quote. */
    static final double LIQUID = 0.5;
    private static final long HOUR_MS = 3_600_000L;

    record Row(int item, long price, double weight, int closes, long updated) {
    }

    /** Clock, band and storage; tests inject their own. */
    interface Source {
        long now();

        /** {low, high} of what a clean copy trades at now; high <= 0 = no basis. */
        long[] band(int itemId);

        List<Row> load();

        void save(List<Row> rows);
    }

    static final Source REAL = new Source() {
        public long now() {
            return BotUptime.now();
        }

        public long[] band(int itemId) {
            BotTrade.Band b = BotPrices.range(new Item(itemId, (short) 0, (short) 1));
            return new long[]{b.floor(), b.ceil()};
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

    /** Live state of one item: weight per counterparty decays with the total. */
    private static final class Entry {
        double price;
        double weight;
        int closes;
        long updated;
        final Map<Integer, Double> from = new HashMap<>();
    }

    private static final Map<Integer, Entry> rows = new ConcurrentHashMap<>();
    private static final Set<Integer> dirty = ConcurrentHashMap.newKeySet();
    private static final Set<String> pairs = new HashSet<>();
    private static long pairDay = -1;

    private BotLedger() {
    }

    /** Reads the table, starts the 10-minute write and the hourly [econ] line. */
    public static void start() {
        load();
        TimerManager.getInstance().register(BotLedger::flush, FLUSH_MS, FLUSH_MS);
        TimerManager.getInstance().register(() -> log.info(econLine(botMesos(), BotRoster.bots().size())), HOUR_MS, HOUR_MS);
    }

    private static long botMesos() {
        long sum = 0;
        for (server.bot.Bot b : BotRoster.bots()) {
            sum += b.bot().getMeso();
        }
        return sum;
    }

    /** Median unit price over the liquid items; {median, count}, {0, 0} when none. */
    static long[] index() {
        List<Long> p = new ArrayList<>();
        for (Integer id : new ArrayList<>(rows.keySet())) {
            if (confidence(id) > LIQUID) {
                long v = price(id);
                if (v > 0) {
                    p.add(v);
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
            Entry e = new Entry();
            e.price = r.price();
            e.weight = r.weight();
            e.closes = r.closes();
            e.updated = Math.min(r.updated(), src.now()); // a wall-clock stamp from before the up-time clock counts as fresh
            rows.put(r.item(), e);
            if (e.updated != r.updated()) {
                dirty.add(r.item());
            }
        }
    }

    public static void flush() {
        List<Row> out = new ArrayList<>();
        for (Integer id : new ArrayList<>(dirty)) {
            dirty.remove(id);
            Entry e = rows.get(id);
            if (e != null) {
                synchronized (e) {
                    out.add(new Row(id, Math.round(e.price), e.weight, e.closes, e.updated));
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

    /** Closes seen of the item (decay-free count). */
    static int closes(int itemId) {
        Entry e = rows.get(itemId);
        if (e == null) {
            return 0;
        }
        synchronized (e) {
            return (int) Math.min(Integer.MAX_VALUE, e.closes);
        }
    }

    /** Unit price learned from closes, -1 = none. */
    public static long price(int itemId) {
        Entry e = rows.get(itemId);
        if (e == null) {
            return -1;
        }
        synchronized (e) {
            return e.weight > 0 ? Math.round(e.price) : -1;
        }
    }

    /** 0..1, how much real trade stands behind price(). */
    public static double confidence(int itemId) {
        Entry e = rows.get(itemId);
        if (e == null) {
            return 0;
        }
        synchronized (e) {
            double w = e.weight * decay(src.now() - e.updated);
            return w / (w + PRIOR_WEIGHT);
        }
    }

    /** Every close: stall or merchant sale, completed trade, filled order. unitPrice is per piece; venue is a short tag (trade, stall, merchant, order). */
    public static void close(int itemId, long unitPrice, int qty, int counterpartyId, String venue) {
        if (unitPrice <= 0 || qty <= 0) {
            return;
        }
        long[] band = src.band(itemId);
        if (band[1] > 0 && (unitPrice < band[0] * OUTLIER_LO || unitPrice > band[1] * OUTLIER_HI)) {
            return;
        }
        observe(itemId, unitPrice, CLOSE_WEIGHT, counterpartyId, true);
    }

    /** A listing or an ad price a bot saw, or what a buyer who could not pay had. */
    public static void seen(int itemId, long unitPrice) {
        if (unitPrice > 0 && below(itemId, unitPrice)) {
            observe(itemId, unitPrice, SEEN_WEIGHT, 0, false);
        }
    }

    /** The prior moves toward a clearing price. */
    public static void toward(int itemId, long clearingPrice) {
        if (clearingPrice > 0 && below(itemId, clearingPrice)) {
            observe(itemId, clearingPrice, CLEAR_WEIGHT, 0, false);
        }
    }

    /** An ask nobody took proves nothing about what the item is worth: it may only pull the price down (supply); closes alone raise it. */
    private static boolean below(int itemId, long price) {
        long now = price(itemId);
        long cap = now > 0 ? now : src.band(itemId)[1];
        return cap <= 0 || price < cap;
    }

    private static volatile long richAt = Long.MIN_VALUE;
    private static volatile long rich = Long.MAX_VALUE;

    /** What one bot in ten can pay (owner: the market follows the money people have); refreshed every 10 minutes. */
    public static long rich() {
        long now = System.currentTimeMillis();
        if (now - richAt > FLUSH_MS) {
            richAt = now;
            List<Long> m = new ArrayList<>();
            for (server.bot.Bot b : BotRoster.bots()) {
                m.add((long) b.bot().getMeso());
            }
            if (m.size() >= 10) {
                m.sort(java.util.Comparator.reverseOrder());
                rich = m.get(m.size() / 10);
            }
        }
        return rich;
    }

    private static void observe(int itemId, long price, double w, int cp, boolean close) {
        long now = src.now();
        if (close && cp > 0 && !firstToday(itemId, cp, now)) {
            return;
        }
        Entry e = rows.computeIfAbsent(itemId, k -> new Entry());
        synchronized (e) {
            double f = decay(now - e.updated);
            e.weight *= f;
            e.from.replaceAll((k, v) -> v * f);
            e.from.values().removeIf(v -> v < 1e-6);
            if (cp > 0 && e.from.size() >= SOURCES_FOR_SHARE) {
                double room = (SOURCE_SHARE * e.weight - e.from.getOrDefault(cp, 0.0)) / (1 - SOURCE_SHARE);
                w = Math.min(w, Math.max(0, room));
            }
            if (w > 0) {
                e.price = (e.price * e.weight + price * w) / (e.weight + w);
                e.weight += w;
                if (cp > 0) {
                    e.from.merge(cp, w, Double::sum);
                }
                if (close) {
                    e.closes++;
                }
            }
            e.updated = now;
        }
        dirty.add(itemId);
    }

    /** One close per counterparty and item a day. */
    private static synchronized boolean firstToday(int itemId, int cp, long now) {
        long day = now / DAY_MS;
        if (day != pairDay) {
            pairs.clear();
            pairDay = day;
        }
        return pairs.add(itemId + ":" + cp);
    }

    private static double decay(long ms) {
        return Math.pow(0.5, Math.max(0, ms) / (double) HALF_LIFE_MS);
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
