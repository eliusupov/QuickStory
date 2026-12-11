package server.bot.shop;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotClock;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class BotPlanMemoTest {
    private static void same(BotPlan a, BotPlan b, String why) {
        assertEquals(a.spendable(), b.spendable(), why);
        assertEquals(a.allowance(), b.allowance(), why);
        assertEquals(a.wants(), b.wants(), why);
        assertEquals(a.npcBuys(), b.npcBuys(), why);
    }

    @Test
    void memoPlanEqualsAFreshlyBuiltOneAtEveryPurse() {
        BotPlanTest.market(() -> {
            Character c = BotPlanTest.bot(951, 1, 1_000_000, false);
            Random rnd = new Random(7);
            for (int i = 0; i < 40; i++) {
                int meso = rnd.nextInt(4) == 0 ? 80_000 + rnd.nextInt(40_000) : rnd.nextInt(20_000_000);
                Mockito.when(c.getMeso()).thenReturn(meso);
                BotPlan memo = BotPlan.of(c);
                assertSame(memo, BotPlan.of(c), "same inputs, same plan");
                BotPlan.stale(951);
                same(memo, BotPlan.of(c), "meso " + meso);
            }
        });
    }

    @Test
    void aNewPurseAHeldBudgetOrAStaleMarkBuildsAgain() {
        BotPlanTest.market(() -> {
            Character c = BotPlanTest.bot(952, 1, 10_000_000, false);
            BotPlan.stale(952);
            BotPlan first = BotPlan.of(c);
            assertSame(first, BotPlan.of(c));
            Mockito.when(c.getMeso()).thenReturn(9_000_000);
            BotPlan second = BotPlan.of(c);
            assertNotSame(first, second);
            assertEquals(9_000_000 - BotPlan.reserve(c), second.spendable());
            BotBudget.hold(952, "k", 500_000, BotClock.now() + 60_000);
            BotPlan held = BotPlan.of(c);
            assertNotSame(second, held);
            assertEquals(second.spendable() - 500_000, held.spendable());
            BotPlan.stale(952);
            assertNotSame(held, BotPlan.of(c));
        });
    }
}
