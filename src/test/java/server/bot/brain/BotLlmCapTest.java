package server.bot.brain;

import org.junit.jupiter.api.Test;
import server.bot.brain.BotLlmBudget.Feature;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One hard daily cap across every feature, warned at 50, 80 and 100%, back to zero at midnight. */
class BotLlmCapTest {
    private LocalDate day = LocalDate.of(2026, 12, 16);

    @Test
    void thereIsOneCapAcrossFeaturesWithWarningsOnTheWay() {
        BotLlmBudget b = new BotLlmBudget(() -> day, 0);
        assertEquals(1.00, BotLlmBudget.TOTAL_DAILY_USD, 0);
        b.record(Feature.TRADE, 0, 1_000_000, 0, 10, false); // $0.35
        assertEquals(0, b.warned());
        b.record(Feature.DIRECT, 0, 500_000, 0, 10, false); // $0.525 total
        assertEquals(50, b.warned());
        b.record(Feature.DIRECT, 0, 400_000, 0, 10, false); // $0.665
        b.record(Feature.TRADE, 0, 250_000, 0, 10, false); // $0.7525
        b.record(Feature.TRADE, 0, 50_000, 0, 10, false); // $0.77 -> not yet 80%
        assertEquals(50, b.warned());
        b.record(Feature.DIRECT, 0, 150_000, 0, 10, false); // $0.8225
        assertEquals(80, b.warned());
        assertTrue(b.allow(Feature.EVAL));
        b.record(Feature.DIRECT, 0, 600_000, 0, 10, false); // $1.03: over
        assertEquals(100, b.warned());
        assertFalse(b.allow(Feature.EVAL), "EVAL itself is under its own cap, the day's total is not");
        day = day.plusDays(1);
        assertTrue(b.allow(Feature.TRADE));
        assertEquals(0, b.total(), 1e-12);
        assertEquals(0, b.warned());
    }
}
