package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.shop.BotTrade.In;
import server.bot.shop.BotTrade.Memory;
import server.bot.shop.BotTrade.Move;
import server.bot.shop.BotTrade.Out;
import server.bot.shop.BotTrade.Reply;
import server.bot.shop.BotTrade.Talk;
import server.bot.shop.BotTrade.Trader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One small state machine per deal: a final is decided once, his own final is stated once and never moves. */
class BotHaggleTest {
    private static Talk buyer() {
        Talk t = BotTradeTest.talk(Trader.FAIR, Memory.NONE);
        t.buy(30_000, 60_000);
        return t;
    }

    private static Talk seller() {
        Talk t = BotTradeTest.talk(Trader.FAIR, Memory.NONE);
        t.move(Move.item(In.ASK_PRICE, BotTradeTest.item(BotTradeTest.RARE)));
        return t;
    }

    @Test
    void ownersExchangeAFinalRepeatedIsDeclinedOnceNeverCreeps() {
        Talk t = buyer();
        Reply a = t.move(Move.offer(90_000));
        assertEquals(Out.COUNTER, a.kind());
        assertTrue(a.price() <= 60_000 && a.price() > 30_000, "one real concession toward the limit: " + a.price());
        Reply b = t.move(Move.offer(90_000)); // the same price again is final
        assertEquals(Out.DECLINE, b.kind());
        assertTrue(t.done);
        assertEquals(Out.SMALLTALK, t.move(Move.offer(90_000)).kind(), "nothing more once it is over");
    }

    @Test
    void hisFinalIsStatedOnceAndNeverMoves() {
        Talk t = buyer();
        long top = 0;
        int finals = 0;
        for (long ask : new long[]{80_000, 85_000, 90_000}) {
            Reply r = t.move(Move.offer(ask));
            top = Math.max(top, r.price());
            finals += r.kind() == Out.FINAL ? 1 : 0;
        }
        assertEquals(1, finals);
        assertEquals(60_000, top, "his final is his limit");
        for (long ask : new long[]{100_000, 70_000, 61_000}) {
            assertEquals(Out.DECLINE, t.move(Move.offer(ask)).kind(), "after his final nothing above it: " + ask);
            t.done = false;
        }
        Reply taken = t.move(Move.offer(58_000));
        assertEquals(Out.ACCEPT, taken.kind());
        assertEquals(58_000, taken.price());
    }

    @Test
    void aFinalWithinHisLimitIsTaken() {
        Talk t = buyer();
        t.playerFinal = true;
        Reply r = t.move(Move.offer(55_000));
        assertEquals(Out.ACCEPT, r.kind());
        assertEquals(55_000, r.price());
    }

    @Test
    void aFinalAboveHisLimitIsDeclinedWithoutACounter() {
        Talk t = buyer();
        t.playerFinal = true;
        assertEquals(Out.DECLINE, t.move(Move.offer(90_000)).kind());
        assertTrue(t.done);
    }

    @Test
    void aSmallGapIsSplit() {
        Talk t = buyer();
        Reply r = t.move(Move.offer(34_000));
        assertEquals(Out.ACCEPT, r.kind());
        assertTrue(r.price() > 30_000 && r.price() <= 34_000, "between the bid and the ask: " + r.price());
    }

    @Test
    void neverMoreThanThreeRoundsThenFinalOrWalk() {
        Talk t = buyer();
        int counters = 0;
        for (int i = 0; i < 12 && !t.done; i++) {
            Reply r = t.move(Move.offer(200_000 - i * 1_000));
            counters += r.kind() == Out.COUNTER ? 1 : 0;
            if (r.kind() == Out.FINAL) {
                break;
            }
        }
        assertTrue(counters <= 2, "counters before the final: " + counters);
    }

    @Test
    void sellerStatesOneFinalAndHoldsIt() {
        Talk t = seller();
        long start = t.ask;
        Reply last = null;
        int finals = 0;
        for (long m : new long[]{1_000, 2_000, 3_000}) {
            last = t.move(Move.offer(m));
            finals += last.kind() == Out.FINAL ? 1 : 0;
            assertTrue(last.price() <= start, "never raises his ask");
        }
        assertEquals(1, finals);
        long fin = last.price();
        assertTrue(fin >= t.floor);
        assertEquals(Out.DECLINE, t.move(Move.offer(fin - 1)).kind(), "under his final: no, not a new counter");
        t.done = false;
        Reply paid = t.move(Move.offer(fin));
        assertEquals(Out.ACCEPT, paid.kind());
    }

    @Test
    void sellerTakesAFinalAtOrAboveHisFloorAndDeclinesBelowOnce() {
        Talk t = seller();
        t.playerFinal = true;
        assertEquals(Out.DECLINE, t.move(Move.offer(1_000)).kind());
        Talk u = seller();
        u.playerFinal = true;
        Reply r = u.move(Move.offer(u.floor));
        assertEquals(Out.ACCEPT, r.kind());
        assertFalse(r.price() < u.floor);
    }

    @Test
    void finalWordsAreRead() {
        for (String s : new String[]{"90k final", "last price 90k", "90k firm", "lowest 90k", "not going lower", "take it or leave it", "90k or no deal", "cant go lower"}) {
            assertTrue(BotTradeText.isFinal(s), s);
        }
        assertFalse(BotTradeText.isFinal("90k?"));
        assertEquals(In.OFFER, BotTradeText.readKeywords("90k final"));
        BotTrade.Move m = BotTradeText.read("90k or no deal", "");
        assertEquals(In.OFFER, m.kind());
        assertEquals(90_000, m.mesos());
    }
}
