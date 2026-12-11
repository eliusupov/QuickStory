package server.bot.shop;

import client.Character;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotMerchantHaggleTest {
    static final int SCROLL = BotMerchantTest.SCROLL;
    static final long FAIR = BotMerchantTest.FAIR;

    @AfterEach
    void tearDown() {
        BotAsk.reset();
    }

    static BotTrade.Talk talk(Character c) {
        BotTrade.Talk t = new BotTrade.Talk(BotTrade.trader(c.getId()), BotTrade.REAL, BotTrade.Memory.NONE, 0,
                new BotTrade.Asker(0, 1, List.of()), List.of(), List.of());
        BotMerchant.pace(c, t);
        return t;
    }

    static BotOrders.Order sellOrder(long price) {
        return new BotOrders.Order(1, 1, "x", true, BotOrders.Side.SELL, new BotOrders.Target(Set.of(SCROLL), BotOrders.Cat.SCROLL, 0, 0, 0, ""),
                1, price, true, false, 1, 910000001, 0, "");
    }

    @Test
    void buyOfferStartsLowRisesInSmallStepsNeverPastTheFlipLimitAndWalksAway() {
        BotMerchantTest.market((c, scroll) -> {
            BotMarket.Interest in = new BotEcon().interest(c, sellOrder(60_000));
            assertNotNull(in);
            assertTrue(in.open() <= 0.7 * FAIR && in.open() < in.limit(), "opens low: " + in);
            BotTrade.Talk t = talk(c);
            t.buy(in.open(), in.limit());
            long last = t.ask;
            BotTrade.Reply r = null;
            for (int i = 0; i < 10 && (r == null || r.kind() == BotTrade.Out.COUNTER); i++) {
                r = t.move(BotTrade.Move.offer(60_000));
                if (r.kind() == BotTrade.Out.COUNTER) {
                    System.out.println("seller 60k -> merchant " + r.price() + " (limit " + in.limit() + ")");
                    assertTrue(r.price() >= last && r.price() <= in.limit(), "bid " + r.price());
                    assertTrue(r.price() - last <= 0.2 * (60_000 - last) + 1_000, "small step");
                    last = r.price();
                }
            }
            assertEquals(BotTrade.Out.DECLINE, r.kind(), "seller holds firm over the limit");
        });
    }

    @Test
    void sellOfferStartsHighFallsInSmallStepsNeverUnderTheFloor() {
        for (long paid : new long[]{35_000, 75_000}) {
            BotMerchantTest.market((c, scroll) -> {
                BotMerchant.bought(c, scroll, paid);
                BotMarket.Offer o = BotMerchant.offer(c, scroll, 60_000, FAIR);
                assertTrue(o.ask() >= 1.1 * FAIR, "opens high: " + o.ask());
                assertTrue(o.floor() >= Math.max(paid + server.Trade.getFee(paid), 0.95 * FAIR) - 1, "floor " + o.floor());
                BotTrade.Talk t = talk(c);
                t.bundle.add(scroll);
                t.ask = BotTrade.roundDown(o.ask());
                t.floor = o.floor();
                BotTrade.Reply r = null;
                for (int i = 0; i < 10 && (r == null || r.kind() == BotTrade.Out.COUNTER); i++) {
                    r = t.move(BotTrade.Move.offer(40_000));
                    if (r.kind() == BotTrade.Out.COUNTER) {
                        System.out.println("buyer 40k -> merchant " + r.price() + " (floor " + o.floor() + ")");
                        assertTrue(r.price() >= o.floor(), "ask " + r.price());
                    }
                }
                assertEquals(BotTrade.Out.DECLINE, r.kind());
                BotAsk.reset();
            });
        }
    }

    @Test
    void sellsIntoABidOnlyAboveResaleValuePlusFee() {
        long fair = 1_000_000;
        long fee = server.Trade.getFee(fair);
        assertFalse(BotMerchant.sellsInto(fair + fee, 950_000, fair));
        assertTrue(BotMerchant.sellsInto(fair + fee + 1, 950_000, fair));
        assertFalse(BotMerchant.sellsInto(2_000_000, 3_000_000, fair), "never under his floor");
    }

    @Test
    void aMerchantNeverConcedesMoreThanItsStepAndOthersKeepTheirShare() {
        assertEquals(0.5, BotMerchant.concede(-1, 0.5), 1e-9, "not a merchant: the share is kept");
        BotMerchantTest.market((c, scroll) -> {
            assertTrue(BotMerchant.is(c.getId()) || BotMerchant.concede(c.getId(), 0.5) == 0.5);
            assertTrue(BotMerchant.concede(c.getId(), 0.1) <= 0.1);
        });
    }
}
