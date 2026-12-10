package server.bot.shop;

import client.Character;
import client.inventory.Item;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotPricesTest {
    private static final int SHOPPED = 1000;
    private static final int DROP = 2000;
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
                return 50_000;
            }

            public double quality(Item item) {
                return 1;
            }

            public long now() {
                return clock;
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

    private static final long HOUR = 3_600_000L;

    @Test
    void manyWantersNoListingsClimbGraduallyAndBounded() {
        long base = BotPrices.fair(item(DROP));
        for (int i = 0; i < 20; i++) {
            BotPrices.want(i, Set.of(DROP));
        }
        assertEquals(base, BotPrices.fair(item(DROP)));
        long prev = base;
        for (int i = 0; i < 40; i++) {
            clock += HOUR / 2;
            long f = BotPrices.fair(item(DROP));
            assertTrue(f >= prev && f <= base * 3);
            assertTrue(f - prev <= base);
            prev = f;
        }
        assertEquals(base * 3, prev, base * 0.01);
    }

    @Test
    void floodOfListingsSinksGraduallyAndBounded() {
        long base = BotPrices.fair(item(DROP));
        long prev = base;
        for (int i = 0; i < 40; i++) {
            clock += HOUR / 2;
            for (int o = 0; o < 30; o++) {
                BotPrices.seen(o, DROP);
            }
            long f = BotPrices.fair(item(DROP));
            assertTrue(f <= prev && f >= base / 2);
            assertTrue(prev - f <= base / 2);
            prev = f;
        }
        assertEquals(base / 2, prev, base * 0.01);
    }

    @Test
    void eightSalesPullFairButStayClamped() {
        for (int i = 0; i < 8; i++) {
            BotPrices.sold(item(DROP), 1, 70_000);
        }
        long f = BotPrices.fair(item(DROP));
        assertEquals(Math.round(0.3 * 50_000 + 0.7 * 70_000), f);
        assertTrue(f >= 25_000 && f <= 100_000);
    }

    @Test
    void outlierSaleChangesNothing() {
        long before = BotPrices.fair(item(DROP));
        BotPrices.sold(item(DROP), 1, 10_000);
        BotPrices.sold(item(DROP), 1, 500_000);
        assertEquals(before, BotPrices.fair(item(DROP)));
    }

    @Test
    void pressureEasesBackWhenDemandLeaves() {
        long base = BotPrices.fair(item(DROP));
        for (int i = 0; i < 20; i++) {
            BotPrices.want(i, Set.of(DROP));
        }
        clock += 2 * HOUR;
        long high = BotPrices.fair(item(DROP));
        assertTrue(high > base);
        for (int i = 0; i < 20; i++) {
            BotPrices.want(i, Set.of());
        }
        clock += 20 * HOUR;
        assertEquals(base, BotPrices.fair(item(DROP)), base * 0.01);
    }

    @Test
    void perceivedWithinTenPercentAndDiffersPerBot() {
        Item it = item(DROP);
        long fair = BotPrices.fair(it);
        Character a = Mockito.mock(Character.class);
        Character b = Mockito.mock(Character.class);
        Mockito.when(a.getId()).thenReturn(11);
        Mockito.when(b.getId()).thenReturn(12);
        long pa = BotPrices.perceived(a, it);
        long pb = BotPrices.perceived(b, it);
        assertTrue(Math.abs(pa - fair) <= fair * 0.1 + 1);
        assertTrue(Math.abs(pb - fair) <= fair * 0.1 + 1);
        assertTrue(pa != pb);
        assertEquals(pa, BotPrices.perceived(a, it));
        var r = BotPrices.range(it);
        assertEquals(Math.round(fair * 0.8), r.floor());
        assertEquals(Math.round(fair * 1.2), r.ceil());
    }
}
