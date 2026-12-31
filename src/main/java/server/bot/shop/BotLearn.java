package server.bot.shop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.bot.BotRoster;
import server.bot.BotUptime;
import server.bot.brain.BotData;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntUnaryOperator;

/**
 * How each bot's own asks and bids fared, per item class (BotOrders.Cat): an EWMA multiplier on the ledger price, kept in `bot_learn`.
 * Asks that go unsold or are turned down drift down, asks taken at once drift up; bids turned down drift up, bids taken at once drift down.
 * The multiplier stays within one BotAsk markdown step either way; its callers keep the NPC floor and the ledger's own ceiling.
 * owner (2027-01-01): the ledger carries an item's price, the multiplier only his habit. Down to 0.9^7 the unsold junk of a class dragged his asks for all of it to half the price:
 * what buyers wanted sold far under the price (72% in BotMarketSimTest, 55-70% live), and a sale under 85% of the price is no demand to the ledger, so those prices never rose.
 */
public final class BotLearn {
    private static final Logger log = LoggerFactory.getLogger(BotLearn.class);
    static final double LO = BotAsk.MARKDOWN, HI = 1 / BotAsk.MARKDOWN;
    /** Learning rate per sample: a merchant moves fast, a noob slowly. */
    static final double RATE = 0.15, RATE_MERCHANT = 0.3, RATE_NOOB = 0.05;
    static final int NOOB_LEVEL = 30;
    /** An ask taken within this much up-time of listing sold instantly. */
    static final long QUICK_MS = 10L * 60_000;
    static final long SAVE_MS = 5L * 60_000;

    record Row(double ask, double bid) {
    }

    interface Store {
        Map<Integer, Map<String, Row>> load() throws SQLException;

        void save(int botId, Map<String, Row> rows) throws SQLException;
    }

    static final Store REAL = new Store() {
        public Map<Integer, Map<String, Row>> load() throws SQLException {
            Map<Integer, Map<String, Row>> out = new HashMap<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT bot_id, cls, ask, bid FROM bot_learn");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.computeIfAbsent(rs.getInt(1), k -> new ConcurrentHashMap<>()).put(rs.getString(2), new Row(rs.getDouble(3), rs.getDouble(4)));
                }
            }
            return out;
        }

        public void save(int botId, Map<String, Row> rows) throws SQLException {
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("INSERT INTO bot_learn (bot_id, cls, ask, bid) VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE ask = VALUES(ask), bid = VALUES(bid)")) {
                for (Map.Entry<String, Row> e : rows.entrySet()) {
                    ps.setInt(1, botId);
                    ps.setString(2, e.getKey());
                    ps.setDouble(3, e.getValue().ask());
                    ps.setDouble(4, e.getValue().bid());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
    };

    static volatile Store store = REAL;
    /** A bot's level, 99 when unknown; tests inject their own. */
    static final IntUnaryOperator REAL_LEVEL = id -> {
        server.bot.Bot b = BotRoster.BOTS.get(id);
        return b == null ? 99 : b.bot().getLevel();
    };
    static volatile IntUnaryOperator level = REAL_LEVEL;
    private static final Map<Integer, Map<String, Row>> ROWS = new ConcurrentHashMap<>();
    private static final Set<Integer> DIRTY = ConcurrentHashMap.newKeySet();
    private static volatile long savedAt = Long.MIN_VALUE;

    private BotLearn() {
    }

    static double rate(int botId, int level) {
        return BotMerchant.is(botId) ? RATE_MERCHANT : level < NOOB_LEVEL ? RATE_NOOB : RATE;
    }

    /** Reads the table once the up-time clock runs. */
    public static void start() {
        try {
            ROWS.putAll(store.load());
        } catch (SQLException | RuntimeException ex) {
            log.warn("bot_learn not read: {}", ex.toString());
        }
    }

    private static Map<String, Row> rows(int botId) {
        return ROWS.computeIfAbsent(botId, id -> new ConcurrentHashMap<>());
    }

    /** The multiplier on his asks / bids for the class, 1 when nothing was learned. */
    static double ask(int botId, BotOrders.Cat c) {
        Row r = rows(botId).get(c.name());
        return r == null ? 1 : clamp(r.ask()); // rows saved when the range was wider
    }

    static double bid(int botId, BotOrders.Cat c) {
        Row r = rows(botId).get(c.name());
        return r == null ? 1 : clamp(r.bid());
    }

    /** His ask for the class: base x multiplier, a rise never past `cap` (the ledger's high) unless base is already above it, never under `floor` (the NPC's). */
    static long ask(int botId, BotOrders.Cat c, long base, long cap, long floor) {
        double m = ask(botId, c);
        long x = Math.round(base * m);
        return Math.max(m > 1 ? Math.min(x, Math.max(base, cap)) : x, Math.min(base, floor));
    }

    /** His opening bid for the class: open x multiplier, never above his limit. */
    static long bid(int botId, BotOrders.Cat c, long open, long limit) {
        return Math.min(limit, Math.round(open * bid(botId, c)));
    }

    /** An ask session passed with the item unsold. */
    static void unsold(int botId, BotOrders.Cat c) {
        sample(botId, c, true, LO);
    }

    /** The stall sold the item: `listedUp` (BotUptime) is when its first ask went up, `sessions` how many asks it took. */
    static void sold(int botId, BotOrders.Cat c, long listedUp, int sessions) {
        // owner: any sale pulls back toward the market (the ledger now carries its price); before, only a quick one did, so unsold markdowns ratcheted asks to LO
        sample(botId, c, true, sessions <= 1 && BotUptime.now() - listedUp <= QUICK_MS ? HI : 1);
    }

    /** A haggled deal ended: the price decided it when it was agreed at once, or failed for the price. */
    static void deal(int botId, BotDealFsm.Session s, boolean ok) {
        if (s.lines.isEmpty() || s.role != BotDealFsm.Role.SELLER && s.role != BotDealFsm.Role.BUYER) {
            return;
        }
        boolean selling = s.role == BotDealFsm.Role.SELLER;
        BotOrders.Cat c = BotPlan.cat(s.lines.get(0).itemId);
        if (ok && s.rounds == 0) {
            sample(botId, c, selling, selling ? HI : LO);
        } else if (!ok && (s.failed == BotDealFsm.Fail.PRICE || s.failed == BotDealFsm.Fail.FOUND_CHEAPER)) {
            sample(botId, c, selling, selling ? LO : HI);
        }
    }

    static void sample(int botId, BotOrders.Cat c, boolean ask, double target) {
        double a = rate(botId, level.applyAsInt(botId));
        rows(botId).merge(c.name(), new Row(ask ? clamp(1 + a * (target - 1)) : 1, ask ? 1 : clamp(1 + a * (target - 1))), (o, n) -> {
            double m = ask ? o.ask() : o.bid();
            m = clamp(m + a * (target - m));
            return ask ? new Row(m, o.bid()) : new Row(o.ask(), m);
        });
        DIRTY.add(botId);
        long now = BotUptime.now();
        if (savedAt == Long.MIN_VALUE) {
            savedAt = now;
        } else if (now - savedAt >= SAVE_MS) {
            flush();
        }
    }

    private static double clamp(double m) {
        return Math.max(LO, Math.min(HI, m));
    }

    /** Writes the changed bots, in order on the bot_data writer; a tick thread does not wait for it, any other thread (shutdown) does. */
    public static synchronized void flush() {
        savedAt = BotUptime.now();
        for (Integer id : new HashSet<>(DIRTY)) {
            DIRTY.remove(id);
            Map<String, Row> copy = new HashMap<>(rows(id));
            BotData.later(() -> {
                try {
                    store.save(id, copy);
                } catch (SQLException | RuntimeException ex) {
                    log.warn("learned prices of bot {} not saved: {}", id, ex.toString());
                }
            });
        }
        if (!Thread.currentThread().getName().startsWith("bot-tick")) {
            BotData.drain();
        }
    }

    static void reset() {
        ROWS.clear();
        DIRTY.clear();
        savedAt = Long.MIN_VALUE;
        store = REAL;
        level = REAL_LEVEL;
    }
}
