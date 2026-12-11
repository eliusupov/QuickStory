package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotScrolledTest {
    private static final long CLEAN = 570_000;
    private static final long SURE = 500_000;
    private static final int TUC = 7;

    @Test
    void luckPremiumIsOneMarkdownStepOverTheOddsOfLanding() {
        assertEquals(1.18, BotScrolled.rarity(2, 2, 0.6), 0.01);
        assertEquals(1.14, BotScrolled.rarity(5, 7, 0.6), 0.01);
        assertEquals(1.53, BotScrolled.rarity(6, 7, 0.6), 0.01);
        assertEquals(4.47, BotScrolled.rarity(7, 7, 0.6), 0.01);
        assertEquals(1, BotScrolled.rarity(7, 7, 1), "sure scrolls carry no luck");
        assertEquals(1, BotScrolled.rarity(0, 7, 0.6));
    }

    @Test
    void aPointCostsACrafterTheCleanItemAndItsScrollsOverTheExpectedPoints() {
        assertEquals(901_190, BotScrolled.perPoint(570_000, 7, 1_000_000, 60, 2), 1);
        assertEquals(581_428, BotScrolled.perPoint(570_000, 7, 500_000, 100, 1), 1);
    }

    @Test
    void rollTailIsTheExactTailOfTheBaseRolls() {
        assertEquals(1, BotScrolled.rollTail(new int[]{3}, -3), 1e-9);
        assertEquals(1.0 / 7, BotScrolled.rollTail(new int[]{3}, 3), 1e-9, "28 attack rolls 25..31 uniformly");
        assertEquals(3.0 / 7, BotScrolled.rollTail(new int[]{3}, 1), 1e-9);
        assertEquals(1.0 / 9, BotScrolled.rollTail(new int[]{1, 1}, 2), 1e-9, "two stats, both at the top");
    }

    @Test
    void chancesSumToOne() {
        double sum = 0;
        for (int k = 0; k <= TUC; k++) {
            sum += BotCraft.chance(TUC, k, 60);
        }
        assertEquals(1, sum, 1e-9);
        assertEquals(1, BotScrolled.atLeast(0, TUC, 0.6), 1e-9);
        assertEquals(Math.pow(0.6, TUC), BotScrolled.atLeast(TUC, TUC, 0.6), 1e-9);
    }

    @Test
    void aSureScrollCraftIsNeverProfitable() {
        long[] values = new long[TUC + 1];
        values[TUC] = CLEAN + TUC * SURE;
        assertTrue(BotCraft.profit(CLEAN, TUC, SURE, 100, values) < 0, "no free money: the item is worth what it cost, minus the fee and the haircut");
        assertFalse(BotCraft.worth(CLEAN, TUC, SURE, 100, values, Long.MAX_VALUE / 2));
    }

    @Test
    void aGambleCraftNeedsPositiveExpectedProfitAndTheBudget() {
        long[] values = new long[TUC + 1];
        for (int k = 0; k <= TUC; k++) {
            values[k] = CLEAN + k * SURE;
        }
        long dear = 2 * SURE; // a gamble scroll that costs more than it is worth
        assertFalse(BotCraft.worth(CLEAN, TUC, dear, 60, values, Long.MAX_VALUE / 2));
        long cheap = 50_000;
        assertTrue(BotCraft.profit(CLEAN, TUC, cheap, 60, values) > 0);
        assertTrue(BotCraft.worth(CLEAN, TUC, cheap, 60, values, 100_000_000));
        assertFalse(BotCraft.worth(CLEAN, TUC, cheap, 60, values, 1_000_000), "over the budget cap");
    }
}
