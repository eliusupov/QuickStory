package server.bot.shop;

import client.Character;
import client.inventory.Item;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.BotClock;

import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;

class BotMerchantTest {
    static final int SCROLL = 2043001;
    static final long FAIR = 70_000;

    @AfterEach
    void tearDown() {
        BotAsk.reset();
        BotClock.useSystem();
    }

    interface Body {
        void run(Character merchant, Item scroll);
    }

    /** A merchant who notices the scroll, in a market where it is worth FAIR and no plan wants it. */
    static void market(Body body) {
        try (MockedStatic<tools.DatabaseConnection> db = BotPlanTest.noRows();
             MockedStatic<BotPrices> pr = Mockito.mockStatic(BotPrices.class);
             MockedStatic<BotValue> v = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<BotScrolls> sc = Mockito.mockStatic(BotScrolls.class)) {
            pr.when(() -> BotPrices.perceived(any(), any())).thenReturn(FAIR);
            pr.when(() -> BotPrices.fair(any())).thenReturn(FAIR);
            v.when(BotValue::shopPrices).thenReturn(Map.of());
            v.when(() -> BotValue.shopPrice(anyInt())).thenReturn(-1);
            sc.when(() -> BotScrolls.plan(any(Character.class), any(), any(), anyMap(), any())).thenReturn(List.of());
            Item scroll = new Item(SCROLL, (short) 1, (short) 1);
            for (int id = 1; id < 400; id++) {
                if (BotMerchant.is(id)) {
                    Character c = BotPlanTest.bot(id, id, 10_000_000, false);
                    BotPlan.stale(id);
                    if (BotPlan.judge(c, scroll, 1, 35_000, 0).kind() == BotPlan.Kind.FLIP) {
                        body.run(c, scroll);
                        return;
                    }
                }
            }
            throw new AssertionError("no merchant ever bought at half of fair");
        }
    }

    @Test
    void aboutEightPercentAreMerchantsNeverGenerous() {
        int n = 0;
        for (int id = 1; id <= 5000; id++) {
            boolean m = BotMerchant.is(id);
            n += m ? 1 : 0;
            assertTrue(!m || BotTrade.trader(id) != BotTrade.Trader.GENEROUS);
        }
        assertEquals(400, n, 100);
    }

    @Test
    void buysHalfOfFairSkipsFairAndRelistsAboveWhatHePaid() {
        market((c, scroll) -> {
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, scroll, 1, FAIR, 0), "at fair there is nothing to gain");
            BotMerchant.bought(c, scroll, 35_000);
            long ask = relist(c, scroll, -1);
            assertTrue(ask > 35_000 + server.Trade.getFee(35_000), "relist " + ask);
        });
    }

    @Test
    void neverRelistsBelowCostEvenWhenAnotherStallUndercuts() {
        market((c, scroll) -> {
            long paid = Math.round(BotMerchant.FLIP.buy() * FAIR);
            BotMerchant.bought(c, scroll, paid);
            long ask = relist(c, scroll, Math.round(0.62 * FAIR));
            assertTrue(ask >= paid + server.Trade.getFee(paid), "relist " + ask + " under cost " + paid);
        });
    }

    @Test
    void stockAtCostStaysWithinHisBudget() {
        market((c, scroll) -> {
            Mockito.when(c.getItemQuantity(SCROLL, false)).thenReturn(1);
            BotMerchant.bought(c, scroll, 10_000_000);
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, scroll, 1, 35_000, 0), "10M already tied up of 20M");
        });
    }

    static long relist(Character c, Item scroll, long theirs) {
        BotAsk.Env env = new BotAsk.Env() {
            public long fair(Item it) {
                return FAIR;
            }

            public long floor(int id) {
                return 1_000;
            }

            public int slotMax(int id) {
                return 1;
            }
        };
        if (theirs > 0) {
            BotAsk.seen(c.getId(), scroll, theirs, env);
        }
        return BotAsk.plan(c.getId(), List.of(scroll), BotTrade.trader(c.getId()), new BotTrade.Values() {
            public int shopPrice(int id) {
                return -1;
            }

            public long value(Item it, int job) {
                return FAIR;
            }

            public boolean valuable(int id) {
                return true;
            }

            public int reqJob(int id) {
                return 0;
            }

            public int reqLevel(int id) {
                return 0;
            }
        }, 0, false, new Random(1), env, BotClock.now()).get(0).ask();
    }
}
