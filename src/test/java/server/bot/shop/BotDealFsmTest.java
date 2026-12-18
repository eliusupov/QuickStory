package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.BotTalk.Chan;
import server.bot.shop.BotDealFsm.Act;
import server.bot.shop.BotDealFsm.ActType;
import server.bot.shop.BotDealFsm.Cause;
import server.bot.shop.BotDealFsm.Event;
import server.bot.shop.BotDealFsm.Fail;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Kind;
import server.bot.shop.BotDealFsm.Line;
import server.bot.shop.BotDealFsm.Phase;
import server.bot.shop.BotDealFsm.Place;
import server.bot.shop.BotDealFsm.Role;
import server.bot.shop.BotDealFsm.SayKey;
import server.bot.shop.BotDealFsm.Serve;
import server.bot.shop.BotDealFsm.Session;
import server.bot.shop.BotDealFsm.Slots;
import server.bot.shop.BotDealFsm.Standing;
import server.bot.shop.BotDealFsm.Terms;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every row of design 4.3, the SETTLE rule 5.2 and the gap rows, fed scripted events only. */
class BotDealFsmTest {
    static final int SPEAR = 1432000, SCROLL = 2340000, GLOVE = 1082002, OTHER_GLOVE = 1082149;
    static final long T0 = 1_000_000;

    private long now = T0;
    private final List<Act> all = new ArrayList<>();

    static Line line(int id, String name, int qty, long open, long limit, String sig) {
        Line l = new Line();
        l.itemId = id;
        l.name = name;
        l.qty = qty;
        l.unitOpen = open;
        l.unitLimit = limit;
        l.statSig = sig;
        return l;
    }

    /** The bot sells a spear, 100k down to 60k, in a window with him. */
    static Session sellBare(Place place) {
        Session s = new Session(1, 2);
        s.role = Role.SELLER;
        s.place = place;
        s.onlyLine = line(SPEAR, "fairy spear", 1, 100_000, 60_000, "83att");
        return s;
    }

    /** The bot buys: bid 30k up to 60k. */
    static Session buy(Place place) {
        Session s = buyBare(place);
        s.lines.add(s.windowLine);
        return s;
    }

    static Session buyBare(Place place) {
        Session s = new Session(1, 2);
        s.role = Role.BUYER;
        s.place = place;
        s.windowLine = line(SCROLL, "white scroll", 1, 30_000, 60_000, null);
        s.adLine = s.windowLine;
        return s;
    }

    /** The driver resolved the item he named into the lines. */
    static Session sell(Place place) {
        Session s = sellBare(place);
        s.lines.add(s.onlyLine);
        return s;
    }

    private List<Act> text(Session s, Intent in, Slots sl) {
        return text(s, in, sl, Chan.MAP);
    }

    private List<Act> text(Session s, Intent in, Slots sl, Chan ch) {
        return run(s, Event.text(now, in, sl, ch));
    }

    private List<Act> run(Session s, Event e) {
        List<Act> out = BotDealFsm.step(s, e);
        all.addAll(out);
        return out;
    }

    private List<Act> ev(Session s, Kind k) {
        return run(s, Event.of(k, now));
    }

    private List<Act> tick(Session s, long ms) {
        now += ms;
        return ev(s, Kind.TICK);
    }

    private static Slots offer(long a) {
        return new Slots(null, 0, false, a, false, false, false, false, 0, null, null);
    }

    private static Slots final_(long a) {
        return new Slots(null, 0, false, a, false, false, true, false, 0, null, null);
    }

    private static Slots item(String name) {
        return new Slots(name, 0, false, 0, false, false, false, false, 0, null, null);
    }

    private static Slots delta(long d) {
        return new Slots(null, 0, false, 0, false, false, false, false, d, null, null);
    }

    private static boolean said(List<Act> acts, SayKey k) {
        return acts.stream().anyMatch(a -> a.type() == ActType.SAY && a.key() == k);
    }

    private static Act sayAct(List<Act> acts, SayKey k) {
        return acts.stream().filter(a -> a.type() == ActType.SAY && a.key() == k).findFirst().orElse(null);
    }

    private static long count(List<Act> acts, ActType t) {
        return acts.stream().filter(a -> a.type() == t).count();
    }

    private static long n(Act a) {
        return ((Number) a.vars().get("n")).longValue();
    }

    private void agreeOnSale(Session s, long price) {
        text(s, Intent.ASK_PRICE, item("spear"));
        text(s, Intent.OFFER, offer(price));
        assertEquals(Phase.AGREED, s.phase);
    }

    // ---- none / contact ----

    @Test
    void aScammerIsRefusedAndASecondPlayerIsQueuedOnce() {
        Session s = sell(Place.NEAR);
        s.scammer = true;
        List<Act> a = text(s, Intent.ASK_PRICE, item("spear"));
        assertTrue(said(a, SayKey.SCAM_NO));
        assertEquals(Fail.SCAM, s.failed);
        Session q = sell(Place.NEAR);
        q.queueOf = 7;
        assertTrue(said(text(q, Intent.ASK_PRICE, item("spear")), SayKey.QUEUE));
        assertFalse(said(text(q, Intent.ASK_PRICE, item("spear")), SayKey.QUEUE), "once");
        assertEquals(Phase.CONTACT, q.phase);
        List<Act> inv = ev(q, Kind.INVITE_IN);
        assertEquals(1, count(inv, ActType.LEAVE), "the invite is declined");
    }

    @Test
    void contactNamedItemFreezesBoundsQuotesWithTheItemNameAndPlacesIt() {
        Session s = sell(Place.WINDOW);
        List<Act> a = text(s, Intent.NAME_ITEM, item("spear"));
        assertEquals(Phase.HAGGLE, s.phase);
        Act q = sayAct(a, SayKey.QUOTE);
        assertNotNull(q);
        assertEquals("fairy spear", q.vars().get("item"), "I12: the first line names the item");
        assertEquals(100_000, n(q));
        assertEquals(new Standing(true, 100_000, false), s.standing);
        assertEquals(1, count(a, ActType.PUT_ITEM), "a seller with a window puts the item in");
    }

    @Test
    void contactRefusalsAreSaidOnceAndTheSecondEndsTheSession() {
        Session s = buy(Place.NEAR);
        s.serve = Serve.NOT_WANTED;
        s.wantedItem = "ilbi";
        Act a = sayAct(text(s, Intent.NAME_ITEM, item("subi")), SayKey.NOT_WANTED);
        assertEquals("ilbi", a.vars().get("wanted"), "NOT_WANTED carries the wanted item");
        assertEquals(Phase.CONTACT, s.phase);
        text(s, Intent.NAME_ITEM, item("subi"));
        assertEquals(Fail.NOT_WANTED, s.failed);
        Session h = sell(Place.NEAR);
        h.serve = Serve.NOT_HAVE;
        h.altItem = "steelys";
        h.altPrice = 500_000;
        Act nh = sayAct(text(h, Intent.NAME_ITEM, item("ilbi")), SayKey.NOT_HAVE);
        assertEquals("steelys", nh.vars().get("alt"));
        Session c = sell(Place.NEAR);
        c.serve = Serve.CANT_TRADE;
        assertTrue(said(text(c, Intent.NAME_ITEM, item("x")), SayKey.CANT_TRADE_THAT));
    }

    @Test
    void contactAskWhatListsAndABareAskWhatResolvesTheSubject() {
        Session s = sellBare(Place.NEAR);
        s.menu = List.of("spear 100k");
        Slots side = new Slots(null, 0, false, 0, false, false, false, false, 0, BotOrders.Side.SELL, null);
        assertTrue(said(text(s, Intent.ASK_WHAT, side), SayKey.LIST));
        assertEquals(Phase.CONTACT, s.phase);
        assertTrue(said(text(s, Intent.ASK_WHAT, Slots.NONE), SayKey.QUOTE), "gap row 3: bare 'got any?' quotes the only item");
        assertEquals(Phase.HAGGLE, s.phase);
    }

    @Test
    void aBareSubjectComesFromTheAdThenTheWindowThenTheOnlyItemElseAskWhich() {
        for (Intent in : new Intent[]{Intent.ASK_PRICE, Intent.ACCEPT, Intent.ASK_SHOW, Intent.OFFER}) {
            Session s = sellBare(Place.NEAR);
            s.adLine = line(OTHER_GLOVE, "brown wg", 1, 50_000, 30_000, null);
            s.windowLine = line(GLOVE, "wg", 1, 40_000, 20_000, null);
            text(s, in, in == Intent.OFFER ? offer(10_000) : Slots.NONE);
            assertEquals(Phase.HAGGLE, s.phase, in.name());
            assertEquals(OTHER_GLOVE, s.lines.get(0).itemId, "the live ad first: " + in);
        }
        Session w = sellBare(Place.NEAR);
        w.windowLine = line(GLOVE, "wg", 1, 40_000, 20_000, null);
        text(w, Intent.ASK_PRICE, Slots.NONE);
        assertEquals(GLOVE, w.lines.get(0).itemId, "then the window item");
        Session o = sellBare(Place.NEAR);
        text(o, Intent.ASK_PRICE, Slots.NONE);
        assertEquals(SPEAR, o.lines.get(0).itemId, "then the only sellable item");
        Session none = sellBare(Place.NEAR);
        none.onlyLine = null;
        assertTrue(said(text(none, Intent.ASK_PRICE, Slots.NONE), SayKey.ASK_WHICH));
        assertEquals(Phase.CONTACT, none.phase);
        Session acc = sellBare(Place.NEAR);
        acc.onlyLine = null;
        assertTrue(said(text(acc, Intent.ACCEPT, Slots.NONE), SayKey.ASK_WHICH));
    }

    @Test
    void contactWindowOpenAndNothingForEightSecondsAsksWhat() {
        Session s = sellBare(Place.NEAR);
        s.onlyLine = null;
        ev(s, Kind.WINDOW_OPEN);
        assertEquals(Place.WINDOW, s.place);
        assertFalse(said(tick(s, 7_000), SayKey.ASK_WHAT));
        assertTrue(said(tick(s, 1_000), SayKey.ASK_WHAT));
        assertFalse(said(tick(s, 1_000), SayKey.ASK_WHAT), "once");
    }

    @Test
    void aSellerWithALiveAdPlacesItsItemWhenTheWindowOpens() {
        Session s = sellBare(Place.NEAR);
        s.onlyLine = null;
        s.adLine = line(SPEAR, "fairy spear", 1, 100_000, 60_000, "83att");
        List<Act> a = ev(s, Kind.WINDOW_OPEN);
        assertEquals(1, count(a, ActType.PUT_ITEM));
        assertEquals(Phase.HAGGLE, s.phase);
    }

    @Test
    void heldItemIsToldToTheSecondAskerAndWaitReservesIt() {
        Session first = sell(Place.NEAR);
        text(first, Intent.ASK_PRICE, item("spear"));
        text(first, Intent.WAIT, Slots.NONE);
        assertTrue(first.reserved, "reserved for the first asker");
        assertEquals(3, first.slow, "timers x3");
        tick(first, 5 * 60_000 + 1);
        assertFalse(first.reserved, "released on timeout");
        Session second = sell(Place.NEAR);
        second.heldBy = "Alice";
        Act held = sayAct(text(second, Intent.ASK_PRICE, item("spear")), SayKey.HELD);
        assertNotNull(held);
        assertEquals(Phase.CONTACT, second.phase);
    }

    // ---- HAGGLE ----

    @Test
    void askPriceQuotesThenRestatesTheNumberEveryTime() {
        Session s = sell(Place.NEAR);
        assertTrue(said(text(s, Intent.ASK_PRICE, item("spear")), SayKey.QUOTE));
        for (int i = 0; i < 4; i++) {
            assertTrue(said(text(s, Intent.ASK_PRICE, Slots.NONE), SayKey.MY_NUMBER), "ask " + (i + 2) + " gets the number again");
        }
    }

    @Test
    void showPlacesTheItemOnTheFirstAskThenDescribesThenSaysItsInTheWindowThenNothing() {
        Session s = sell(Place.WINDOW);
        List<Act> first = text(s, Intent.ASK_SHOW, item("spear"), Chan.TRADE);
        assertEquals(1, count(first, ActType.PUT_ITEM), "I6: the item is in the window after the first ask");
        assertTrue(said(first, SayKey.QUOTE));
        List<Act> second = text(s, Intent.ASK_SHOW, Slots.NONE, Chan.TRADE);
        assertTrue(said(second, SayKey.DESCRIBE));
        assertEquals(0, count(second, ActType.PUT_ITEM), "never placed twice");
        assertTrue(said(text(s, Intent.ASK_SHOW, Slots.NONE, Chan.TRADE), SayKey.IN_WINDOW));
        assertTrue(text(s, Intent.ASK_SHOW, Slots.NONE, Chan.TRADE).isEmpty());
        long quotes = all.stream().filter(a -> a.key() == SayKey.QUOTE).count();
        assertEquals(1, quotes, "the price is said once");
    }

    @Test
    void showOutsideAWindowInvitesWhenNearAndDescribesWhenApart() {
        Session near = sell(Place.NEAR);
        List<Act> a = text(near, Intent.ASK_SHOW, item("spear"));
        assertEquals(1, count(a, ActType.INVITE));
        assertEquals(Place.INVITED, near.place);
        Session apart = sell(Place.APART);
        text(apart, Intent.ASK_PRICE, item("spear"));
        assertTrue(said(text(apart, Intent.ASK_SHOW, Slots.NONE), SayKey.DESCRIBE));
        Session buyer = buy(Place.WINDOW);
        text(buyer, Intent.NAME_ITEM, item("scroll"));
        assertTrue(said(text(buyer, Intent.ASK_SHOW, Slots.NONE), SayKey.PUT_ITEM_PLS), "the buyer asks to see it");
    }

    @Test
    void offerRunsTheWalkCounterThenAcceptAndNumbersOnlyMoveTowardHim() {
        Session s = sell(Place.NEAR);
        text(s, Intent.ASK_PRICE, item("spear"));
        long last = s.walker.mine;
        List<Act> c = text(s, Intent.OFFER, offer(70_000));
        Act counter = sayAct(c, SayKey.COUNTER);
        assertNotNull(counter);
        assertTrue(n(counter) < last && n(counter) >= 60_000, "I3: toward him, not past the limit");
        assertEquals(new Standing(true, n(counter), false), s.standing);
        assertEquals(1, s.rounds);
        text(s, Intent.OFFER, offer(n(counter)));
        assertEquals(Phase.AGREED, s.phase);
        assertEquals(n(counter), s.terms.total());
    }

    @Test
    void acceptOfAStandingBotOfferAgreesAtExactlyThatNumber() {
        Session s = sell(Place.NEAR);
        text(s, Intent.ASK_PRICE, item("spear"));
        text(s, Intent.OFFER, offer(40_000));
        long standing = s.standing.total();
        assertTrue(s.standing.byMe());
        List<Act> a = text(s, Intent.ACCEPT, Slots.NONE);
        assertEquals(Phase.AGREED, s.phase, "I1");
        assertEquals(standing, s.terms.total());
        assertEquals(standing, n(sayAct(a, SayKey.ACCEPT)));
    }

    @Test
    void acceptAgainstHisOwnNumberReWalksItAsFinalAndAcceptWithNothingQuotes() {
        Session s = buy(Place.NEAR);
        assertTrue(said(text(s, Intent.ACCEPT, Slots.NONE), SayKey.NAME_AND_BID), "no standing offer: the opening number becomes standing");
        assertEquals(30_000, s.standing.total());
        Session h = sell(Place.NEAR);
        text(h, Intent.ASK_PRICE, item("spear"));
        h.standing = new Standing(false, 80_000, false);
        h.walker.hisLast = 80_000;
        text(h, Intent.ACCEPT, Slots.NONE);
        assertEquals(Phase.AGREED, h.phase, "his number repeated as a final, within the limit: taken");
        assertEquals(80_000, h.terms.total());
        assertTrue(h.hisFinal);
    }

    @Test
    void rejectGivesOneConcessionThenTheFinalNeverAHold() {
        Session s = sell(Place.NEAR);
        text(s, Intent.ASK_PRICE, item("spear"));
        assertTrue(said(text(s, Intent.REJECT, Slots.NONE), SayKey.COUNTER));
        boolean fin = false;
        for (int i = 0; i < 5 && !fin; i++) {
            List<Act> a = text(s, Intent.REJECT, Slots.NONE);
            assertFalse(said(a, SayKey.HOLD));
            fin = said(a, SayKey.FINAL);
        }
        assertTrue(fin);
        assertTrue(s.myFinal);
    }

    @Test
    void theWorkedCaseNinetyKFinalAnsweredOnceAtTheLimitThenNothingMore() {
        Session s = buy(Place.WINDOW);
        s.role = Role.BUYER;
        text(s, Intent.NAME_ITEM, item("scroll"), Chan.TRADE);
        List<Act> a = text(s, Intent.OFFER, final_(90_000), Chan.TRADE);
        Act fin = sayAct(a, SayKey.FINAL);
        assertEquals(60_000, n(fin));
        List<Act> more = new ArrayList<>();
        more.addAll(text(s, Intent.OFFER, offer(90_000), Chan.TRADE));
        more.addAll(text(s, Intent.OFFER, final_(90_000), Chan.TRADE));
        more.addAll(text(s, Intent.OFFER, offer(70_000), Chan.TRADE));
        assertEquals(1, more.stream().filter(x -> x.key() == SayKey.DECLINE_PRICE).count(), "I5: one DECLINE_PRICE, then silence");
        assertTrue(more.stream().noneMatch(x -> x.vars().containsKey("n")), "no number after the final");
        text(s, Intent.ACCEPT, Slots.NONE, Chan.TRADE);
        assertEquals(60_000, s.terms.total());
        assertEquals(Phase.SETTLE, s.phase, "a window is open: the agreed buyer settles at once");
    }

    @Test
    void addDropAndSetQtyRebuildTheTotalKeepingTheConcession() {
        Session s = sell(Place.WINDOW);
        text(s, Intent.ASK_PRICE, item("spear"));
        text(s, Intent.OFFER, offer(70_000));
        long before = s.walker.mine;
        int rounds = s.rounds;
        s.pending = line(GLOVE, "wg", 1, 40_000, 20_000, null);
        List<Act> a = text(s, Intent.ADD_ITEM, item("wg"));
        assertEquals(2, s.lines.size());
        assertEquals(rounds, s.rounds, "rounds stay");
        assertTrue(s.walker.mine > before, "the total grew");
        assertEquals(1, count(a, ActType.PUT_ITEM), "the added bot item goes in the window");
        assertEquals(1, s.myPlaced.size() - (s.myPlaced.contains(0) ? 1 : 0), "only the new line is placed");
        s.pendingIdx = 1;
        text(s, Intent.DROP_ITEM, Slots.NONE);
        assertEquals(1, s.lines.size());
        Session st = sell(Place.NEAR);
        st.onlyLine.qty = 5;
        st.onlyLine.have = 5;
        text(st, Intent.ASK_PRICE, item("spear"));
        Slots two = new Slots(null, 2, false, 0, false, false, false, false, 0, null, null);
        text(st, Intent.SET_QTY, two);
        assertEquals(2, st.lines.get(0).qty);
        Slots ten = new Slots(null, 10, false, 0, false, false, false, false, 0, null, null);
        assertTrue(said(text(st, Intent.SET_QTY, ten), SayKey.HAVE), "above stock: say what there is");
        assertEquals(5, st.lines.get(0).qty);
    }

    @Test
    void swapWalksOnHisItemsValueAndAnEvenSwapIsAcceptedWhenTheMarketAgrees() {
        Session s = sell(Place.NEAR);
        text(s, Intent.ASK_PRICE, item("spear"));
        s.swapValue = 90_000;
        s.swapLines.add(line(GLOVE, "wg", 1, 0, 0, null));
        s.swapOk = true;
        text(s, Intent.SWAP, Slots.NONE);
        assertEquals(Phase.AGREED, s.phase);
        assertEquals(0, s.terms.total(), "even swap: amount 0");
        assertEquals(Role.SWAP, s.role);
        Session t = sell(Place.NEAR);
        text(t, Intent.ASK_PRICE, item("spear"));
        t.swapValue = 20_000;
        t.swapLines.add(line(GLOVE, "wg", 1, 0, 0, null));
        Act c = sayAct(text(t, Intent.SWAP, Slots.NONE), SayKey.COUNTER);
        assertNotNull(c);
        assertTrue(n(c) > 0, "the bot names the top-up");
    }

    @Test
    void heLaysAnItemTheBuyerBotAddsItIfWantedElseSaysNotWanted() {
        Session s = buy(Place.WINDOW);
        text(s, Intent.NAME_ITEM, item("scroll"), Chan.TRADE);
        s.pending = line(SPEAR, "spear", 1, 1_000, 2_000, null);
        List<Act> a = run(s, Event.item(now, SPEAR, 1, null, "spear"));
        assertEquals(2, s.lines.size());
        assertTrue(said(a, SayKey.NAME_AND_BID));
        Session t = buy(Place.WINDOW);
        text(t, Intent.NAME_ITEM, item("scroll"), Chan.TRADE);
        t.wantedItem = "scroll";
        assertTrue(said(run(t, Event.item(now, SPEAR, 1, null, "spear")), SayKey.NOT_WANTED));
        Session c = buyBare(Place.WINDOW);
        assertTrue(said(run(c, Event.item(now, SCROLL, 1, null, "white scroll")), SayKey.NAME_AND_BID), "contact: his item opens the haggle");
        assertEquals(Phase.HAGGLE, c.phase);
    }

    @Test
    void heLaysMesosKnownSubjectIsAnOfferAndUnknownAsksWhich() {
        Session s = sell(Place.WINDOW);
        text(s, Intent.ASK_PRICE, item("spear"), Chan.TRADE);
        List<Act> a = run(s, Event.mesos(now, 80_000));
        assertTrue(said(a, SayKey.COUNTER) || s.phase == Phase.AGREED, "walked as an OFFER(80k)");
        Session meet = sell(Place.WINDOW);
        text(meet, Intent.ASK_PRICE, item("spear"), Chan.TRADE);
        run(meet, Event.mesos(now, 100_000));
        assertTrue(meet.phase == Phase.SETTLE || meet.phase == Phase.LOCKED, "a placed amount that meets the price is an ACCEPT");
        assertEquals(100_000, meet.terms.total());
        Session unknown = sellBare(Place.WINDOW);
        unknown.onlyLine = null;
        assertTrue(said(run(unknown, Event.mesos(now, 50_000)), SayKey.ASK_WHICH));
    }

    @Test
    void relativeOffersAreFigureedFromTheStandingNumber() {
        Session s = sell(Place.NEAR);
        text(s, Intent.ASK_PRICE, item("spear"));
        List<Act> a = text(s, Intent.OFFER, delta(-30_000));
        assertEquals(70_000, s.walker.hisLast, "10k less than 100k");
        assertNotNull(a);
        Session none = buy(Place.NEAR);
        text(none, Intent.NAME_ITEM, item("scroll"));
        assertTrue(said(text(none, Intent.OFFER, delta(-5_000)), SayKey.ASK_WHICH), "no number to be relative to");
    }

    @Test
    void trustFirstIsRefusedAndASecondTimeEndsIt() {
        Session s = sell(Place.NEAR);
        assertTrue(said(text(s, Intent.TRUST_FIRST, Slots.NONE), SayKey.SCAM_NO));
        assertEquals(List.of("PUSHY"), s.rel);
        assertNotEquals(Phase.FAILED, s.phase);
        text(s, Intent.TRUST_FIRST, Slots.NONE);
        assertEquals(Fail.SCAM, s.failed);
        assertEquals(List.of("PUSHY"), s.rel, "chat alone is no strike");
    }

    private static void assertNotEquals(Object a, Object b) {
        assertFalse(a.equals(b));
    }

    @Test
    void betterSeenEndsABuyerHaggle() {
        Session s = buy(Place.NEAR);
        text(s, Intent.NAME_ITEM, item("scroll"));
        ev(s, Kind.BETTER_SEEN);
        assertEquals(Fail.FOUND_CHEAPER, s.failed);
    }

    @Test
    void giftsAndBegging() {
        Session s = sell(Place.NEAR);
        s.giftOk = true;
        s.pending = line(SPEAR, "spear", 1, 0, 0, null);
        text(s, Intent.ASK_GIFT, Slots.NONE);
        assertEquals(Role.GIVER, s.role);
        assertEquals(Phase.AGREED, s.phase);
        assertEquals(0, s.terms.total());
        Session b = sell(Place.NEAR);
        assertTrue(said(text(b, Intent.ASK_GIFT, Slots.NONE), SayKey.BEG_NO));
        for (int i = 0; i < 3; i++) {
            text(b, Intent.BEG_MESOS, Slots.NONE);
        }
        assertTrue(b.rel.contains("BEG"), "three asks: a relation event");
    }

    @Test
    void chitchatThanksAndUnclear() {
        Session s = sell(Place.NEAR);
        assertTrue(text(s, Intent.CHITCHAT, Slots.NONE).isEmpty());
        assertNotNull(s.note);
        assertTrue(said(text(s, Intent.UNCLEAR, Slots.NONE), SayKey.UNCLEAR));
        assertFalse(said(text(s, Intent.UNCLEAR, Slots.NONE), SayKey.UNCLEAR), "once per session");
    }

    @Test
    void whereIsAlwaysMeetHereOnceAndNeverFollows() {
        Session s = sell(Place.APART);
        s.myMap = 910000001;
        s.myCh = 1;
        Act a = sayAct(text(s, Intent.WHERE, Slots.NONE), SayKey.MEET_HERE);
        assertEquals(910000001, a.vars().get("map"));
        assertEquals(1, a.vars().get("ch"));
        assertTrue(text(s, Intent.WHERE, Slots.NONE).isEmpty());
        assertEquals(0, all.stream().filter(x -> x.type() == ActType.WALK).count());
    }

    @Test
    void inviteMeNearInvitesApartSaysMeetHereBusyQueuesAndOnlyOneInvitePer20s() {
        Session near = sell(Place.NEAR);
        assertEquals(1, count(text(near, Intent.INVITE_ME, Slots.NONE), ActType.INVITE));
        now += 5_000;
        assertEquals(0, count(text(near, Intent.INVITE_ME, Slots.NONE), ActType.INVITE), "one invite per 20 s");
        now += 20_000;
        near.place = Place.NEAR;
        assertEquals(1, count(text(near, Intent.INVITE_ME, Slots.NONE), ActType.INVITE));
        Session apart = sell(Place.APART);
        assertTrue(said(text(apart, Intent.INVITE_ME, Slots.NONE), SayKey.MEET_HERE));
        Session busy = sell(Place.NEAR);
        busy.queueOf = 9;
        assertTrue(said(text(busy, Intent.INVITE_ME, Slots.NONE), SayKey.QUEUE));
        Session his = sell(Place.NEAR);
        his.hisInvite = true;
        List<Act> acc = text(his, Intent.INVITE_ME, Slots.NONE);
        assertEquals(Boolean.TRUE, acc.get(0).vars().get("accept"), "his pending invite is accepted");
    }

    @Test
    void anInviteInIsAcceptedUnlessBusy() {
        Session s = sell(Place.NEAR);
        List<Act> a = ev(s, Kind.INVITE_IN);
        assertEquals(1, count(a, ActType.INVITE));
        assertEquals(Place.INVITED, s.place);
    }

    @Test
    void cancelSaysByeAndLeavesTheWindow() {
        Session s = sell(Place.WINDOW);
        text(s, Intent.ASK_PRICE, item("spear"), Chan.TRADE);
        List<Act> a = text(s, Intent.CANCEL, Slots.NONE, Chan.TRADE);
        assertTrue(said(a, SayKey.K_BYE));
        assertEquals(1, count(a, ActType.LEAVE));
        assertEquals(Fail.CANCEL, s.failed);
    }

    @Test
    void idleTimersPingThenEndTheSessionAndWaitStretchesThem() {
        Session s = sell(Place.NEAR);
        text(s, Intent.ASK_PRICE, item("spear"));
        assertFalse(said(tick(s, 44_000), SayKey.IDLE_PING));
        assertTrue(said(tick(s, 2_000), SayKey.IDLE_PING));
        assertTrue(said(tick(s, 30_000), SayKey.BYE_IDLE));
        assertEquals(Phase.FAILED, s.phase);
        Session w = sell(Place.NEAR);
        text(w, Intent.ASK_PRICE, item("spear"));
        text(w, Intent.WAIT, Slots.NONE);
        assertFalse(said(tick(w, 100_000), SayKey.BYE_IDLE), "x3 after a WAIT");
        assertEquals(Phase.HAGGLE, w.phase);
    }

    // ---- AGREED ----

    @Test
    void agreedEnterRunsPreflightAndSaysWhyItFailed() {
        Session sold = sell(Place.NEAR);
        text(sold, Intent.ASK_PRICE, item("spear"));
        sold.itemGone = true;
        assertTrue(said(text(sold, Intent.ACCEPT, Slots.NONE), SayKey.SOLD_ALREADY));
        assertEquals(Fail.SOLD, sold.failed);
        Session broke = buy(Place.NEAR);
        text(broke, Intent.NAME_ITEM, item("scroll"));
        broke.botMesos = 10;
        assertTrue(said(text(broke, Intent.ACCEPT, Slots.NONE), SayKey.BROKE));
        assertEquals(Fail.BROKE, broke.failed);
        Session cap = sell(Place.NEAR);
        text(cap, Intent.ASK_PRICE, item("spear"));
        cap.lvRoom = 50_000;
        assertTrue(said(text(cap, Intent.ACCEPT, Slots.NONE), SayKey.CAP_LV15));
        assertEquals(Phase.HAGGLE, cap.phase, "a cap is explained and the haggle goes on");
        Session bag = buy(Place.NEAR);
        text(bag, Intent.NAME_ITEM, item("scroll"));
        bag.bagFull = true;
        bag.fitQty = 0;
        assertTrue(said(text(bag, Intent.ACCEPT, Slots.NONE), SayKey.INV_FULL_ME));
        assertEquals(Fail.BAG_FULL, bag.failed);
    }

    @Test
    void aBuyersBidIsCappedByWhatItCanPayAndTheLv15Room() {
        Session s = buy(Place.NEAR);
        s.botMesos = 40_000;
        s.reserve = 10_000;
        text(s, Intent.NAME_ITEM, item("scroll"));
        assertEquals(30_000, s.walker.limit, "H2: mesos minus the reserve");
        Session odd = buy(Place.NEAR);
        odd.botMesos = 51_787;
        odd.reserve = 10_000;
        text(odd, Intent.NAME_ITEM, item("scroll"));
        assertEquals(41_000, odd.walker.limit, "all he has is said as a player writes it, 41k not 41787");
        Session lv = buy(Place.NEAR);
        lv.lvRoom = 45_000;
        text(lv, Intent.NAME_ITEM, item("scroll"));
        assertEquals(45_000, lv.walker.limit);
    }

    @Test
    void agreedNearInvitesApartSaysWhereAndAWindowGoesStraightToSettle() {
        Session near = sell(Place.NEAR);
        agreeOnSale(near, 100_000);
        assertEquals(Place.INVITED, near.place);
        Session apart = sell(Place.APART);
        List<Act> a = new ArrayList<>(text(apart, Intent.ASK_PRICE, item("spear")));
        a.addAll(text(apart, Intent.OFFER, offer(100_000)));
        assertTrue(said(a, SayKey.MEET_HERE));
        assertEquals(Phase.AGREED, apart.phase);
        Session win = sell(Place.WINDOW);
        text(win, Intent.ASK_PRICE, item("spear"), Chan.TRADE);
        text(win, Intent.OFFER, offer(100_000), Chan.TRADE);
        assertEquals(Phase.SETTLE, win.phase);
    }

    @Test
    void agreedOffersBetterAreRestatedWorseAreHeldAndTheSecondEndsItAsFlake() {
        Session s = sell(Place.APART);
        agreeOnSale(s, 100_000);
        assertTrue(said(text(s, Intent.OFFER, offer(120_000)), SayKey.ACCEPT_AGAIN));
        assertEquals(100_000, s.terms.total(), "I2");
        assertTrue(said(text(s, Intent.OFFER, offer(70_000)), SayKey.MY_NUMBER));
        assertEquals(Phase.AGREED, s.phase);
        text(s, Intent.OFFER, offer(60_000));
        assertEquals(Fail.FLAKE, s.failed);
        assertTrue(s.rel.contains("FLAKE"));
    }

    @Test
    void okAfterAgreeReRunsTheEnterActPriceAndShowRestateOnce() {
        Session s = sell(Place.NEAR);
        agreeOnSale(s, 100_000);
        now += 25_000;
        s.place = Place.NEAR;
        assertEquals(1, count(text(s, Intent.ACCEPT, Slots.NONE), ActType.INVITE));
        assertTrue(said(text(s, Intent.ASK_PRICE, Slots.NONE), SayKey.ACCEPT_AGAIN));
        assertTrue(text(s, Intent.ASK_SHOW, Slots.NONE).isEmpty(), "then silence");
    }

    @Test
    void anInviteTimesOutAfter20sAndOnlyOneMoreFollowsHisNextLine() {
        Session s = sell(Place.NEAR);
        agreeOnSale(s, 100_000);
        assertEquals(1, s.invites);
        tick(s, 20_000);
        assertEquals(Place.NEAR, s.place, "timed out");
        assertEquals(1, count(text(s, Intent.ACCEPT, Slots.NONE), ActType.INVITE), "one more after his next line");
        tick(s, 20_000);
        s.reEntered = false;
        assertEquals(0, count(text(s, Intent.ACCEPT, Slots.NONE), ActType.INVITE), "never a third");
    }

    @Test
    void agreedHoldsFiveMinutesThenFailsAsNoShow() {
        Session s = sell(Place.APART);
        agreeOnSale(s, 100_000);
        tick(s, 299_000);
        assertEquals(Phase.AGREED, s.phase);
        tick(s, 2_000);
        assertEquals(Fail.NO_SHOW, s.failed);
    }

    @Test
    void heLeavesTheMapAfterAgreeingTheMeetingRuleAndFiveMinutes() {
        Session s = sell(Place.NEAR);
        agreeOnSale(s, 100_000);
        List<Act> a = ev(s, Kind.HE_LEFT_MAP);
        assertEquals(Place.APART, s.place);
        assertTrue(said(a, SayKey.MEET_HERE));
        now += 25_000;
        List<Act> back = ev(s, Kind.HE_ARRIVED);
        assertEquals(Place.INVITED, s.place);
        assertEquals(1, count(back, ActType.INVITE), "resumes on HE_ARRIVED");
        Session early = sell(Place.NEAR);
        text(early, Intent.ASK_PRICE, item("spear"));
        ev(early, Kind.HE_LEFT_MAP);
        assertEquals(Phase.HAGGLE, early.phase, "before AGREED: parked, no chase");
        ev(early, Kind.HE_LOGGED_OUT);
        assertEquals(Fail.GONE, early.failed);
    }

    // ---- SETTLE (5.2) ----

    private Session settleSale() {
        Session s = sell(Place.WINDOW);
        text(s, Intent.ASK_PRICE, item("spear"), Chan.TRADE);
        text(s, Intent.OFFER, offer(100_000), Chan.TRADE);
        assertEquals(Phase.SETTLE, s.phase);
        return s;
    }

    private Session settleBuy() {
        Session s = buy(Place.WINDOW);
        s.windowLine.statSig = "clean";
        text(s, Intent.NAME_ITEM, item("scroll"), Chan.TRADE);
        text(s, Intent.OFFER, offer(25_000), Chan.TRADE);
        assertEquals(Phase.SETTLE, s.phase);
        assertEquals(25_000, s.terms.total());
        return s;
    }

    @Test
    void sellerPlacesFirstChecksHisMesosNudgesShortAndConfirmsOnlyFromAPassedVerify() {
        Session s = settleSale();
        assertEquals(1, s.myPlaced.size(), "my item is in the window (placed at the show)");
        List<Act> a = run(s, Event.mesos(now, 9_000));
        Act short_ = sayAct(a, SayKey.SHORT_MESOS);
        assertEquals(9_000L, ((Number) short_.vars().get("put")).longValue());
        assertEquals(BotTrade.roundUp(91_000), ((Number) short_.vars().get("need")).longValue(), "what is missing, not the total");
        assertTrue(run(s, Event.mesos(now, 9_000)).stream().noneMatch(x -> x.key() == SayKey.SHORT_MESOS), "once per distinct amount");
        List<Act> pressed = ev(s, Kind.HE_CONFIRMED);
        assertEquals(0, count(pressed, ActType.CONFIRM), "I10: never confirms short, even when he did");
        run(s, Event.mesos(now, 100_000));
        List<Act> t = tick(s, 2_000);
        assertEquals(1, all.stream().filter(x -> x.type() == ActType.CONFIRM).count(), "confirmed once, only when his mesos were in");
        assertEquals(Phase.LOCKED, s.phase);
        assertNotNull(s.windowSig);
    }

    @Test
    void buyerPutsTheMesosInOnceHisItemVerifiesThenConfirmsWithinThreeSteps() {
        Session s = settleBuy();
        List<Act> none = tick(s, 1_000);
        assertEquals(0, count(none, ActType.PUT_MESOS), "his item is not in yet");
        List<Act> a = new ArrayList<>(run(s, Event.item(now, SCROLL, 1, "clean", "white scroll")));
        a.addAll(tick(s, 2_000));
        assertEquals(1, count(a, ActType.PUT_MESOS));
        assertEquals(25_000, a.stream().filter(x -> x.type() == ActType.PUT_MESOS).findFirst().get().mesos());
        assertEquals(0, count(tick(s, 2_000), ActType.PUT_MESOS), "exactly once");
        assertEquals(Phase.LOCKED, s.phase, "I4: confirmed one step after the mesos");
        assertTrue(all.stream().anyMatch(x -> x.type() == ActType.CONFIRM));
    }

    @Test
    void theMesosAreInWithinSixSecondsOfAnOkWithHisItemAlreadyInTheWindow() {
        Session s = buyBare(Place.WINDOW);
        run(s, Event.item(now, SCROLL, 1, null, "white scroll"));
        assertEquals(Phase.HAGGLE, s.phase);
        text(s, Intent.OFFER, offer(25_000), Chan.TRADE);
        text(s, Intent.ACCEPT, Slots.NONE, Chan.TRADE);
        long start = now;
        List<Act> got = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            got.addAll(tick(s, 1_000));
        }
        assertTrue(all.stream().anyMatch(x -> x.type() == ActType.PUT_MESOS), "I4 within 6 s of " + start);
    }

    @Test
    void aDeadlockInMesosFirstIsBrokenAtTwentySecondsUnlessHeIsAKnownScammerOrWary() {
        Session s = settleBuy();
        tick(s, 19_000);
        assertEquals(0, all.stream().filter(x -> x.type() == ActType.PUT_MESOS).count());
        List<Act> a = tick(s, 2_000);
        assertEquals(1, count(a, ActType.PUT_MESOS), "mesos first at 20 s");
        assertTrue(said(a, SayKey.MESOS_IN));
        assertEquals(0, all.stream().filter(x -> x.type() == ActType.CONFIRM).count(), "still verifies before it confirms");
        Session w = settleBuy();
        w.wary = true;
        List<Act> b = tick(w, 21_000);
        assertEquals(0, count(b, ActType.PUT_MESOS), "wary: no deadlock breaker");
        assertTrue(said(b, SayKey.PUT_ITEM_PLS));
    }

    @Test
    void nudgesAtTwentyAndFortyFiveSecondsThenLeavesAtNinetyWithAStrike() {
        Session s = settleBuy();
        s.wary = true;
        assertEquals(1, tick(s, 21_000).stream().filter(x -> x.key() == SayKey.PUT_ITEM_PLS).count());
        assertEquals(1, tick(s, 25_000).stream().filter(x -> x.key() == SayKey.PUT_ITEM_PLS).count(), "the second nudge");
        List<Act> leave = tick(s, 50_000);
        assertEquals(1, count(leave, ActType.LEAVE));
        assertEquals(Phase.AGREED, s.phase);
        assertEquals(1, s.strikes);
        assertEquals(25_000, s.terms.total(), "terms kept");
    }

    @Test
    void aDifferentItemAfterTheAgreementIsWrongItemThirtySecondsThenFailedWithAScamStrike() {
        Session s = settleBuy();
        List<Act> a = run(s, Event.item(now, SCROLL, 1, "dirty", "white scroll"));
        assertTrue(said(a, SayKey.WRONG_ITEM));
        assertEquals(0, count(tick(s, 2_000), ActType.PUT_MESOS), "no mesos move");
        assertEquals(Phase.SETTLE, s.phase);
        tick(s, 29_000);
        assertEquals(Fail.WRONG_ITEM, s.failed);
        assertTrue(s.rel.contains("SCAM"));
        assertTrue(s.scamStrike);
        Session id = settleBuy();
        assertTrue(said(run(id, Event.item(now, GLOVE, 1, null, "work gloves")), SayKey.WRONG_ITEM), "another id in place of the priced one");
    }

    @Test
    void aShorterStackIsANudgeWithNoStrikeAndTheRightOneStillWorks() {
        Session s = buy(Place.WINDOW);
        s.windowLine.qty = 15;
        s.windowLine.unitOpen = 2_000;
        s.windowLine.unitLimit = 4_000;
        text(s, Intent.NAME_ITEM, item("scroll"), Chan.TRADE);
        text(s, Intent.OFFER, offer(30_000), Chan.TRADE);
        assertEquals(Phase.SETTLE, s.phase);
        List<Act> a = run(s, Event.item(now, SCROLL, 10, null, "white scroll"));
        Act sq = sayAct(a, SayKey.SHORT_QTY);
        assertNotNull(sq);
        assertEquals(10, sq.vars().get("have"));
        assertEquals(15, sq.vars().get("need"));
        tick(s, 40_000);
        assertEquals(Phase.SETTLE, s.phase, "no FAILED");
        assertFalse(s.rel.contains("SCAM"));
        assertEquals(0, s.strikes);
        run(s, Event.item(now, SCROLL, 5, null, "white scroll"));
        tick(s, 2_000);
        assertTrue(all.stream().anyMatch(x -> x.type() == ActType.PUT_MESOS), "10 and 5 make the 15 agreed");
    }

    @Test
    void overPutIsSaidAndNotConfirmedSmallerExtrasAreGifts() {
        Session s = settleSale();
        List<Act> a = run(s, Event.mesos(now, 290_000));
        assertTrue(said(a, SayKey.OVERPUT), "mesos at 2x the terms or more");
        assertEquals(0, count(tick(s, 4_000), ActType.CONFIRM));
        assertTrue(s.over);
        Session gift = settleSale();
        run(gift, Event.mesos(now, 110_000));
        tick(gift, 2_000);
        assertEquals(Phase.LOCKED, gift.phase, "a small extra is a gift");
        Session items = settleBuy();
        assertTrue(said(run(items, Event.item(now, SCROLL, 3, "clean", "white scroll")), SayKey.NAME_AND_BID), "items above the terms: one new total for all");
        assertEquals(Phase.HAGGLE, items.phase);
        assertEquals(3, items.lines.get(0).qty);
    }

    /** "where is the money" in the window is never left unanswered: the put, else what holds it. */
    @Test
    void askPayInTheWindowGetsThePutOrTheBlocker() {
        Session none = settleBuy();
        List<Act> a = text(none, Intent.ASK_PAY, Slots.NONE, Chan.TRADE);
        assertTrue(said(a, SayKey.PUT_ITEM_PLS), "his item is not in yet: he hears that");
        Session paid = settleBuy();
        run(paid, Event.item(now, SCROLL, 1, "clean", "white scroll"));
        tick(paid, 2_000);
        assertTrue(all.stream().anyMatch(x -> x.type() == ActType.PUT_MESOS), "the mesos went in");
        tick(paid, 100);
        List<Act> b = text(paid, Intent.ASK_PAY, Slots.NONE, Chan.TRADE);
        assertTrue(!b.isEmpty(), "never silence");
    }

    /** No settle outlives three of his lines with nothing done: the third gets where it stands. */
    @Test
    void threeUnansweredLinesInSettleGetAnAnswer() {
        Session s = settleBuy();
        assertTrue(text(s, Intent.CHITCHAT, Slots.NONE, Chan.TRADE).isEmpty());
        assertTrue(text(s, Intent.CHITCHAT, Slots.NONE, Chan.TRADE).isEmpty());
        assertTrue(said(text(s, Intent.CHITCHAT, Slots.NONE, Chan.TRADE), SayKey.PUT_ITEM_PLS));
    }

    /** TheTaco: he lays a second stack of the deal's item; the bot prices both, and on ok puts the mesos in. */
    @Test
    void aSecondStackOfTheDealItemIsPricedInAndPaidOnAccept() {
        Session s = buy(Place.WINDOW);
        text(s, Intent.NAME_ITEM, item("scroll"), Chan.TRADE);
        run(s, Event.item(now, SCROLL, 1, null, "white scroll"));
        assertEquals(Phase.HAGGLE, s.phase);
        assertTrue(said(run(s, Event.item(now, SCROLL, 1, null, "white scroll")), SayKey.NAME_AND_BID), "the second stack gets one new total");
        assertEquals(2, s.lines.get(0).qty);
        text(s, Intent.ACCEPT, Slots.NONE);
        assertEquals(Phase.SETTLE, s.phase);
        tick(s, 2_000);
        assertTrue(all.stream().anyMatch(x -> x.type() == ActType.PUT_MESOS), "pays for both");
        assertFalse(said(all, SayKey.OVERPUT), "never a typo line for his items");
    }

    @Test
    void changeItemOnTheOtherOneKeepsThePriceAndTheNewItemReplacesTheOld() {
        Session s = settleSale();
        s.pending = line(OTHER_GLOVE, "brown wg", 1, 50_000, 30_000, null);
        List<Act> a = text(s, Intent.DROP_ITEM, Slots.NONE, Chan.TRADE);
        assertEquals(1, count(a, ActType.CHANGE_ITEM));
        assertEquals(100_000, s.terms.total());
        assertEquals(OTHER_GLOVE, s.terms.lines().get(0).itemId);
        assertEquals(Phase.AGREED, s.phase);
        assertEquals(0, s.strikes, "no strike on either side");
        assertEquals(0, count(ev(s, Kind.WINDOW_CLOSED), ActType.LEAVE), "the close that follows our own leave is not his");
        assertEquals(0, s.strikes);
    }

    @Test
    void anOverPutIsFixedByTheSameAct() {
        Session s = settleSale();
        run(s, Event.mesos(now, 290_000));
        List<Act> a = text(s, Intent.DROP_ITEM, Slots.NONE, Chan.TRADE);
        assertEquals(1, count(a, ActType.CHANGE_ITEM));
        assertEquals(100_000, s.terms.total());
    }

    @Test
    void okInTheSettleRunsTheRuleNowAndNudgesWhatIsMissing() {
        Session s = settleBuy();
        List<Act> a = text(s, Intent.ACCEPT, Slots.NONE, Chan.TRADE);
        assertTrue(said(a, SayKey.PUT_ITEM_PLS));
        assertTrue(said(text(s, Intent.ASK_PRICE, Slots.NONE, Chan.TRADE), SayKey.ACCEPT_AGAIN));
    }

    // ---- LOCKED / DONE ----

    private Session lockedSale() {
        Session s = settleSale();
        run(s, Event.mesos(now, 100_000));
        tick(s, 2_000);
        assertEquals(Phase.LOCKED, s.phase);
        return s;
    }

    @Test
    void lockedIgnoresWhatHeAddsNudgesConfirmAt30sAndLeavesAt75s() {
        Session s = lockedSale();
        assertTrue(run(s, Event.mesos(now, 120_000)).isEmpty());
        assertTrue(run(s, Event.item(now, GLOVE, 1, null, "wg")).isEmpty());
        assertEquals(Phase.LOCKED, s.phase);
        assertTrue(said(text(s, Intent.ACCEPT, Slots.NONE, Chan.TRADE), SayKey.CONFIRM_PLS));
        Session t = lockedSale();
        assertFalse(said(tick(t, 26_000), SayKey.CONFIRM_PLS));
        assertTrue(said(tick(t, 5_000), SayKey.CONFIRM_PLS));
        assertEquals(1, count(tick(t, 50_000), ActType.LEAVE));
        assertEquals(Phase.AGREED, t.phase);
        assertEquals(1, t.strikes);
    }

    @Test
    void tradeDoneEndsItThanksAndRecordsAFairDeal() {
        Session s = lockedSale();
        List<Act> a = ev(s, Kind.TRADE_DONE);
        assertTrue(said(a, SayKey.THANKS_DONE));
        assertEquals(Phase.DONE, s.phase);
        assertEquals(List.of("FAIR_DEAL"), s.rel);
        assertTrue(ev(s, Kind.TICK).isEmpty());
    }

    @Test
    void aFreeGiftHeConfirmsIsTakenWithThanks() {
        Session s = new Session(1, 2);
        s.role = Role.SELLER;
        s.place = Place.WINDOW;
        run(s, Event.item(now, GLOVE, 1, null, "wg"));
        assertEquals(Phase.CONTACT, s.phase);
        List<Act> a = ev(s, Kind.HE_CONFIRMED);
        assertEquals(1, count(a, ActType.CONFIRM));
        assertTrue(said(a, SayKey.GIFT_THANKS));
        ev(s, Kind.TRADE_DONE);
        assertEquals(List.of("GIFT_FROM_HIM"), s.rel);
    }

    // ---- window closes and world events ----

    @Test
    void aManualCloseIsAStrikeThreeAreAFlakeAndTheTermsAreHeld() {
        Session s = settleSale();
        List<Act> a = run(s, Event.windowClosed(now, Cause.MANUAL));
        assertEquals(Phase.AGREED, s.phase);
        assertEquals(1, s.strikes);
        assertEquals(100_000, s.terms.total());
        assertTrue(said(tick(s, 5_000), SayKey.STILL_WANT), "STILL_WANT after 5 s");
        assertNotNull(a);
        for (int i = 0; i < 2; i++) {
            s.place = Place.WINDOW;
            s.phase = Phase.SETTLE;
            run(s, Event.windowClosed(now, Cause.MANUAL));
        }
        assertEquals(Fail.FLAKE, s.failed);
        assertTrue(s.rel.contains("FLAKE"));
    }

    @Test
    void dcCcAndMapClosesAreNoStrikeAndResumeOnArrival() {
        for (Cause c : new Cause[]{Cause.DC, Cause.CC, Cause.MAP}) {
            Session s = settleSale();
            run(s, Event.windowClosed(now, c));
            assertEquals(0, s.strikes, c.name());
            assertEquals(Phase.AGREED, s.phase);
            assertEquals(Place.APART, s.place);
            tick(s, 100_000);
            assertEquals(Phase.AGREED, s.phase, c + " held");
            ev(s, Kind.HE_ARRIVED);
            tick(s, 30_000);
            assertEquals(Phase.AGREED, s.phase, c + " resumed with a fresh hold");
        }
    }

    @Test
    void aServerCancelSaysTheBagIsFullAndHoldsTheTerms() {
        Session s = settleSale();
        List<Act> a = run(s, Event.windowClosed(now, Cause.SERVER));
        assertTrue(said(a, SayKey.INV_FULL_YOU));
        assertEquals(0, s.strikes);
        assertEquals(Phase.AGREED, s.phase);
    }

    @Test
    void aWindowClosedBeforeAgreeKeepsTheSessionAndFallsBackToHisLastChannel() {
        Session s = sell(Place.WINDOW);
        text(s, Intent.ASK_PRICE, item("spear"), Chan.WHISPER);
        text(s, Intent.ASK_SHOW, Slots.NONE, Chan.TRADE);
        run(s, Event.windowClosed(now, Cause.MANUAL));
        assertEquals(Phase.HAGGLE, s.phase);
        assertEquals(Chan.WHISPER, s.chan);
        assertEquals(0, s.strikes);
    }

    @Test
    void mobsMoveTheDealToASafeSpotWithTheTermsUntouched() {
        Session s = settleSale();
        List<Act> a = ev(s, Kind.MOB_NEAR);
        assertTrue(said(a, SayKey.SAFE_MOVE));
        assertEquals(1, count(a, ActType.LEAVE));
        assertEquals(Phase.AGREED, s.phase);
        assertEquals(100_000, s.terms.total());
        assertEquals(1, count(tick(s, 2_000), ActType.INVITE), "one re-invite");
        assertEquals(0, count(tick(s, 2_000), ActType.INVITE));
    }

    @Test
    void soldMoneyAndBagEvents() {
        Session sold = sell(Place.NEAR);
        text(sold, Intent.ASK_PRICE, item("spear"));
        assertTrue(said(ev(sold, Kind.ITEM_GONE), SayKey.SOLD_ALREADY));
        assertEquals(Fail.SOLD, sold.failed);
        Session b = buy(Place.NEAR);
        text(b, Intent.NAME_ITEM, item("scroll"));
        ev(b, Kind.MESOS_SHORT);
        assertEquals(Fail.BROKE, b.failed);
    }

    @Test
    void theChannelFollowsHisLastLineAndAWindowIsTradeChat() {
        Session s = sell(Place.NEAR);
        Act a = sayAct(text(s, Intent.ASK_PRICE, item("spear"), Chan.WHISPER), SayKey.QUOTE);
        assertEquals(Chan.WHISPER, a.chan());
        Session w = sell(Place.WINDOW);
        text(w, Intent.ASK_PRICE, item("spear"), Chan.MAP);
        w.windowLine = null;
        List<Act> idle = tick(w, 46_000);
        assertEquals(Chan.TRADE, sayAct(idle, SayKey.IDLE_PING).chan(), "bot-started: the window");
    }

    @Test
    void invariantsHoldOverAScriptedHaggle() {
        Session s = sell(Place.NEAR);
        Terms frozen = null;
        text(s, Intent.ASK_PRICE, item("spear"));
        long last = s.walker.mine;
        for (long a : new long[]{20_000, 30_000, 45_000, 50_000}) {
            text(s, Intent.OFFER, offer(a));
            assertTrue(s.walker.mine <= last, "I3 monotone");
            assertTrue(s.walker.mine >= 60_000, "I3 limit");
            last = s.walker.mine;
            if (s.phase == Phase.AGREED) {
                frozen = s.terms;
                break;
            }
        }
        if (s.phase != Phase.AGREED) {
            text(s, Intent.ACCEPT, Slots.NONE);
            frozen = s.terms;
        }
        assertNotNull(frozen);
        text(s, Intent.OFFER, offer(500_000));
        text(s, Intent.ADD_ITEM, item("x"));
        assertEquals(frozen, s.terms, "I2");
        assertNull(s.failed);
        for (SayKey k : SayKey.values()) {
            assertTrue(k == SayKey.COUNTER || s.said.getOrDefault(k, 0) <= 2, "I6: " + k);
        }
    }
    /** live NPE: he put two of the scroll before any haggle began (no walker yet); the bot prices the bigger stack, no crash */
    @Test
    void aSecondStackBeforeTheHaggleQuotesInsteadOfCrashing() {
        Session s = buy(Place.WINDOW);
        List<Act> a = run(s, Event.item(now, SCROLL, 2, null, "white scroll"));
        assertEquals(2, s.lines.get(0).qty);
        assertTrue(count(a, ActType.SAY) > 0, "he names a price for both");
    }

    /** his own offer: the window opens with the pitch in it, and "what do you need?" gets it again, never the empty-window ask */
    @Test
    void aTradeTheBotOpenedPitchesItsItemAtOnceAndRestatesItWhenAsked() {
        Session s = sell(Place.INVITED);
        s.origin = BotDealFsm.Origin.BOT;
        s.onlyLine = null;
        List<Act> open = ev(s, Kind.WINDOW_OPEN);
        assertTrue(said(open, SayKey.LIST) && said(open, SayKey.QUOTE), "item and price on the way in");
        assertEquals(1, count(open, ActType.PUT_ITEM));
        Slots needs = new Slots(null, 0, false, 0, false, false, false, false, 0, BotOrders.Side.SELL, null);
        List<Act> again = text(s, Intent.ASK_WHAT, needs, Chan.TRADE);
        assertTrue(said(again, SayKey.MY_NUMBER) && said(again, SayKey.LIST), "the same offer again");
        assertFalse(said(again, SayKey.ASK_WHAT));
        assertTrue(said(text(s, Intent.UNCLEAR, Slots.NONE, Chan.TRADE), SayKey.MY_NUMBER), "'you traded me' / '?'");
        assertFalse(said(tick(s, BotDealFsm.ASK_WHAT_MS), SayKey.ASK_WHAT), "no 'buying or selling' in his own offer");
    }
}
