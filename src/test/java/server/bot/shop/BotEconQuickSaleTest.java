package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotEconQuickSaleTest {
    @Test
    void aPatientBotAsksTheShopPrice() {
        assertEquals(0, BotEcon.quickCut(false, false, 7));
        assertEquals(1_000_000, BotEcon.quickAsk(1_000_000, 0, 5_000));
    }

    @Test
    void aBotThatWantsMesosNowSellsTwentyToThirtyPercentUnder() {
        for (int id = 1; id < 200; id++) {
            double saving = BotEcon.quickCut(false, true, id), broke = BotEcon.quickCut(true, false, id);
            assertTrue(saving >= 0.20 && saving <= 0.25, "saving " + saving);
            assertTrue(broke >= 0.25 && broke <= 0.30, "broke " + broke);
        }
        assertEquals(BotEcon.quickCut(true, true, 42), BotEcon.quickCut(true, true, 42)); // his price holds still
        assertEquals(750_000, BotEcon.quickAsk(1_000_000, 0.25, 5_000));
    }

    @Test
    void neverUnderWhatTheNpcPays() {
        assertEquals(9_000, BotEcon.quickAsk(10_000, 0.30, 9_000));
    }
}
