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
    private static final long PRIOR = 10_000, FLOOR = 2_000, CEIL = 15_000;
    private static final long HOUR = 3_600_000L;
    private static long clock;
    private static final int ILBI = 2070006, TOP = 2070009;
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

            public long[] limits(int itemId) {
                return new long[]{FLOOR, CEIL, PRIOR};
            }

            public List<BotLedger.Row> load() {
                return List.copyOf(disk);
            }

            public void save(List<BotLedger.Row> rows) {
                disk.removeIf(d -> rows.stream().anyMatch(r -> r.item() == d.item()));
                disk.addAll(rows);
            }

            public boolean better(int a, int b) {
                return a == ILBI && b == TOP;
            }
        };
    }

    @AfterEach
    void restore() {
        BotPrices.reset(); // the ledger too
    }

    /** The Old Raggedy Cape bug: wanted, nobody listing, no store ceiling. A day of ticks stops at twice the last sold price; a saved runaway equip restarts at its estimate, once. */
    @Test
    void aPriceWithNoStoreCeilingNeverRunsAway() {
        int cape = 1102053, cape2 = 1102054, star = 2070006;
        BotLedger.Source capped = BotLedger.src;
        BotLedger.src = new BotLedger.Source() {
            public long now() {
                return clock;
            }

            public long[] limits(int itemId) {
                return new long[]{FLOOR, -1, PRIOR};
            }

            public List<BotLedger.Row> load() {
                return List.of(new BotLedger.Row(cape, 3_000_000_000L, 1, 5, 0), new BotLedger.Row(cape2, 50_000, 50_000, 5, 0), new BotLedger.Row(star, 3_000_000, 1, 5, 0));
            }

            public void save(List<BotLedger.Row> rows) {
                disk.addAll(rows);
            }
        };
        BotLedger.load();
        BotLedger.restart();
        assertEquals(PRIOR, BotLedger.price(cape), "the saved runaway restarted at its estimate");
        assertEquals(50_000, BotLedger.price(cape2), "a price with a saved anchor is the market's own");
        assertEquals(3_000_000, BotLedger.price(star), "only equips");
        BotLedger.flush();
        assertTrue(disk.stream().anyMatch(r -> r.item() == cape && r.weight() == PRIOR), "the anchor is saved: " + disk);
        BotPrices.want(77, java.util.Set.of(ID, cape));
        try {
            BotLedger.wanted(ID, 0);
            for (int i = 0; i < 144; i++) {
                BotLedger.tick();
            }
            assertTrue(BotLedger.price(ID) >= 2 * PRIOR && BotLedger.price(ID) <= 2.2 * PRIOR, "scarcity alone: " + BotLedger.price(ID));
            assertTrue(BotLedger.price(cape) <= 2.2 * PRIOR, "the cape too: " + BotLedger.price(cape));
            long before = BotLedger.price(ID);
            BotLedger.close(ID, before, 1, 1_000, "stall");
            for (int i = 0; i < 144; i++) {
                BotLedger.tick();
            }
            assertTrue(BotLedger.price(ID) > before && BotLedger.price(ID) <= 2.2 * 1.1 * before, "a real sale moves the anchor, once: " + BotLedger.price(ID));
        } finally {
            BotPrices.want(77, java.util.Set.of());
            BotLedger.src = capped;
        }
    }

    @Test
    void theMarketMeetsAnItemAtItsEstimate() {
        assertEquals(-1, BotLedger.price(ID));
        BotLedger.wanted(ID, 9_000);
        assertEquals(PRIOR, BotLedger.price(ID));
        assertEquals(1, BotLedger.confidence(ID));
    }

    @Test
    void aSaleRaisesItTenPercentOncePerTenMinutesHoweverManySell() {
        for (int i = 0; i < 20; i++) {
            BotLedger.close(ID, PRIOR, 1, 100 + i, "stall");
        }
        BotLedger.tick();
        assertEquals(11_000, BotLedger.price(ID));
        BotLedger.tick();
        assertEquals(11_000, BotLedger.price(ID), "nobody looked: no change");
        assertEquals(20, BotLedger.closes(ID));
    }

    /** One outcome alone is a third of a step (BotLedger.FULL). */
    @Test
    void aBuyerWhoCouldNotPayLowersItButNotUnderWhatHeHad() {
        BotLedger.wanted(ID, 1_000);
        BotLedger.tick();
        assertEquals(9_667, BotLedger.price(ID));
        BotLedger.wanted(ID, 9_500);
        BotLedger.wanted(ID, 500);
        BotLedger.tick();
        assertEquals(9_500, BotLedger.price(ID), "the richest buyer who could not pay");
    }

    @Test
    void aSaleOutweighsABuyerWhoCouldNotPay() {
        BotLedger.wanted(ID, 1_000);
        BotLedger.close(ID, PRIOR, 1, 7, "stall");
        BotLedger.tick();
        assertEquals(10_334, BotLedger.price(ID));
    }

    /** owner (2027-01-01): the price moves by the balance of what happened to the copies on sale, not by how long one waited for a buyer to walk past. */
    @Test
    void listingsLeftForTheirPriceLowerItAndAsManySoldAtThePriceHoldIt() {
        BotLedger.dear(ID);
        BotLedger.tick();
        assertEquals(9_667, BotLedger.price(ID), "one buyer turning one listing down is a third of a step");
        for (int i = 0; i < 5; i++) {
            BotLedger.dear(ID);
        }
        BotLedger.tick();
        assertEquals(8_700, BotLedger.price(ID), "never more than 10% in 10 minutes");
        BotLedger.dear(ID);
        BotLedger.close(ID, 8_700, 1, 7, "stall");
        BotLedger.tick();
        assertEquals(8_700, BotLedger.price(ID), "one sold at the price, one left for it: supply meets demand");
        BotLedger.dear(ID);
        for (int i = 0; i < 3; i++) {
            BotLedger.close(ID, 8_700, 1, 20 + i, "stall");
        }
        BotLedger.tick();
        assertTrue(BotLedger.price(ID) >= 9_135 && BotLedger.price(ID) <= 9_136, "three sold, one left: half a step up: " + BotLedger.price(ID));
    }

    @Test
    void aCopyGivenUpOnCountsAQuarterOfASale() {
        for (int i = 0; i < 4; i++) {
            BotLedger.gaveUp(ID);
        }
        BotLedger.tick();
        assertEquals(9_667, BotLedger.price(ID), "four copies nobody bought weigh what one sale does");
        BotLedger.gaveUp(ID);
        BotLedger.close(ID, 9_667, 1, 7, "stall");
        BotLedger.tick();
        assertTrue(BotLedger.price(ID) > 9_667, "one sold at the price outweighs one given up on: " + BotLedger.price(ID));
        for (int i = 0; i < 80; i++) {
            for (int j = 0; j < 12; j++) {
                BotLedger.gaveUp(ID);
            }
            BotLedger.tick();
        }
        assertEquals(FLOOR, BotLedger.price(ID), "what nobody buys ends at the NPC floor");
    }

    @Test
    void itNeverLeavesTheNpcFloorOrTheStoreCeiling() {
        for (int i = 0; i < 40; i++) {
            for (int j = 0; j < 3; j++) {
                BotLedger.dear(ID);
            }
            BotLedger.tick();
        }
        assertEquals(FLOOR, BotLedger.price(ID));
        for (int i = 0; i < 40; i++) {
            for (int j = 0; j < 3; j++) {
                BotLedger.close(ID, BotLedger.price(ID), 1, 100 + 3 * i + j, "stall");
            }
            BotLedger.tick();
        }
        assertEquals(CEIL, BotLedger.price(ID));
    }

    /** Sellers ask under the price and cut until it sells: if such a sale lowered the price, the next asks would sit lower still and it would spiral to the floor. */
    @Test
    void salesUnderThePriceNeverLowerIt() {
        for (int i = 0; i < 50; i++) {
            BotLedger.close(ID, BotLedger.price(ID) < 0 ? PRIOR * 6 / 10 : BotLedger.price(ID) * 6 / 10, 3, 100 + i, "stall");
            BotLedger.tick();
        }
        assertEquals(PRIOR, BotLedger.price(ID));
    }

    @Test
    void aBargainOrTheSameBuyerAgainIsNoDemand() {
        BotLedger.close(ID, PRIOR / 4, 1, 7, "stall");
        BotLedger.tick();
        assertEquals(PRIOR, BotLedger.price(ID), "a mistake sold at a quarter");
        BotLedger.close(ID, PRIOR, 1, 7, "stall");
        BotLedger.tick();
        assertEquals(PRIOR, BotLedger.price(ID), "owner: one buyer raises an item once a day");
        clock += 24 * HOUR;
        BotLedger.close(ID, PRIOR, 1, 7, "stall");
        BotLedger.tick();
        assertEquals(10_334, BotLedger.price(ID));
    }

    @Test
    void theMedianNeedsTenBots() {
        assertEquals(0, BotLedger.median(List.of(1L, 2L, 3L)));
        assertEquals(60L, BotLedger.median(List.of(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L)));
    }

    @Test
    void reloadGivesTheSamePrice() {
        BotLedger.close(ID, PRIOR, 1, 7, "stall");
        BotLedger.tick();
        long price = BotLedger.price(ID);
        BotLedger.flush();
        assertEquals(1, disk.size());
        var store = BotLedger.src;
        BotLedger.reset();
        BotLedger.src = store;
        assertEquals(-1, BotLedger.price(ID));
        BotLedger.load();
        assertEquals(price, BotLedger.price(ID));
        assertEquals(1, BotLedger.closes(ID));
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

    @Test
    void aBetterItemNeverCostsLessTheyMeetBySales() {
        disk.add(new BotLedger.Row(ILBI, 3_000, 1, 1, 0));
        disk.add(new BotLedger.Row(TOP, 9_000, 1, 3, 0));
        BotLedger.load();
        BotPrices.seen(1, ILBI);
        BotLedger.ladder();
        assertEquals(7_500, BotLedger.price(ILBI));
        assertEquals(7_500, BotLedger.price(TOP));
        BotLedger.ladder();
        assertEquals(7_500, BotLedger.price(TOP));
    }

    /** Owner: it is all about what the market has: no Ilbi on sale, so its old price does not pull the lesser star down. */
    @Test
    void aBetterStarNobodySellsDoesNotHoldALesserOneDown() {
        disk.add(new BotLedger.Row(ILBI, 3_000, 1, 900, 0));
        disk.add(new BotLedger.Row(TOP, 9_000, 1, 3, 0));
        BotLedger.load();
        BotLedger.ladder();
        assertEquals(9_000, BotLedger.price(TOP));
        assertEquals(9_000, BotLedger.price(ILBI));
    }
}
