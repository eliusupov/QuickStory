package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotScrolledTest {
    private static final long CLEAN = 1_100;
    private static final long SCROLL = 500_000;

    @Test
    void perfectBeatsCleanPlusScrollsFailedIsAtOrBelowClean() {
        assertEquals(CLEAN, BotScrolled.value(CLEAN, 7, 7, 0, SCROLL, 100, 0), "untouched");
        long perfect = BotScrolled.value(CLEAN, 7, 0, 7, SCROLL, 100, 0);
        long average = BotScrolled.value(CLEAN, 7, 4, 3, SCROLL, 100, 0);
        assertTrue(perfect > 1.4 * (CLEAN + 7 * SCROLL), "perfect: well above parts");
        assertTrue(average > CLEAN + 3 * SCROLL && average < perfect / 2);
        assertTrue(BotScrolled.value(CLEAN, 7, 0, 0, SCROLL, 100, 0) <= CLEAN, "0/7 failed");
        assertTrue(BotScrolled.value(CLEAN, 7, 6, 0, SCROLL, 60, -1) <= CLEAN, "chaos made it worse");
    }

    @Test
    void luckAddsOverTheExpectedSuccesses() {
        long lucky = BotScrolled.value(CLEAN, 7, 0, 7, SCROLL, 60, 0);
        long average = BotScrolled.value(CLEAN, 7, 0, 4, SCROLL, 60, 0);
        assertTrue(lucky > 2 * average);
    }

    @Test
    void craftsOnlyWithPositiveProfitInBudget() {
        long finished = BotScrolled.value(CLEAN, 7, 0, 7, SCROLL, 100, 0);
        assertTrue(BotCraft.worth(CLEAN, 7, SCROLL, finished, 100_000_000));
        assertFalse(BotCraft.worth(CLEAN, 7, SCROLL, 2 * CLEAN + 7 * SCROLL - 1, 100_000_000), "sells under the cost");
        assertFalse(BotCraft.worth(CLEAN, 7, SCROLL, finished, 5_000_000), "over the budget cap");
    }
}
