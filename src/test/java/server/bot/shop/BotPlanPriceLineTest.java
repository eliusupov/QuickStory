package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BotPlanPriceLineTest {
    @Test
    void wayOverItsWorthNamesWhatItGoesFor() {
        assertEquals("2m? id do 600k max", BotPlan.dearLine(2_000_000, 602_345, 0));
        assertEquals("way too much, goes for like 600k", BotPlan.dearLine(2_000_000, 602_345, 1));
        assertNull(BotPlan.dearLine(650_000, 602_345, 0)); // within the stretch: no line
        assertNull(BotPlan.dearLine(2_000_000, 0, 0));
    }

    @Test
    void boughtCheapTellsTheOwner() {
        assertEquals("ty! cheap btw, goes for ~900k", BotPlan.cheapLine(300_000, 905_000, 0));
        assertNull(BotPlan.cheapLine(700_000, 905_000, 0)); // over DEAL of its worth: a fair buy, no line
        assertNull(BotPlan.cheapLine(0, 905_000, 0));
    }
}
