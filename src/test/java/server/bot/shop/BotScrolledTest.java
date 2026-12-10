package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotScrolledTest {
    private static final long CLEAN = 1_100;
    private static final long SURE = 500_000;
    private static final int TUC = 7;

    private static long value(int open, int done, int gamble, double statQ) {
        return BotScrolled.value(CLEAN, TUC, open, done, SURE, 100, gamble, statQ);
    }

    @Test
    void sureScrollsAreWorthWhatTheyCostFailedAndWorseAreAtOrBelowClean() {
        assertEquals(CLEAN, value(7, 0, 60, 0), "untouched");
        assertEquals(CLEAN + 7 * SURE, value(0, 7, 60, 0), "7/7 of sure scrolls: clean + 7 scrolls");
        assertEquals(CLEAN + 3 * SURE, value(4, 3, 60, 0));
        assertTrue(value(0, 0, 60, 0) <= CLEAN, "0/7 failed");
        assertTrue(BotScrolled.value(CLEAN, TUC, 6, 0, SURE, 60, 60, -1) <= CLEAN, "chaos made it worse");
    }

    @Test
    void onlyLuckAddsAPremium() {
        long unlucky = value(0, 4, 60, 0);
        long lucky = value(0, 6, 60, 0);
        long statLuck = value(4, 3, 60, 2);
        assertEquals(CLEAN * (1 - BotScrolled.DEAD_SLOT * 3 / TUC) + 4 * SURE, unlucky, 1, "4 of 7 at 60% is the expected outcome");
        assertTrue(lucky > CLEAN + 6 * SURE, "6 of 7 at 60%: premium over its parts");
        assertTrue(statLuck > value(4, 3, 60, 0), "stats above the sure scrolls' count");
    }

    @Test
    void chancesSumToOne() {
        double sum = 0;
        for (int k = 0; k <= TUC; k++) {
            sum += BotCraft.chance(TUC, k, 60);
        }
        assertEquals(1, sum, 1e-9);
    }

    @Test
    void aSureScrollCraftIsNeverProfitable() {
        long[] values = new long[TUC + 1];
        values[TUC] = value(0, TUC, 60, 0);
        assertTrue(BotCraft.profit(CLEAN, TUC, SURE, 100, values) < 0, "no free money: the item is worth what it cost, minus the fee and the haircut");
        assertFalse(BotCraft.worth(CLEAN, TUC, SURE, 100, values, Long.MAX_VALUE / 2));
    }

    @Test
    void aGambleCraftNeedsPositiveExpectedProfitAndTheBudget() {
        long[] values = new long[TUC + 1];
        for (int k = 0; k <= TUC; k++) {
            values[k] = BotScrolled.value(CLEAN, TUC, 0, k, SURE, 100, 60, 0);
        }
        long dear = 2 * SURE; // a gamble scroll that costs more than it is worth
        assertFalse(BotCraft.worth(CLEAN, TUC, dear, 60, values, Long.MAX_VALUE / 2));
        long cheap = 50_000;
        assertTrue(BotCraft.profit(CLEAN, TUC, cheap, 60, values) > 0);
        assertTrue(BotCraft.worth(CLEAN, TUC, cheap, 60, values, 100_000_000));
        assertFalse(BotCraft.worth(CLEAN, TUC, cheap, 60, values, 1_000_000), "over the budget cap");
    }
}
