package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotDesireTest {
    @Test
    void aWindfallIsRelativeToWhatHeHolds() {
        assertEquals(0.5, BotDesire.windfall(1_000_000, 1_000_000), 1e-9);
        assertTrue(BotDesire.windfall(1_000_000, 100_000_000) < 0.01);
        assertEquals(0, BotDesire.windfall(0, 5));
    }

    @Test
    void appetiteRisesWithLoveMoodAndHerd() {
        assertEquals(0, BotDesire.appetite(0, 1, 1));
        assertEquals(0, BotDesire.appetite(1, -1, 0));
        assertTrue(BotDesire.appetite(0.5, 0.5, 0.5) > BotDesire.appetite(0.5, 0, 0));
    }

    @Test
    void aWhimStaysInsideAppetiteTimesAllowanceAndWhatHeCanSpend() {
        assertEquals(0, BotDesire.limit(100_000, 0, 1_000_000, 1_000_000));
        assertEquals(120_000, BotDesire.limit(100_000, 1, 10_000_000, 10_000_000)); // full appetite: up to HI over its worth
        assertEquals(50_000, BotDesire.limit(100_000, 0.5, 100_000, 10_000_000)); // half his allowance on a whim
        assertEquals(30_000, BotDesire.limit(100_000, 4, 10_000_000, 30_000));
    }
}
