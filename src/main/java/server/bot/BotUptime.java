package server.bot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.TimerManager;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Milliseconds the server has been up in total, kept in `bot_clock`: the world is frozen while it is off, so decay and ages of stored bot data count this, not the wall clock. Follows BotClock (manual in tests). */
public final class BotUptime {
    private static final Logger log = LoggerFactory.getLogger(BotUptime.class);
    private static final long SAVE_MS = 5L * 60_000;

    public interface Store {
        long load();

        void save(long total);
    }

    static final Store REAL = new Store() {
        public long load() {
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT uptime FROM bot_clock WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            } catch (SQLException | RuntimeException e) {
                log.warn("bot_clock not read: {}", e.toString());
                return 0;
            }
        }

        public void save(long total) {
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("INSERT INTO bot_clock (id, uptime) VALUES (1, ?) ON DUPLICATE KEY UPDATE uptime = VALUES(uptime)")) {
                ps.setLong(1, total);
                ps.executeUpdate();
            } catch (SQLException | RuntimeException e) {
                log.warn("bot_clock not saved: {}", e.toString());
            }
        }
    };

    public static volatile Store store = REAL;
    private static volatile long base;
    private static volatile long boot = -1;

    private BotUptime() {
    }

    /** Up-time so far; before start() (tests, sims) it is the BotClock itself. */
    public static long now() {
        long b = boot;
        return b < 0 ? BotClock.now() : base + BotClock.now() - b;
    }

    /** Loads the stored total and saves it every 5 minutes; call before anything reads stored stamps. */
    public static void start() {
        boot();
        TimerManager.getInstance().register(BotUptime::save, SAVE_MS, SAVE_MS);
    }

    public static void boot() {
        base = store.load();
        boot = BotClock.now();
    }

    /** Also on shutdown. */
    public static void save() {
        if (boot >= 0) {
            store.save(now());
        }
    }

    public static void reset() {
        boot = -1;
        base = 0;
        store = REAL;
    }
}
