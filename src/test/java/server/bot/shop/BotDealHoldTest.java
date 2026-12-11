package server.bot.shop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotTalk.Chan;
import server.bot.shop.BotDealFsm.Event;
import server.bot.shop.BotDealFsm.Fail;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Kind;
import server.bot.shop.BotDealFsm.Phase;
import server.bot.shop.BotDealFsm.Place;
import server.bot.shop.BotDealFsm.Session;
import server.bot.shop.BotDealFsm.Slots;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An agreed buy sets its mesos aside; a second deal of the same bot cannot spend them. */
class BotDealHoldTest {
    private static final long T0 = 1_000_000;

    @BeforeEach
    void start() {
        BotClock.useManual(System.currentTimeMillis());
        BotBudget.reset();
    }

    @AfterEach
    void stop() {
        BotBudget.reset();
        BotClock.useSystem();
    }

    private static Session buyer() {
        Session s = BotDealFsmTest.buy(Place.NEAR);
        s.now = T0;
        s.startedAt = s.lastHeardAt = s.phaseAt = T0;
        return s;
    }

    /** One driver step: the machine, then the budget. */
    private static void say(Session s, Event e) {
        BotDealFsm.step(s, e);
        BotDealFsm.budget(s);
    }

    @Test
    void agreedBuyHoldsItsMesosUntilItEnds() {
        Session a = buyer();
        say(a, Event.text(T0, Intent.NAME_ITEM, new Slots("scroll", 0, false, 0, false, false, false, false, 0, null, null), Chan.MAP));
        say(a, Event.text(T0 + 1, Intent.ACCEPT, Slots.NONE, Chan.MAP));
        assertEquals(Phase.AGREED, a.phase);
        long total = a.terms.total();
        assertTrue(total > 0);
        assertEquals(total, BotBudget.held(1), "set aside at AGREED");

        Session b = buyer();
        say(b, Event.text(T0, Intent.NAME_ITEM, new Slots("scroll", 0, false, 0, false, false, false, false, 0, null, null), Chan.MAP));
        b.botMesos = total + 5;
        say(b, Event.text(T0 + 1, Intent.ACCEPT, Slots.NONE, Chan.MAP));
        assertEquals(Phase.FAILED, b.phase, "the held mesos are not his to spend");
        assertEquals(Fail.BROKE, b.failed);
        assertEquals(total, BotBudget.held(1), "the failed deal holds nothing of its own");

        say(a, Event.of(Kind.HE_LOGGED_OUT, T0 + 2));
        assertEquals(Phase.FAILED, a.phase);
        assertEquals(0, BotBudget.held(1), "released when the deal ends");
    }
}
