package server.bot.shop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotLedgerTest {
    private static final int ID = 2040001;
    private static final long PRIOR = 10_000;
    private static final long HOUR = 3_600_000L;
    private static long clock;
    private static final List<BotLedger.Row> disk = new ArrayList<>();

    @BeforeEach
    void stub() {
        clock = 10 * 24 * HOUR;
        disk.clear();
        BotLedger.reset();
        BotLedger.src = new BotLedger.Source() {
            public long now() {
                return clock;
            }

            public long[] band(int itemId) {
                return new long[]{Math.round(PRIOR * 0.8), Math.round(PRIOR * 1.2)};
            }

            public List<BotLedger.Row> load() {
                return List.copyOf(disk);
            }

            public void save(List<BotLedger.Row> rows) {
                disk.removeIf(d -> rows.stream().anyMatch(r -> r.item() == d.item()));
                disk.addAll(rows);
            }
        };
    }

    @AfterEach
    void restore() {
        BotLedger.reset();
    }

    @Test
    void twentyClosesFromOnePairMoveItAsOne() {
        BotLedger.close(ID, 12_000, 1, 7, "trade");
        long one = BotLedger.price(ID);
        double conf = BotLedger.confidence(ID);
        for (int i = 0; i < 20; i++) {
            BotLedger.close(ID, 12_000, 1, 7, "trade");
        }
        assertEquals(one, BotLedger.price(ID));
        assertEquals(conf, BotLedger.confidence(ID), 1e-9);
        clock += 24 * HOUR;
        BotLedger.close(ID, 12_000, 1, 7, "trade");
        assertTrue(BotLedger.confidence(ID) > conf, "the next day counts again");
    }

    @Test
    void outlierIsIgnored() {
        BotLedger.close(ID, 100_000, 1, 1, "trade");
        BotLedger.close(ID, 1_000, 1, 2, "trade");
        assertEquals(-1, BotLedger.price(ID));
        assertEquals(0, BotLedger.confidence(ID));
    }

    @Test
    void eightIndependentClosesAboveThePriorGiveHalfConfidence() {
        for (int i = 0; i < 8; i++) {
            BotLedger.close(ID, 12_000, 1, 100 + i, "trade");
        }
        assertEquals(0.5, BotLedger.confidence(ID), 1e-9);
        assertEquals(12_000, BotLedger.price(ID));
    }

    @Test
    void oneCounterpartyIsAtMostAQuarterOfTheWeight() {
        for (int i = 0; i < 12; i++) {
            BotLedger.close(ID, 10_000, 1, 100 + i, "trade");
        }
        double before = BotLedger.confidence(ID);
        for (int d = 0; d < 30; d++) {
            clock += HOUR;
            BotLedger.close(ID, 11_900, 1, 7, "trade");
        }
        assertTrue(BotLedger.price(ID) < 10_500, "one account cannot pull the price: " + BotLedger.price(ID));
        assertTrue(BotLedger.confidence(ID) < before + 0.1);
    }

    @Test
    void weightHalvesEveryDayOfPlay() {
        for (int i = 0; i < 8; i++) {
            BotLedger.close(ID, 10_000, 1, 100 + i, "trade");
        }
        clock += 24 * HOUR;
        assertEquals(4.0 / 12, BotLedger.confidence(ID), 1e-9);
    }

    @Test
    void reloadGivesTheSamePriceAndConfidence() {
        for (int i = 0; i < 5; i++) {
            BotLedger.close(ID, 9_000 + 300 * i, 1, 100 + i, "trade");
        }
        BotLedger.seen(ID, 10_000);
        long price = BotLedger.price(ID);
        double conf = BotLedger.confidence(ID);
        BotLedger.flush();
        assertEquals(1, disk.size());
        var store = BotLedger.src;
        BotLedger.reset();
        BotLedger.src = store;
        assertEquals(-1, BotLedger.price(ID));
        BotLedger.load();
        assertEquals(price, BotLedger.price(ID));
        assertEquals(conf, BotLedger.confidence(ID), 1e-9);
    }

    @Test
    void seenIsWeakAndTowardMovesThePrior() {
        BotLedger.seen(ID, 10_000);
        assertTrue(BotLedger.confidence(ID) < 0.02);
        assertTrue(BotLedger.traded().isEmpty(), "a listing is not a close");
        BotLedger.toward(ID, 8_000);
        assertTrue(BotLedger.price(ID) < 9_000, "an unsold ask pulls the price down");
        long p = BotLedger.price(ID);
        BotLedger.toward(ID, 50_000);
        BotLedger.seen(ID, 50_000);
        assertEquals(p, BotLedger.price(ID), "owner: an ask nobody paid never raises it (a white scroll learned at 444k with no sale)");
    }

    @Test
    void clearingPriceIsTheSthHighestLimit() {
        List<Long> twelve = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            twelve.add(1_000L * i);
        }
        assertEquals(500, BotLedger.clearing(twelve, 50, 500, 100_000), "flooded sinks to low");
        assertEquals(12_000, BotLedger.clearing(twelve, 0, 500, 100_000), "none listed: the keenest limit");
        assertEquals(9_000, BotLedger.clearing(twelve, 4, 500, 100_000));
        assertEquals(8_000, BotLedger.clearing(twelve, 0, 500, 8_000), "capped by the ceiling");
        assertEquals(500, BotLedger.clearing(List.of(), 0, 500, 8_000));
    }
}
