package server.bot.shop;

import client.Character;
import client.inventory.Item;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;

class BotEconTest {
    static final int SCROLL = 2043001;
    final BotEcon econ = new BotEcon();

    static BotOrders.Order order(int poster, BotOrders.Side side, long price) {
        return new BotOrders.Order(1, poster, "x", true, side, new BotOrders.Target(Set.of(), BotOrders.Cat.SCROLL, 0, 0, 0, ""),
                1, price, true, false, 1, 910000001, 0, "");
    }

    interface Body {
        void run(Character c, MockedStatic<BotPrices> pr);
    }

    static void market(Body body) {
        Character c = BotPlanTest.bot(950, 1, 1_000_000, false);
        try (MockedStatic<tools.DatabaseConnection> db = BotPlanTest.noRows();
             MockedStatic<BotPrices> pr = Mockito.mockStatic(BotPrices.class);
             MockedStatic<BotPlan> pl = Mockito.mockStatic(BotPlan.class, Mockito.CALLS_REAL_METHODS)) {
            pr.when(() -> BotPrices.perceived(any(), any())).thenReturn(1_000L);
            pr.when(() -> BotPrices.floor(anyInt())).thenReturn(100L);
            pl.when(() -> BotPlan.reserve(any())).thenReturn(990_000L);
            pl.when(() -> BotPlan.of(any())).thenAnswer(i -> new BotPlan(1_000_000, 0, List.of(BotPlanTest.ranked(SCROLL, 10_000, 1, false))));
            body.run(c, pr);
        }
    }

    @Test
    void interestNamesTheWantAndDropsDearOrOwnOrders() {
        market((c, pr) -> {
            BotMarket.Interest i = econ.interest(c, order(1, BotOrders.Side.SELL, 12_000));
            assertEquals(new BotMarket.Interest(BotOrders.Side.BUY, i.item(), SCROLL, 1, 8_000, 10_000), i);
            assertNull(econ.interest(c, order(1, BotOrders.Side.SELL, 14_000)), "over 1.3 x his limit");
            assertNull(econ.interest(c, order(950, BotOrders.Side.SELL, 1)), "his own order");
        });
    }

    @Test
    void wantsAndPriceBand() {
        market((c, pr) -> {
            assertEquals(10_000, econ.wants(c).get(0).limit());
            assertEquals(new BotTrade.Band(800, 1_200), econ.price(c, new Item(SCROLL, (short) 0, (short) 1), BotOrders.Side.SELL));
            pr.when(() -> BotPrices.floor(anyInt())).thenReturn(1_100L);
            assertEquals(1_100, econ.price(c, new Item(SCROLL, (short) 0, (short) 1), BotOrders.Side.BUY).floor(), "a bid opens over what the NPC pays");
            assertEquals(1_100, econ.price(c, new Item(SCROLL, (short) 0, (short) 1), BotOrders.Side.SELL).floor(), "nor does he sell under it");
            pr.when(() -> BotPrices.floor(anyInt())).thenReturn(5_000L);
            assertEquals(1_200, econ.price(c, new Item(SCROLL, (short) 0, (short) 1), BotOrders.Side.BUY).floor(), "never past his limit");
        });
    }

    @Test
    void acceptableNeverEndsUnderTheReserve() {
        market((c, pr) -> {
            Item it = new Item(SCROLL, (short) 0, (short) 1);
            assertTrue(econ.acceptable(c, List.of(), 900, List.of(it), 0));
            assertFalse(econ.acceptable(c, List.of(), 1_100, List.of(it), 0), "pays more than it is worth");
            assertTrue(econ.acceptable(c, List.of(it), 0, List.of(), 900), "gets more than his floor");
            assertFalse(econ.acceptable(c, List.of(it), 0, List.of(), 700), "under his floor");
        });
        Character rich = BotPlanTest.bot(951, 1, 1_000_000, false);
        try (MockedStatic<tools.DatabaseConnection> db = BotPlanTest.noRows();
             MockedStatic<BotPrices> pr = Mockito.mockStatic(BotPrices.class);
             MockedStatic<BotPlan> pl = Mockito.mockStatic(BotPlan.class, Mockito.CALLS_REAL_METHODS)) {
            pr.when(() -> BotPrices.perceived(any(), any())).thenReturn(50_000L);
            pl.when(() -> BotPlan.reserve(any())).thenReturn(990_000L);
            assertFalse(econ.acceptable(rich, List.of(), 20_000, List.of(new Item(SCROLL, (short) 0, (short) 1)), 0), "a fair buy that ends under the reserve");
        }
    }

    @Test
    void doneFeedsPricesAndNoBuyBack() {
        market((c, pr) -> {
            Item it = new Item(SCROLL, (short) 0, (short) 1);
            econ.done(c, 2, List.of(it), 0, List.of(), 9_000, true);
            pr.verify(() -> BotPrices.close(it, 1, 9_000, 2, "trade"));
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, it, 1, 1, 0), "sold today: not bought back");
        });
    }

    @Test
    void doneFromOwnAccountFeedsNothing() {
        market((c, pr) -> {
            Item it = new Item(SCROLL, (short) 0, (short) 1);
            econ.done(c, c.getId(), List.of(it), 0, List.of(), 9_000, true);
            pr.verify(() -> BotPrices.close(any(), anyInt(), anyLong(), anyInt(), any()), Mockito.never());
        });
    }
}
