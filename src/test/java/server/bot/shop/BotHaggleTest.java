package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.shop.BotTrade.Haggler;
import server.bot.shop.BotTrade.Step;
import server.bot.shop.BotTrade.Walk;
import server.bot.shop.BotTrade.In;
import server.bot.shop.BotTrade.Memory;
import server.bot.shop.BotTrade.Move;
import server.bot.shop.BotTrade.Out;
import server.bot.shop.BotTrade.Reply;
import server.bot.shop.BotTrade.Talk;
import server.bot.shop.BotTrade.Trader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
    // ---- the walk (BotTrade.Haggler): H1-H13 ----

    private static Haggler sell() {
        return new Haggler(false, 100_000, 60_000, 3, 0.35);
    }

    private static Haggler bid() {
        return new Haggler(true, 30_000, 60_000, 3, 0.35);
    }

    @Test
    void h4MeetingMyNumberIsAnAcceptAtMyNumberSellingAndAtHisNumberBuying() {
        Step a = sell().walk(120_000, false, false);
        assertEquals(Walk.ACCEPT, a.kind());
        assertEquals(100_000, a.price(), "selling: at my number");
        Step b = bid().walk(25_000, false, false);
        assertEquals(Walk.ACCEPT, b.kind());
        assertEquals(25_000, b.price(), "buying: at his number");
    }

    @Test
    void h4TheWorkedCaseNinetyKFinalIsOneFinalAtTheLimitAndNothingMore() {
        Haggler w = bid();
        Step f = w.walk(90_000, true, false);
        assertEquals(Walk.FINAL, f.kind());
        assertEquals(60_000, f.price());
        assertEquals(Walk.DECLINE, w.walk(90_000, false, false).kind());
        assertEquals(Walk.DECLINE, w.walk(90_000, true, false).kind());
        assertEquals(Walk.DECLINE, w.walk(61_000, false, false).kind());
        assertEquals(60_000, w.mine, "the final never moves");
        Step ok = w.walk(60_000, false, false);
        assertEquals(Walk.ACCEPT, ok.kind());
        assertEquals(60_000, ok.price());
    }

    @Test
    void h4AFinalWithinTheLimitIsTakenAtOnceAtHisNumber() {
        assertEquals(new Step(Walk.ACCEPT, 55_000), bid().walk(55_000, true, false));
        assertEquals(new Step(Walk.ACCEPT, 80_000), sell().walk(80_000, true, false));
        Step under = sell().walk(40_000, true, false);
        assertEquals(Walk.FINAL, under.kind());
        assertEquals(60_000, under.price(), "a final the bot cannot meet gets his own final at the limit");
    }

    @Test
    void h4ASmallGapOrASplitIsMetInTheMiddleOncePerSession() {
        Haggler w = sell();
        Step m = w.walk(90_000, false, false);
        assertEquals(Walk.ACCEPT, m.kind());
        assertTrue(m.price() >= 90_000 && m.price() <= 100_000, "" + m.price());
        Haggler v = sell();
        assertEquals(Walk.COUNTER, v.walk(70_000, false, false).kind());
        Step split = v.walk(80_000, false, true);
        assertEquals(Walk.ACCEPT, split.kind(), "his split slot");
        assertTrue(split.price() < v.open && split.price() >= 80_000);
        Haggler once = sell();
        once.midUsed = true;
        assertEquals(Walk.COUNTER, once.walk(90_000, false, false).kind(), "the middle is offered once");
    }

    @Test
    void h5AConcessionMovesTowardHimByAShareOfTheGapAndALowballGetsHalfOfThat() {
        Haggler w = sell();
        Step c = w.walk(70_000, false, false);
        assertEquals(Walk.COUNTER, c.kind());
        assertTrue(c.price() < 100_000 && c.price() > 70_000, "" + c.price());
        Haggler fair = sell();
        Haggler low = sell();
        long normal = fair.walk(60_000, false, false).price();
        long half = low.walk(10_000, false, false).price();
        assertTrue(100_000 - half < 100_000 - normal, "a lowball moves him less: " + half + " vs " + normal);
    }

    @Test
    void h6ARoundsUsedUpFinalIsStatedOnceAtTheMiddleAndHeld() {
        Haggler w = sell();
        int counters = 0;
        Step r = null;
        for (int i = 0; i < 6; i++) {
            r = w.walk(20_000 + i * 1_000, false, false);
            counters += r.kind() == Walk.COUNTER ? 1 : 0;
            if (r.kind() == Walk.FINAL) {
                break;
            }
        }
        assertEquals(Walk.FINAL, r.kind());
        assertEquals(3, counters, "H7: at most min(patience, 3) counters");
        assertTrue(r.price() >= 60_000);
        assertEquals(Walk.DECLINE, w.walk(r.price() - 1, false, false).kind());
        assertEquals(Walk.ACCEPT, w.walk(r.price(), false, false).kind());
    }

    @Test
    void h6ANoNumberFromHimIsOneConcessionThenTheFinalNeverAHold() {
        Haggler w = bid();
        Step a = w.walk(0, false, false);
        assertEquals(Walk.COUNTER, a.kind());
        assertTrue(a.price() > 30_000 && a.price() <= 60_000);
        Step last = a;
        for (int i = 0; i < 6 && last.kind() == Walk.COUNTER; i++) {
            last = w.walk(0, false, false);
            assertNotEquals(Walk.HOLD, last.kind());
        }
        assertEquals(Walk.FINAL, last.kind());
        assertEquals(Walk.DECLINE, w.walk(0, false, false).kind());
    }

    @Test
    void h8MovingBackwardsHoldsOnceThenDeclines() {
        Haggler w = sell();
        assertEquals(Walk.COUNTER, w.walk(50_000, false, false).kind());
        long mine = w.mine;
        assertEquals(Walk.HOLD, w.walk(40_000, false, false).kind());
        assertEquals(mine, w.mine, "does not move");
        assertEquals(Walk.DECLINE, w.walk(30_000, false, false).kind());
        Haggler b = bid();
        assertEquals(Walk.COUNTER, b.walk(80_000, false, false).kind());
        assertEquals(Walk.HOLD, b.walk(90_000, false, false).kind(), "a seller raising his price");
    }

    @Test
    void h9ABundleChangeKeepsTheConcessionRoundsAndFinal() {
        Haggler w = sell();
        w.walk(70_000, false, false);
        double share = (double) (w.open - w.mine) / (w.open - w.limit);
        int rounds = w.rounds;
        w.reprice(200_000, 120_000);
        assertEquals(rounds, w.rounds);
        double now = (double) (w.open - w.mine) / (w.open - w.limit);
        assertEquals(share, now, 0.05, "the same share of the gap is conceded on the new total");
        assertTrue(w.mine >= 120_000 && w.mine <= 200_000);
        Haggler f = bid();
        f.walk(90_000, true, false);
        f.reprice(60_000, 120_000);
        assertTrue(f.myFinal);
        assertEquals(120_000, f.mine, "a final at the limit stays at the limit");
    }

    @Test
    void h13AnInsultToASellerIsNotedOnce() {
        Haggler w = sell();
        assertTrue(w.walk(10_000, false, false).lowball());
        assertFalse(w.walk(11_000, false, false).lowball());
        assertFalse(bid().walk(500_000, false, false).lowball(), "a buyer is never insulted");
    }

    @Test
    void randomWalksNeverBreakH1H2H7AndStateAtMostOneFinal() {
        Random rng = new Random(84);
        for (int run = 0; run < 400; run++) {
            boolean buying = rng.nextBoolean();
            long limit = 1_000 + rng.nextInt(2_000_000);
            long open = buying ? Math.round(limit * (0.2 + rng.nextDouble() * 0.7)) : Math.round(limit * (1.1 + rng.nextDouble() * 2));
            int patience = 1 + rng.nextInt(6);
            Haggler w = new Haggler(buying, open, limit, patience, 0.1 + rng.nextDouble() * 0.5);
            long prev = w.mine;
            int counters = 0, finals = 0;
            boolean stated = false;
            for (int i = 0; i < 14; i++) {
                long a = rng.nextInt(10) == 0 ? 0 : Math.max(1, Math.round(limit * (0.1 + rng.nextDouble() * 2.5)));
                Step r = w.walk(a, rng.nextInt(6) == 0, rng.nextInt(8) == 0);
                assertTrue(buying ? w.mine >= prev : w.mine <= prev, "H1 run " + run + " " + prev + " -> " + w.mine);
                assertTrue(buying ? w.mine <= limit : w.mine >= limit, "H2 run " + run + " mine " + w.mine + " limit " + limit);
                if (r.kind() == Walk.ACCEPT) {
                    assertTrue(buying ? r.price() <= limit : r.price() >= limit, "H2 accept " + r.price() + " limit " + limit);
                    break;
                }
                counters += r.kind() == Walk.COUNTER ? 1 : 0;
                finals += r.kind() == Walk.FINAL ? 1 : 0;
                assertFalse(stated && (r.kind() == Walk.COUNTER || r.kind() == Walk.FINAL), "nothing after the bot's final");
                stated |= r.kind() == Walk.FINAL;
                prev = w.mine;
            }
            assertTrue(counters <= Math.min(patience, 3), "H7 run " + run + " counters " + counters);
            assertTrue(finals <= 1);
        }
    }

    @Test
    void talkKeepsRoundsAndHisFinalWhenTheBidIsRestatedOrTheBundleChanges() {
        Talk t = buyer();
        t.move(Move.offer(90_000));
        int rounds = t.rounds;
        long ask = t.ask;
        t.buy(30_000, 60_000);
        assertEquals(rounds, t.rounds);
        assertEquals(ask, t.ask, "his bid never falls back to the opening");
        for (long m : new long[]{85_000, 80_000, 79_000}) {
            t.move(Move.offer(m));
        }
        long fin = t.myFinal;
        assertTrue(fin > 0, "his final is stated");
        t.buy(35_000, 60_000);
        assertEquals(fin, t.myFinal);
        assertEquals(fin, t.ask);
        Talk s = seller();
        s.move(Move.offer(1_000));
        long theirs = s.theirLast;
        int r = s.rounds;
        s.move(Move.item(In.ADD_ITEM, BotTradeTest.item(BotTradeTest.SCROLL)));
        assertEquals(theirs, s.theirLast);
        assertEquals(r, s.rounds);
    }
}
