package server.bot.shop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotUptime;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The up-time clock: a week with the server off costs nothing; ledger prices age by up-hours. */
class BotUptimeTest {
    private static final int ID = 2040001;
    private static final long HOUR = 3_600_000L;
    private long saved;
    private BotLedger.Source mem;
    private final List<BotLedger.Row> disk = new ArrayList<>();

    @BeforeEach
    void setUp() {
        BotClock.useManual(2_000_000_000_000L);
        saved = 5 * HOUR;
        BotUptime.store = new BotUptime.Store() {
            public long load() {
                return saved;
            }

            public void save(long total) {
                saved = total;
            }
        };
        BotLedger.reset();
        mem = new BotLedger.Source() {
            public long now() {
                return BotUptime.now();
            }

            public long[] limits(int itemId) {
                return new long[]{8_000, 12_000, 10_000};
            }

            public List<BotLedger.Row> load() {
                return List.copyOf(disk);
            }

            public void save(List<BotLedger.Row> rows) {
                disk.removeIf(d -> rows.stream().anyMatch(r -> r.item() == d.item()));
                disk.addAll(rows);
            }
        };
        BotLedger.src = mem;
    }

    @AfterEach
    void tearDown() {
        BotUptime.reset();
        BotLedger.reset();
        BotClock.useSystem();
    }

    @Test
    void theCounterRoundTripsAndSkipsTheOfflineWeek() {
        BotUptime.boot();
        assertEquals(5 * HOUR, BotUptime.now());
        BotClock.advance(2 * HOUR);
        BotUptime.save();
        assertEquals(7 * HOUR, saved);
        BotClock.advance(7 * 24 * HOUR);
        BotUptime.boot();
        assertEquals(7 * HOUR, BotUptime.now());
        BotClock.advance(HOUR);
        assertEquals(8 * HOUR, BotUptime.now());
    }

    @Test
    void aMarketPriceLosesNothingOverAWeekOffline() {
        BotUptime.boot();
        BotLedger.close(ID, 10_000, 1, 100, "trade");
        BotLedger.tick();
        long price = BotLedger.price(ID);
        BotLedger.flush();
        BotUptime.save();
        BotClock.advance(7 * 24 * HOUR);
        BotUptime.boot();
        BotLedger.reset();
        BotLedger.src = mem;
        BotLedger.load();
        assertEquals(10_334, price); // one sale alone: a third of a step (BotLedger.FULL)
        assertEquals(price, BotLedger.price(ID));
    }

    @Test
    void theEconLineGivesTheMedianOfLiquidItemsOnly() {
        BotUptime.boot();
        long now = BotUptime.now();
        disk.add(new BotLedger.Row(1, 100, 1, 7, now)); // thin: left out
        disk.add(new BotLedger.Row(2, 300, 1, 8, now));
        disk.add(new BotLedger.Row(3, 900, 1, 9, now));
        disk.add(new BotLedger.Row(4, 999_999, 1, 1, now));
        BotLedger.load();
        assertEquals(2, BotLedger.index()[1]);
        assertEquals("[econ] last hour: bots=3 mesos=1234567 price index=600 over 2 liquid items", BotLedger.econLine(1_234_567, 3));
        assertTrue(BotLedger.econLine(0, 0).contains("price index=600"));
    }
}
