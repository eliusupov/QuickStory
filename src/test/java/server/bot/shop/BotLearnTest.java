package server.bot.shop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.BotUptime;
import server.bot.shop.BotDealFsm.Fail;
import server.bot.shop.BotDealFsm.Role;
import server.bot.shop.BotDealFsm.Session;
import server.bot.shop.BotOrders.Cat;
import server.bot.shop.BotTrade.Trader;

import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotLearnTest {
    static final Cat C = Cat.EQUIP;

    private int merchant, plain;

    @BeforeEach
    void start() {
        BotAsk.reset();
        BotLearn.store = new BotLearn.Store() {
            public Map<Integer, Map<String, BotLearn.Row>> load() {
                return Map.of();
            }

            public void save(int botId, Map<String, BotLearn.Row> rows) {
            }
        };
        BotLearn.level = id -> id == 3 ? 10 : 50;
        merchant = 1;
        while (!BotMerchant.is(merchant)) {
            merchant++;
        }
        plain = 1000;
        while (BotMerchant.is(plain) || plain == 3) {
            plain++;
        }
    }

    @AfterEach
    void stop() {
        BotLearn.reset();
    }

    @Test
    void asksThatDoNotSellDriftDownToTheClampAndTheNpcFloor() {
        for (int i = 0; i < 5; i++) {
            BotLearn.unsold(plain, C);
        }
        double m = BotLearn.ask(plain, C);
        assertTrue(m < 1 && m > BotLearn.LO, "" + m);
        assertTrue(BotLearn.ask(plain, C, 1000, 1200, 0) < 1000);
        for (int i = 0; i < 200; i++) {
            BotLearn.unsold(plain, C);
        }
        assertEquals(BotLearn.LO, BotLearn.ask(plain, C), 1e-9);
        assertEquals(900, BotLearn.ask(plain, C, 1000, 1200, 900), "never under the NPC floor");
    }

    @Test
    void asksThatSellAtOnceDriftUpUnderTheLedgerHigh() {
        for (int i = 0; i < 200; i++) {
            BotLearn.sold(plain, C, BotUptime.now(), 1);
        }
        assertEquals(BotLearn.HI, BotLearn.ask(plain, C), 1e-9);
        assertEquals(1050, BotLearn.ask(plain, C, 1000, 1050, 0), "never past the ledger's high");
        assertEquals(1111, BotLearn.ask(plain, C, 1000, 5000, 0), 1);
        BotLearn.sold(plain, Cat.WEAPON, BotUptime.now() - BotLearn.QUICK_MS - 1, 1);
        assertEquals(1, BotLearn.ask(plain, Cat.WEAPON), "a slow sale teaches nothing");
    }

    @Test
    void aMerchantLearnsFasterThanANoob() {
        int noob = 3;
        for (int i = 0; i < 3; i++) {
            BotLearn.unsold(merchant, C);
            BotLearn.unsold(plain, C);
            BotLearn.unsold(noob, C);
        }
        assertTrue(BotLearn.ask(merchant, C) < BotLearn.ask(plain, C));
        assertTrue(BotLearn.ask(plain, C) < BotLearn.ask(noob, C));
    }

    @Test
    void bidsTurnedDownRiseNeverPastTheLimitAndBidsTakenAtOnceFall() {
        Session s = new Session(plain, 2);
        s.role = Role.BUYER;
        BotDealFsm.Line l = new BotDealFsm.Line();
        l.itemId = 1472000;
        s.lines.add(l);
        s.failed = Fail.PRICE;
        for (int i = 0; i < 200; i++) {
            BotLearn.deal(plain, s, false);
        }
        Cat c = BotPlan.cat(l.itemId);
        assertEquals(BotLearn.HI, BotLearn.bid(plain, c), 1e-9);
        assertEquals(1050, BotLearn.bid(plain, c, 1000, 1050));
        s.failed = null;
        for (int i = 0; i < 200; i++) {
            BotLearn.deal(plain, s, true);
        }
        assertEquals(BotLearn.LO, BotLearn.bid(plain, c), 1e-9);
    }

    @Test
    void theStallListsLowerAfterUnsoldSessions() {
        BotAsk.Env env = BotAskTest.E;
        long t = BotAskTest.NOW;
        long first = BotAsk.plan(plain, List.of(BotAskTest.item(BotAskTest.RARE)), Trader.FAIR, BotAskTest.V, 0, false, new Random(5), env, t).get(0).ask();
        for (int i = 0; i < 6; i++) {
            BotLearn.unsold(plain, BotPlan.cat(BotAskTest.RARE));
        }
        long later = BotAsk.plan(plain, List.of(BotAskTest.item(BotAskTest.RARE)), Trader.FAIR, BotAskTest.V, 0, false, new Random(5), env, t + BotAsk.ENTRY_MS + 1).get(0).ask();
        assertTrue(later < first && later >= 500_000, first + " -> " + later);
    }

    @Test
    void aTickThreadsFlushDoesNotWaitForTheDatabaseButShutdownDoes() throws Exception {
        java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        java.util.List<Double> saved = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        BotLearn.store = new BotLearn.Store() {
            public Map<Integer, Map<String, BotLearn.Row>> load() {
                return Map.of();
            }

            public void save(int botId, Map<String, BotLearn.Row> rows) {
                try {
                    gate.await();
                } catch (InterruptedException ignored) {
                }
                saved.add(rows.get(C.name()).ask());
            }
        };
        BotLearn.unsold(plain, C);
        double expect = BotLearn.ask(plain, C);
        long t0 = System.nanoTime();
        Thread t = new Thread(BotLearn::flush, "bot-tick");
        t.start();
        t.join(5000);
        assertTrue(!t.isAlive() && (System.nanoTime() - t0) / 1_000_000 < 3000, "the tick waited for the store");
        assertTrue(saved.isEmpty());
        gate.countDown();
        server.bot.brain.BotData.drain();
        assertEquals(List.of(expect), saved);
    }
}
