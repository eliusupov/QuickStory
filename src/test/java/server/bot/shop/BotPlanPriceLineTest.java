package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BotPlanPriceLineTest {
    @Test
    void wayOverItsWorthNamesWhatItGoesFor() {
        assertEquals("Work Gloves for 2m? id do 600k max", BotPlan.dearLine("Work Gloves", 2_000_000, 602_345, 0));
        assertEquals("Work Gloves is way too much, goes for like 600k", BotPlan.dearLine("Work Gloves", 2_000_000, 602_345, 1));
        assertNull(BotPlan.dearLine("Work Gloves", 650_000, 602_345, 0)); // within the stretch: no line
        assertNull(BotPlan.dearLine("Work Gloves", 2_000_000, 0, 0));
        assertNull(BotPlan.dearLine(null, 2_000_000, 602_345, 0)); // no game name: no line, never a made-up one
    }
}
