package server.bot.life;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotLifeTest {
    @Test
    void typeSplitIsRoughlyThirtyFortyFiveTwentyFive() {
        int[] n = new int[3];
        for (int id = 1; id <= 1000; id++) {
            n[BotLife.type(id).ordinal()]++;
        }
        assertEquals(300, n[0], 60);
        assertEquals(450, n[1], 60);
        assertEquals(250, n[2], 60);
        assertEquals(BotLife.type(77), BotLife.type(77));
    }

    @Test
    void nextFollowsPriorityOrder() {
        Random r = new Random(1);
        BotLife.Type t = BotLife.Type.CAREFUL;
        assertEquals(BotLife.Activity.SHOP, BotLife.next(t, new BotLife.State(true, true, true), r));
        assertEquals(BotLife.Activity.SELL, BotLife.next(t, new BotLife.State(false, true, true), r));
        for (int i = 0; i < 500; i++) {
            BotLife.Activity a = BotLife.next(t, new BotLife.State(false, false, false), r);
            assertNotEquals(BotLife.Activity.FMSHOP, a);
            assertNotEquals(BotLife.Activity.OFFLINE, a);
        }
    }

    @Test
    void aResidentWithNoNeedTrainsUnlessHeWantsTownLifeAndNeverWhenFull() {
        Random r = new Random(2);
        double[] want = {0.60, 0.70, 0.85};
        for (BotLife.Type t : BotLife.Type.values()) {
            int train = 0, full = 0;
            for (int i = 0; i < 10000; i++) {
                train += BotLife.next(t, new BotLife.State(false, false, true), r) == BotLife.Activity.TRAIN ? 1 : 0;
                full += BotLife.next(t, new BotLife.State(false, false, true, false, true), r) == BotLife.Activity.TRAIN ? 1 : 0;
            }
            assertEquals(want[t.ordinal()] * 10000, train, 300, t.toString());
            assertEquals(0, full);
        }
    }

    @Test
    void aMerchantTrainsLessAndSpendsMoreTimeInTheFreeMarket() {
        Random r = new Random(3);
        BotLife.Type t = BotLife.Type.AGGRESSIVE;
        int[] train = new int[2], fm = new int[2];
        for (int i = 0; i < 10000; i++) {
            for (int m = 0; m < 2; m++) {
                BotLife.Activity a = BotLife.next(t, new BotLife.State(false, false, true, m == 1), r);
                train[m] += a == BotLife.Activity.TRAIN ? 1 : 0;
                fm[m] += a == BotLife.Activity.FMSHOP ? 1 : 0;
                assertNotEquals(BotLife.Activity.FMSHOP, BotLife.next(t, new BotLife.State(false, false, false, m == 1), r), "no stall without goods and a permit");
            }
        }
        assertTrue(train[1] < 0.5 * train[0], "train " + train[0] + " vs " + train[1]);
        assertTrue(fm[0] < fm[1] / 2, "fm " + fm[0] + " vs " + fm[1]);
        assertTrue(fm[1] > 0.2 * 10000, "fm " + fm[1]);
    }

    @Test
    void paceLifeTextRoundTrips() {
        BotLife.Pace p = new BotLife.Pace();
        p.online(1.5, LocalDate.of(2026, 12, 8));
        p.ownerH = 0.3;
        p.parties.put(59, 3);
        p.parties.put(53, 1);
        BotLife.Pace q = BotLife.Pace.load(p.text());
        assertEquals(1.5, q.onlineH);
        assertEquals(0.3, q.ownerH);
        assertEquals(LocalDate.of(2026, 12, 8), q.day);
        assertEquals(1.5, q.todayH);
        assertEquals(Map.of(59, 3, 53, 1), q.parties);
        assertEquals(0, BotLife.Pace.load(null).ratio());
        q.online(0.5, LocalDate.of(2026, 12, 9));
        assertEquals(0.5, q.todayH);
        assertEquals(2.0, q.onlineH);
        assertEquals(30, q.playedToday);
        q.offAt = 123456789L;
        q.trades = 2;
        BotLife.Pace w = BotLife.Pace.load(q.text());
        assertEquals(123456789L, w.offAt);
        assertEquals(2, w.trades);
        assertEquals(30, w.playedToday);
        assertEquals(q.day, w.day);
    }

    @Test
    void habitBudgetWeightAndOverdue() {
        int[] n = new int[3];
        for (int id = 1; id <= 10000; id++) {
            n[BotLife.habit(id).ordinal()]++;
        }
        assertEquals(5000, n[0], 200);
        assertEquals(3500, n[1], 200);
        assertEquals(1500, n[2], 200);
        long h = 3600_000L;
        assertTrue(BotLife.overdue(36 * h) && !BotLife.overdue(36 * h - 1));
        int acc = 5;
        assertEquals(0, BotLife.weight(acc, 44 * 60_000L, 0, true, 10));
        assertTrue(BotLife.weight(acc, 10 * h, 0, false, 50) > 0);
        assertEquals(0, BotLife.weight(acc, 10 * h, BotLife.budgetMin(acc, LocalDate.now()), false, 50));
        assertEquals(3 * BotLife.weight(acc, 10 * h, 0, false, 50), BotLife.weight(acc, 10 * h, 0, true, 50));
        assertTrue(BotLife.favourite(false, 0, 2) && !BotLife.favourite(false, 0, 1));
    }

    @Test
    void favouriteOnlineIsAboutEightyPercent() {
        Random r = new Random(5);
        int yes = 0;
        for (int i = 0; i < 1000; i++) {
            if (BotLife.favouriteOnline(r)) {
                yes++;
            }
        }
        assertEquals(800, yes, 50);
        assertTrue(BotLife.favourite(false, 3, 0) && BotLife.favourite(true, 0, 0) && !BotLife.favourite(false, 2, 0));
    }

    @Test
    void theTopOnePercentOfEachClassAreNoLifersOnTheirBestCharacter() {
        List<int[]> rows = new java.util.ArrayList<>();
        for (int acc = 1; acc <= 200; acc++) {
            rows.add(new int[]{acc, acc * 10, 30, 200}); // 200 mage accounts
        }
        rows.add(new int[]{7, 71, 44, 210}); // account 7's alt outlevels its main
        rows.add(new int[]{9, 91, 43, 220});
        rows.add(new int[]{500, 5000, 25, 300}); // the only archer: still one
        rows.add(new int[]{600, 6000, 50, 0}); // a Beginner is never one
        try {
            BotLife.pickNolifers(rows);
            assertEquals(Set.of(7, 9, 1, 2, 500), BotLife.nolifeAccs, "2% of 200 mages: 4");
            assertEquals(Set.of(71, 91, 10, 20, 5000), BotLife.nolifeChars);
            assertEquals(BotLife.Habit.NOLIFE, BotLife.habit(7));
            assertTrue(BotLife.benched(7, 70), "his other character sits out");
            assertTrue(!BotLife.benched(7, 71) && !BotLife.benched(8, 80));
            assertTrue(BotLife.budgetMin(7, LocalDate.of(2026, 12, 14)) >= 600);
        } finally {
            BotLife.pickNolifers(List.of());
        }
    }

    @Test
    void everyClassLineGetsItsOwnNoLifer() {
        List<int[]> rows = new java.util.ArrayList<>();
        int[] jobs = {110, 1110, 1210, 1310, 1410, 1510, 2110, 2210};
        for (int i = 0; i < jobs.length; i++) {
            rows.add(new int[]{i + 1, i + 101, 50, jobs[i]});
        }
        rows.add(new int[]{50, 150, 99, 1000}); // Noblesse, Legend and Evan's first stage are beginners
        rows.add(new int[]{51, 151, 99, 2000});
        rows.add(new int[]{52, 152, 99, 2001});
        try {
            BotLife.pickNolifers(rows);
            assertEquals(Set.of(1, 2, 3, 4, 5, 6, 7, 8), BotLife.nolifeAccs, "one per line, no beginner stage");
        } finally {
            BotLife.pickNolifers(List.of());
        }
    }

    @Test
    void accountsQuitGraduallyAndSometimesTakeDaysOff() {
        LocalDate born = LocalDate.of(2026, 12, 12);
        int n = 4000, gone10 = 0, gone60 = 0, away = 0, back = 0;
        for (int acc = 1; acc <= n; acc++) {
            gone10 += BotLife.gone(acc, born, born.plusDays(10)) ? 1 : 0;
            gone60 += BotLife.gone(acc, born, born.plusDays(60)) ? 1 : 0;
            assertTrue(!BotLife.gone(acc, born, born.plusDays(10)) || BotLife.gone(acc, born, born.plusDays(11)), "quitting is for good");
            boolean a = BotLife.away(acc, born.plusDays(30));
            away += a ? 1 : 0;
            back += a && !BotLife.away(acc, born.plusDays(36)) ? 1 : 0;
        }
        assertEquals(1 - Math.exp(-10 / BotLife.LIFE_DAYS), gone10 / (double) n, 0.03, "no wave: ~22% after 10 days");
        assertEquals(1 - Math.exp(-60 / BotLife.LIFE_DAYS), gone60 / (double) n, 0.03);
        assertTrue(away > n * 0.05 && away < n * 0.13, "away " + away);
        assertTrue(back > away * 0.8, "a spell ends within 5 days");
    }
}
