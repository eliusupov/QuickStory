package server.bot.move;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.bot.BotUptime;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What every bot's hops on a map really did: per nav edge the success rate and the hop time as an EWMA shared by all bots on the map, kept in `bot_route_edge`
 * (times in BotUptime). A failing edge costs more in the route search (1 / success rate), a measured hop time replaces the modelled one as samples grow.
 */
public final class BotRouteLearn {
    private static final Logger log = LoggerFactory.getLogger(BotRouteLearn.class);
    // Behaviour constants, not game formulas (spec PATHING.md):
    static final int PRIOR = 3; // samples at which what was measured counts as much as the model (BotMapLearn.TRUST)
    static final double ALPHA_MIN = 0.2; // an old sample fades by this much per new one at the least
    static final long SAVE_MS = 5L * 60_000;

    /** `n` hops tried, `ok` their success rate, `ms` the time of the successful ones. */
    record Row(int n, double ok, double ms) {
    }

    interface Store {
        Map<String, Row> load(int mapId) throws SQLException;

        void save(int mapId, Map<String, Row> rows) throws SQLException;

        /** All dirty maps of one flush; a store may write them in one transaction. */
        default void saveAll(Map<Integer, Map<String, Row>> byMap) throws SQLException {
            for (Map.Entry<Integer, Map<String, Row>> e : byMap.entrySet()) {
                save(e.getKey(), e.getValue());
            }
        }
    }

    static final Store REAL = new Store() {
        public Map<String, Row> load(int mapId) throws SQLException {
            Map<String, Row> out = new HashMap<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT edge, n, ok, ms FROM bot_route_edge WHERE map_id = ?")) {
                ps.setInt(1, mapId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.put(rs.getString(1), new Row(rs.getInt(2), rs.getDouble(3), rs.getDouble(4)));
                    }
                }
            }
            return out;
        }

        public void save(int mapId, Map<String, Row> rows) throws SQLException {
            saveAll(Map.of(mapId, rows));
        }

        @Override
        public void saveAll(Map<Integer, Map<String, Row>> byMap) throws SQLException {
            try (Connection con = DatabaseConnection.getConnection()) {
                con.setAutoCommit(false);
                try (PreparedStatement ps = con.prepareStatement("INSERT INTO bot_route_edge (map_id, edge, n, ok, ms) VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE n = VALUES(n), ok = VALUES(ok), ms = VALUES(ms)")) {
                    for (Map.Entry<Integer, Map<String, Row>> m : byMap.entrySet()) {
                        for (Map.Entry<String, Row> e : m.getValue().entrySet()) {
                            ps.setInt(1, m.getKey());
                            ps.setString(2, e.getKey());
                            ps.setInt(3, e.getValue().n());
                            ps.setDouble(4, e.getValue().ok());
                            ps.setDouble(5, e.getValue().ms());
                            ps.addBatch();
                        }
                    }
                    ps.executeBatch();
                    con.commit();
                } catch (SQLException | RuntimeException ex) {
                    con.rollback();
                    throw ex;
                } finally {
                    con.setAutoCommit(true);
                }
            }
        }
    };

    /** What tests reset to: no rows, nothing saved, inline, so a bot's hops never wait on a thread or the real database. */
    private static final Store NONE = new Store() {
        public Map<String, Row> load(int mapId) {
            return Map.of();
        }

        public void save(int mapId, Map<String, Row> rows) {
        }
    };

    static volatile Store store = REAL;
    private static final Map<Integer, Map<String, Row>> ROWS = new ConcurrentHashMap<>();
    private static final Map<Integer, Map<String, Row>> DIRTY = new ConcurrentHashMap<>();
    private static volatile long savedAt = Long.MIN_VALUE;
    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-route-io");
        t.setDaemon(true);
        return t;
    });

    /** DB work never runs on a bot tick: a slow disk once held a map's tick for 154 s. A test store runs inline. */
    private static void io(Runnable job) {
        if (store == REAL) {
            IO.execute(job);
        } else {
            job.run();
        }
    }

    private BotRouteLearn() {
    }

    static String key(BotNav.Edge e) {
        return e.from() + ":" + e.to() + ":" + e.kind() + ":" + e.x() + ":" + e.landX();
    }

    static Map<String, Row> rows(int mapId) {
        Map<String, Row> rows = ROWS.get(mapId);
        if (rows != null) {
            return rows;
        }
        Map<String, Row> fresh = new ConcurrentHashMap<>();
        rows = ROWS.putIfAbsent(mapId, fresh);
        if (rows != null) {
            return rows;
        }
        io(() -> {
            try {
                store.load(mapId).forEach(fresh::putIfAbsent); // hops learned while it loaded stay
            } catch (SQLException | RuntimeException ex) {
                log.warn("route rows of map {} not read: {}", mapId, ex.toString());
            }
        });
        return fresh;
    }

    /** One hop of edge `e` ended: it landed (`ms` its time) or it did not. */
    static void record(int mapId, BotNav.Edge e, boolean ok, long ms) {
        Map<String, Row> rows = rows(mapId);
        String k = key(e);
        Row r = rows.get(k);
        double a = r == null ? 1 : Math.max(ALPHA_MIN, 1.0 / (r.n() + 1));
        double rate = r == null ? (ok ? 1 : 0) : r.ok() + a * ((ok ? 1 : 0) - r.ok());
        double time = !ok ? (r == null ? 0 : r.ms()) : r == null || r.ms() <= 0 ? ms : r.ms() + a * (ms - r.ms());
        Row next = new Row(r == null ? 1 : r.n() + 1, rate, time);
        rows.put(k, next);
        DIRTY.computeIfAbsent(mapId, id -> new ConcurrentHashMap<>()).put(k, next);
        long now = BotUptime.now();
        if (savedAt == Long.MIN_VALUE) {
            savedAt = now;
        } else if (now - savedAt >= SAVE_MS) {
            savedAt = now;
            io(BotRouteLearn::flush);
        }
    }

    /** The hop's cost scale: 1 / success rate (a hop that lands one time in two takes twice as long on average), pulled toward 1 while few were tried. */
    static double penalty(int mapId, BotNav.Edge e) {
        return penalty(row(mapId, e));
    }

    /** The learned row of the edge, or null; no key is built for a map with nothing learned. */
    static Row row(int mapId, BotNav.Edge e) {
        return row(rows(mapId), e);
    }

    static Row row(Map<String, Row> rows, BotNav.Edge e) {
        return rows.isEmpty() ? null : rows.get(key(e));
    }

    static double penalty(Row r) {
        return r == null ? 1 : 1 / Math.max(0.05, (r.ok() * r.n() + PRIOR) / (r.n() + PRIOR));
    }

    /** The hop time in ms: the measured one once enough hops landed, the model's before. */
    static double hopMs(int mapId, BotNav.Edge e, double model) {
        return hopMs(row(mapId, e), model);
    }

    static double hopMs(Row r, double model) {
        if (r == null || r.ms() <= 0) {
            return model;
        }
        double wins = r.ok() * r.n();
        return (wins * r.ms() + PRIOR * model) / (wins + PRIOR);
    }

    /** Writes the changed rows; also on shutdown. */
    public static synchronized void flush() {
        savedAt = BotUptime.now();
        Map<Integer, Map<String, Row>> byMap = new HashMap<>();
        for (Integer id : DIRTY.keySet().toArray(new Integer[0])) {
            byMap.put(id, DIRTY.remove(id));
        }
        if (byMap.isEmpty()) {
            return;
        }
        try {
            store.saveAll(byMap);
        } catch (SQLException | RuntimeException ex) {
            log.warn("route rows of {} maps not saved: {}", byMap.size(), ex.toString());
        }
    }

    public static void reset() {
        ROWS.clear();
        DIRTY.clear();
        savedAt = Long.MIN_VALUE;
        store = NONE;
    }
}
