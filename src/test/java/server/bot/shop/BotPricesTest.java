package server.bot.shop;

import client.Character;
import client.inventory.Item;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotPricesTest {
    private static final int SHOPPED = 1000;
    private static final int DROP = 2000;
    private static final int WOLBI = 2070001;
    private static long clock = 0;

    @BeforeEach
    void stub() {
        clock = 1_000_000_000L;
        BotPrices.reset();
        BotPrices.src = new BotPrices.Source() {
            public int shopPrice(int id) {
                return id == SHOPPED ? 10_000 : -1;
            }

            public long npcSell(int id) {
                return id == SHOPPED ? 2_000 : 100;
            }

            public long farm(int id) {
                return id == WOLBI ? 15_000 : 50_000;
            }

            public double quality(Item item) {
                return 1;
            }

            public long now() {
                return clock;
            }

            public int slotMax(int id) {
                return id == WOLBI ? 500 : 1;
            }

            public double unitPrice(int id) {
                return id == WOLBI ? 0.40625 : 0;
            }
        };
    }

    @AfterEach
    void restore() {
        BotPrices.reset();
    }

    private static Item item(int id) {
        return new Item(id, (short) 0, (short) 1);
    }

    @Test
    void shopSoldFairBetweenNpcSellAndShopPrice() {
        long f = BotPrices.fair(item(SHOPPED));
        assertEquals(7_500, f);
        assertTrue(f >= BotPrices.floor(SHOPPED) && f < 10_000);
        assertEquals(2_200, BotPrices.floor(SHOPPED));
    }

    @Test
    void floodOfListingsIsCountedForAnHour() {
        for (int o = 0; o < 30; o++) {
            BotPrices.seen(o, DROP);
        }
        assertEquals(30, BotPrices.listed(DROP));
        clock += 3_600_001L;
        assertEquals(0, BotPrices.listed(DROP));
    }

    @Test
    void eightSalesInTenMinutesRaiseFairTenPercentOnce() {
        long before = BotPrices.fair(item(DROP));
        for (int i = 0; i < 8; i++) {
            BotPrices.close(item(DROP), 1, before, 100 + i, "trade");
        }
        BotLedger.tick();
        assertEquals(Math.ceil(before * 1.1), BotPrices.fair(item(DROP)), 1);
    }

    @Test
    void aBargainSaleChangesNothing() {
        long before = BotPrices.fair(item(DROP));
        BotPrices.sold(item(DROP), 1, before / 5);
        BotLedger.tick();
        assertEquals(before, BotPrices.fair(item(DROP)));
    }

    private static Character bot(int id, int level) {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getId()).thenReturn(id);
        Mockito.when(c.getLevel()).thenReturn(level);
        return c;
    }

    @Test
    void perceivedWidthByPersonaAndStable() {
        Item it = item(DROP);
        long fair = BotPrices.fair(it);
        double widest = 0;
        for (int id = 1; id <= 200; id++) {
            Character regular = bot(id, 50);
            Character noob = bot(id, 10);
            long pr = BotPrices.perceived(regular, it);
            long pn = BotPrices.perceived(noob, it);
            assertTrue(Math.abs(pr - fair) <= fair * 0.1 + 1);
            assertTrue(Math.abs(pn - fair) <= fair * 0.25 + 1);
            widest = Math.max(widest, Math.abs(pn - fair) / (double) fair);
            assertEquals(pr, BotPrices.perceived(regular, it));
        }
        assertTrue(widest > 0.15, "a noob's error goes wider than a regular's");
        assertTrue(BotPrices.perceived(bot(11, 50), it) != BotPrices.perceived(bot(12, 50), it));
        var r = BotPrices.range(it);
        assertEquals(Math.round(fair * 0.8), r.floor());
        assertEquals(Math.round(fair * 1.2), r.ceil());
    }

    @Test
    void aOneStarSaleIsTheFullSetsPriceLessTheRechargeNotAFiveHundredthOfIt() {
        BotPrices.close(new Item(WOLBI, (short) 0, (short) 1), 1, 14_797, 100, "trade");
        long before = BotLedger.price(WOLBI);
        assertTrue(before > 1_000, "the market keeps the price per full stack: " + before);
        BotLedger.tick();
        assertTrue(BotLedger.price(WOLBI) > before, "a one-star sale at the full set's price less its recharge is a sale at the price");
    }
}
