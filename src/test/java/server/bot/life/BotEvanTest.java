package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.JobFamily;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotEvanTest {
    @Test
    void evanPlanIsAllTenGrowths() {
        assertArrayEquals(new int[]{2200, 2210, 2211, 2212, 2213, 2214, 2215, 2216, 2217, 2218}, BotCreate.path(new Random(1), JobFamily.Family.EVAN, 0));
    }

    @Test
    void tutorialMapsAreTheEvanStartAndFarm() {
        assertTrue(BotEvan.tutorial(900010000) && BotEvan.tutorial(100030100) && BotEvan.tutorial(100030300));
        assertFalse(BotEvan.tutorial(100000000) || BotEvan.tutorial(100020000) || BotEvan.tutorial(140000000));
    }
}
