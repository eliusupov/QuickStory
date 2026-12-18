package server.bot.shop;

import server.bot.BotClock;
import server.bot.BotTalk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The deal state machine: types and a pure step(session, event) -> acts. No Character, no IO; the driver (BotDeal) turns acts into packets. */
public final class BotDealFsm {
    public enum Phase { CONTACT, HAGGLE, AGREED, SETTLE, LOCKED, DONE, FAILED }

    /** Where the two stand: other map or channel / same map / invite out / full trade window / inside a stall. */
    public enum Place { APART, NEAR, INVITED, WINDOW, SHOP }

    public enum Role { SELLER, BUYER, SWAP, GIVER, RECEIVER }

    public enum Origin { AD_HIS, AD_MINE, WALK_UP, WHISPER, MAP, SHOP, BOT }

    public enum Intent {
        NAME_ITEM, ASK_PRICE, WANT_OFFERS, OFFER, ACCEPT, REJECT, ASK_SHOW, ASK_WHAT, ADD_ITEM, DROP_ITEM, SET_QTY, SWAP, ASK_GIFT, BEG_MESOS,
        TRUST_FIRST, INVITE_ME, WHERE, WAIT, CANCEL, THANKS, CHITCHAT, UNCLEAR,
        /** "what stats" / "slots left" / "lvl?" (spec = what), "chaos'd?" / "what % did u use" (a fact the bot does not keep), "any more?", "its 7 slot clean" (spec = the claim). */
        ASK_STATS, ASK_FACT, ASK_MORE, CLAIM,
        /** "come buy it at my shop" (spec = the place he said), "where is the money". Read only: the machine has no move for them yet. */
        COME_SHOP, ASK_PAY
    }

    public enum SayKey {
        ASK_WHAT, ASK_WHICH, LIST, QUOTE, NAME_AND_BID, COUNTER, FINAL, HOLD, ACCEPT, ACCEPT_AGAIN, DECLINE_PRICE, NOT_WANTED, NOT_HAVE, CANT_TRADE_THAT,
        DESCRIBE, IN_WINDOW, PUT_ITEM_PLS, MESOS_IN, SHORT_MESOS, WRONG_ITEM, CONFIRM_PLS, SOLD_ALREADY, INV_FULL_ME, INV_FULL_YOU, BROKE, CANT_HOLD,
        CAP_LV15, TAX_NOTE, BUSY, QUEUE, SAFE_MOVE, MEET_HERE, OMW, CC, SCAM_NO, BEG_NO, GIFT_GIVE, GIFT_THANKS, THANKS_DONE, STILL_WANT, IDLE_PING,
        BYE_IDLE, K, K_BYE, PC_ANSWER, PC_UNSURE, TYPO_CHECK, UNCLEAR, SHOP_FIRM, SHOP_RELIST, SHOP_ASK_LOWER,
        HAVE, SHORT_QTY, IN_SHOP, HELD, UNIQUE_HELD, DUNNO, OVERPUT, ASK_STATS, FOUND_CHEAPER, WORTH_MORE, TYPO_MEAN, ALL_GONE, WRONG_CLAIM,
        /** his number on the table again, every time he asks: never a hold, never silence */
        MY_NUMBER
    }

    public enum Fail { PRICE, SOLD, CANCEL, SCAM, FLAKE, WRONG_ITEM, NO_SHOW, GONE, CAP, BROKE, BAG_FULL, NOT_WANTED, FOUND_CHEAPER, BUSY, LEFT }

    /** Why a window closed; only MANUAL counts as his strike. */
    public enum Cause { MANUAL, DC, CC, MAP, SERVER }

    public enum Kind {
        TEXT,
        INVITE_IN, WINDOW_OPEN, HE_PUT_ITEM, HE_PUT_MESOS, HE_CONFIRMED, WINDOW_CLOSED, TRADE_DONE,
        HE_LEFT_MAP, HE_LOGGED_OUT, HE_ARRIVED, MOB_NEAR, ITEM_GONE, MESOS_SHORT, BAG_FULL, BETTER_SEEN,
        HE_ENTERED, HE_BOUGHT, HE_LEFT_SHOP,
        TICK
    }

    /** spec "any" (Slots.ANY) = any variant serves; null = none said. amount is absolute, delta a signed change to the standing number. */
    public record Slots(String item, int qty, boolean all, long amount, boolean each, boolean net, boolean fin, boolean split, long delta,
                        BotOrders.Side side, String spec) {
        public static final String ANY = "any";
        public static final Slots NONE = new Slots(null, 0, false, 0, false, false, false, false, 0, null, null);
    }

    /**
     * One input. TEXT carries intent, slots and chan; HE_PUT_ITEM carries itemId, qty, sig (stat signature, null = none) and name; HE_PUT_MESOS carries mesos = his total in the window now;
     * WINDOW_CLOSED carries cause; TICK only at (ms).
     */
    public record Event(Kind kind, long at, Intent intent, Slots slots, BotTalk.Chan chan, Cause cause, int itemId, int qty, long mesos, String sig, String name) {
        public Event(Kind kind, long at, Intent intent, Slots slots, BotTalk.Chan chan, Cause cause, int itemId, int qty, long mesos) {
            this(kind, at, intent, slots, chan, cause, itemId, qty, mesos, null, null);
        }

        public static Event text(long at, Intent intent, Slots slots, BotTalk.Chan chan) {
            return new Event(Kind.TEXT, at, intent, slots, chan, null, 0, 0, 0);
        }

        public static Event of(Kind kind, long at) {
            return new Event(kind, at, null, null, null, null, 0, 0, 0);
        }

        public static Event windowClosed(long at, Cause cause) {
            return new Event(Kind.WINDOW_CLOSED, at, null, null, null, cause, 0, 0, 0);
        }

        public static Event item(long at, int itemId, int qty, String sig, String name) {
            return new Event(Kind.HE_PUT_ITEM, at, null, null, null, null, itemId, qty, 0, sig, name);
        }

        public static Event mesos(long at, long total) {
            return new Event(Kind.HE_PUT_MESOS, at, null, null, null, null, 0, 0, total);
        }
    }

    public enum ActType { SAY, PUT_ITEM, PUT_MESOS, CONFIRM, INVITE, WALK, LEAVE, CHANGE_ITEM }

    /** One output. SAY: key, vars and the channel to say it in; PUT_ITEM: line index; PUT_MESOS: mesos; WALK: toward the partner or a map in vars. */
    public record Act(ActType type, SayKey key, Map<String, Object> vars, BotTalk.Chan chan, int line, long mesos) {
        public static Act say(SayKey key, BotTalk.Chan chan, Map<String, Object> vars) {
            return new Act(ActType.SAY, key, vars, chan, 0, 0);
        }

        public static Act of(ActType type) {
            return new Act(type, null, Map.of(), null, 0, 0);
        }
    }

    /** What the real equip instance is, in the words a player says: stats (21 att, 10 avoid), slots (3 slots left, 4 used), scrolled (3 scrolled), level (lv 35, null = unknown); att and slotsLeft for checking a claim. */
    public record Look(String stats, String slots, String scrolled, String level, int att, int slotsLeft, int passed, int used) {
    }

    /** One item of the deal; unit numbers are the frozen bounds. */
    public static final class Line {
        public int itemId;
        public int qty;
        public long unitOpen, unitLimit;
        public String statSig;
        /** The equip instance this line is (null = not an equip or not seen), and what the player claimed it to be ("10 att,7 slots"; null = nothing). */
        public Look look;
        public String claim;
        public String name;
        /** Most that can be had or is wanted (stock when the bot sells, the want when it buys); 0 = no cap. */
        public int have;

        public Line copy() {
            Line l = new Line();
            l.itemId = itemId;
            l.qty = qty;
            l.unitOpen = unitOpen;
            l.unitLimit = unitLimit;
            l.statSig = statSig;
            l.look = look;
            l.claim = claim;
            l.name = name;
            l.have = have;
            return l;
        }
    }

    /** What the driver found when it resolved the item he named. */
    public enum Serve { OK, NOT_WANTED, NOT_HAVE, CANT_TRADE }

    /** The one offer on the table; by = true when the bot made it. */
    public record Standing(boolean byMe, long total, boolean fin) {
    }

    /** Frozen at AGREED. */
    public record Terms(List<Line> lines, long total, boolean botPays) {
    }

    /** All state of one deal between a bot and one partner: every channel, across window closes. */
    public static final class Session {
        public final int bot, partner;
        public Role role;
        public Origin origin;
        public Phase phase = Phase.CONTACT;
        public Place place = Place.APART;
        public Fail failed;
        public BotTalk.Chan chan = BotTalk.Chan.MAP;
        public final List<Line> lines = new ArrayList<>();
        public BotMarket.Haggle bounds;
        public Standing standing;
        public long myLast, hisLast;
        public boolean myFinal, hisFinal;
        public int rounds, strikes;
        public Terms terms;
        public final Map<SayKey, Integer> said = new EnumMap<>(SayKey.class);
        public final Set<String> saidLines = new HashSet<>();
        public long startedAt, lastHeardAt, phaseAt, inviteAt;
        public int queueOf;

        // facts the driver sets before an event (no IO in the machine); the defaults mean "nothing in the way"
        public Serve serve = Serve.OK;
        /** Subject candidates, bounds filled: the live ad, the item in his window, the bot's only sellable item. */
        public Line adLine, windowLine, onlyLine;
        /** The resolved item of an ADD_ITEM / NAME_ITEM change / the gift asked for; pendingIdx the line a DROP_ITEM / SET_QTY means (-1 = the last). */
        public Line pending;
        public int pendingIdx = -1;
        public String altItem, wantedItem, heldBy;
        public long altPrice, swapValue;
        public List<String> menu = List.of();
        public final List<Line> swapLines = new ArrayList<>();
        public boolean swapOk, giftOk, itemGone, bagFull, cantHold, scammer, wary, hisInvite;
        public long botMesos = Long.MAX_VALUE, reserve, lvRoom = Long.MAX_VALUE;
        public int fitQty = -1, myMap, myCh;
        public double concede = BotTrade.Trader.FAIR.concede;
        /** What the item he sells is worth (BotWorth fair and low, for the lines' quantity; 0 = unknown) and whether this bot tells a player who asks under it. */
        public long fair, fairLow;
        public boolean tellsWorth, worthTold;
        public int typoAsked;
        /** The line being answered is a price check, and the market has too little history on the item to be sure of its number. */
        public boolean pc, unsure;
        /** The item as the player named it (null = he named none). */
        public String asked;

        // the walk and what the machine keeps between events
        public BotTrade.Haggler walker;
        public BotTalk.Chan outChan = BotTalk.Chan.MAP;
        public long now, settleAt, windowAt, stepAt, holdUntil, wrongAt, stillWantAt, reservedUntil, hisMesos, myMesos;
        public BotTalk.Chan stillWantChan = BotTalk.Chan.WHISPER;
        public Fail holdFail = Fail.NO_SHOW;
        public double slow = 1;
        public int showCount, invites, refusals, reneges, begs, unanswered;
        public boolean autoInvite, reEntered, nudge1, nudge2, over, declined, lowball, pushy, scamStrike, reserved, preSoft;
        /** "trade me again" said inside the window: he invites once it closes */
        public boolean inviteAsked;
        public final List<Line> hisItems = new ArrayList<>();
        public final Set<Integer> myPlaced = new HashSet<>();
        public boolean hisConfirmed;
        public String windowSig;
        /** Relation events for the driver to write: FAIR_DEAL, GIFT_FROM_HIM, LOWBALL, SCAM, PUSHY, FLAKE, BEG. */
        public final List<String> rel = new ArrayList<>();
        /** Set when the last event changed nothing: "ignored: ...". */
        public String note;

        public Session(int bot, int partner) {
            this.bot = bot;
            this.partner = partner;
        }
    }

    // section 8 timers
    static final long STEP_MS = 2_000, ASK_WHAT_MS = 8_000, IDLE_PING_MS = 45_000, IDLE_END_MS = 75_000, INVITE_MS = 20_000, NUDGE1_MS = 20_000, NUDGE2_MS = 45_000,
            SETTLE_LEAVE_MS = 90_000, LOCK_NUDGE_MS = 30_000, LOCK_LEAVE_MS = 75_000, WRONG_MS = 30_000, STILL_WANT_MS = 5_000, HOLD_MS = 300_000, HOLD_CAP_MS = 900_000, CC_HOLD_MS = 120_000,
            RESERVE_MS = 300_000, SAFE_SETTLE_MS = STEP_MS;
    static final int MAX_STRIKES = 3, BEG_LIMIT = 3, MAX_INVITES = 2;
    /** Mesos at this multiple of the terms (or more) are a typo, not a gift. */
    static final int OVERPUT_X = 2;
    /** Keys whose repeats differ by a number: deduped by (key, vars) instead of counted twice. */
    private static final Set<SayKey> BY_NUMBER = EnumSet.of(SayKey.COUNTER, SayKey.SHORT_MESOS, SayKey.SHORT_QTY, SayKey.OVERPUT, SayKey.WRONG_ITEM, SayKey.DESCRIBE, SayKey.WRONG_CLAIM);

    private enum Bad { OK, MISSING, SHORT, WRONG, OVER }

    private record Check(Bad bad, Line want, int have, String seen) {
        static final Check FINE = new Check(Bad.OK, null, 0, null);
    }

    private BotDealFsm() {
    }

    /** Feeds one event to the session; mutates it and returns what the bot does. Pure: no clock, no IO, no Character. */
    public static List<Act> step(Session s, Event e) {
        List<Act> out = new ArrayList<>();
        s.now = e.at();
        if (s.startedAt == 0) {
            s.startedAt = s.now;
        }
        if (s.lastHeardAt == 0) {
            s.lastHeardAt = s.now;
        }
        if (s.phaseAt == 0) {
            s.phaseAt = s.now;
        }
        s.note = null;
        if (s.phase == Phase.DONE || s.phase == Phase.FAILED) {
            s.note = "ignored: closed";
            return out;
        }
        switch (e.kind()) {
            case TEXT -> text(s, e, out);
            case TICK -> tick(s, out);
            case INVITE_IN -> inviteIn(s, out);
            case WINDOW_OPEN -> windowOpen(s, out);
            case HE_PUT_ITEM -> hePutItem(s, e, out);
            case HE_PUT_MESOS -> hePutMesos(s, e, out);
            case HE_CONFIRMED -> heConfirmed(s, out);
            case WINDOW_CLOSED -> windowClosed(s, e, out);
            case TRADE_DONE -> tradeDone(s, out);
            case HE_LEFT_MAP -> heLeftMap(s, out);
            case HE_LOGGED_OUT -> fail(s, Fail.GONE, out);
            case HE_ARRIVED -> heArrived(s, out);
            case MOB_NEAR -> mobNear(s, out);
            case ITEM_GONE -> itemGone(s, out);
            case MESOS_SHORT -> mesosShort(s, out);
            case BAG_FULL -> bagFull(s, out);
            case BETTER_SEEN -> betterSeen(s, out);
            case HE_ENTERED -> heEntered(s, out);
            case HE_BOUGHT -> s.said.remove(SayKey.SHOP_FIRM);
            case HE_LEFT_SHOP -> {
                s.place = Place.APART;
                go(s, Phase.DONE);
            }
            default -> s.note = "ignored: " + e.kind();
        }
        return out;
    }

    // ---- helpers ----

    private static Map<String, Object> vars(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    /** One line, with the ladder: a key at most twice (the second time nth = 2, a shorter variant), a numbered key once per distinct numbers. */
    private static boolean say(Session s, List<Act> out, SayKey k, BotTalk.Chan ch, Object... kv) {
        Map<String, Object> v = vars(kv);
        int n = s.said.getOrDefault(k, 0);
        if (k != SayKey.MY_NUMBER && (BY_NUMBER.contains(k) ? !s.saidLines.add(k + v.toString()) : n >= 2)) {
            return false;
        }
        s.said.merge(k, 1, Integer::sum);
        v.put("nth", k == SayKey.DESCRIBE || k == SayKey.WRONG_CLAIM ? 1 : n + 1); // each answer is a new fact, not a repeat
        out.add(Act.say(k, ch, v));
        return true;
    }

    private static boolean sayOnce(Session s, List<Act> out, SayKey k, BotTalk.Chan ch, Object... kv) {
        return s.said.getOrDefault(k, 0) == 0 && say(s, out, k, ch, kv);
    }

    /** Where a line the bot starts goes: the window when one is open, else the channel of his last line (never a closed window's). */
    private static BotTalk.Chan bot(Session s) {
        return s.place == Place.WINDOW ? BotTalk.Chan.TRADE : s.chan == BotTalk.Chan.TRADE ? s.outChan : s.chan;
    }

    private static boolean sells(Session s) {
        return s.role == Role.SELLER || s.role == Role.SWAP || s.role == Role.GIVER;
    }

    private static void go(Session s, Phase p) {
        s.phase = p;
        s.phaseAt = s.now;
    }

    /** The driver calls this after every step: an agreed buy sets its mesos aside (less what is already in the window) from AGREED until it ends or falls back. */
    static void budget(Session s) {
        if (s.phase.compareTo(Phase.AGREED) >= 0 && s.phase.compareTo(Phase.LOCKED) <= 0 && s.role == Role.BUYER && s.terms != null && s.terms.botPays()) {
            BotBudget.hold(s.bot, s, s.terms.total() - s.myMesos, BotClock.now() + HOLD_CAP_MS);
        } else {
            BotBudget.release(s.bot, s);
        }
    }

    /** What he keeps back from this deal: the reserve the driver found (holds not counted) plus the holds of his other deals and projects. */
    static long reserve(Session s) {
        return s.reserve + BotBudget.held(s.bot) - BotBudget.held(s.bot, s);
    }

    private static Act leave(String why) {
        return new Act(ActType.LEAVE, null, vars("why", why), null, 0, 0);
    }

    /** What the log says when he closes the window on this failure. */
    private static String because(Session s, Fail f) {
        return switch (f) {
            case SCAM -> "scam check: " + (s.scammer ? "known scammer" : "pushed for trust first");
            case WRONG_ITEM -> "scam check: wrong item left in the window";
            case CANCEL -> "player said cancel";
            case PRICE -> "no deal: price not met";
            case NO_SHOW -> "idle " + (long) (IDLE_END_MS * s.slow / 1000) + "s";
            default -> "deal off: " + f.name().toLowerCase();
        };
    }

    private static void fail(Session s, Fail why, List<Act> out) {
        if (s.place == Place.WINDOW) {
            out.add(leave(because(s, why)));
        }
        s.failed = why;
        s.reserved = false;
        go(s, Phase.FAILED);
    }

    private static void clearWindow(Session s) {
        s.hisItems.clear();
        s.myPlaced.clear();
        s.hisMesos = 0;
        s.myMesos = 0;
        s.hisConfirmed = false;
        s.stepAt = 0;
        s.nudge1 = s.nudge2 = false;
        s.wrongAt = 0;
        s.over = false;
        s.reEntered = false;
    }

    private static List<Line> copies(List<Line> ls) {
        List<Line> c = new ArrayList<>();
        for (Line l : ls) {
            c.add(l.copy());
        }
        return c;
    }

    private static String itemName(Session s) {
        StringBuilder b = new StringBuilder();
        for (Line l : s.lines) {
            b.append(b.length() > 0 ? " + " : "").append(l.name != null ? l.name : "item " + l.itemId);
        }
        return b.toString();
    }

    private static BotTrade.Haggler walker(Session s) {
        return s.walker;
    }

    // ---- text ----

    private static void text(Session s, Event e, List<Act> out) {
        Slots sl = e.slots() == null ? Slots.NONE : e.slots();
        if (e.chan() != null) {
            s.chan = e.chan();
            if (e.chan() != BotTalk.Chan.TRADE) {
                s.outChan = e.chan();
            }
        }
        BotTalk.Chan ch = s.chan;
        s.lastHeardAt = s.now;
        s.pc = sl.side() == BotOrders.Side.PRICE_CHECK;
        Intent raw = e.intent();
        if (raw == Intent.ASK_STATS || raw == Intent.ASK_FACT || raw == Intent.ASK_MORE || raw == Intent.CLAIM) {
            if (s.place != Place.SHOP && !s.scammer && s.queueOf == 0 && s.phase != Phase.CONTACT && !s.lines.isEmpty() && lineTalk(s, raw, sl, ch, out)) {
                return;
            }
            e = Event.text(e.at(), raw == Intent.ASK_MORE ? Intent.ASK_PRICE : raw == Intent.CLAIM ? Intent.CHITCHAT : Intent.ASK_SHOW, sl, e.chan());
        }
        if (s.place == Place.SHOP) {
            shopText(s, e.intent() == null ? Intent.UNCLEAR : e.intent(), sl, out);
            return;
        }
        if (s.phase == Phase.AGREED && s.holdFail == Fail.LEFT) {
            s.holdUntil = s.now + HOLD_MS;
            s.holdFail = Fail.NO_SHOW;
            s.stillWantAt = 0;
            s.reEntered = false;
        }
        if (blocked(s, ch, out)) {
            return;
        }
        Intent in = e.intent() == null ? Intent.UNCLEAR : e.intent();
        if (offering(s) && s.hisLast == 0 && s.hisItems.isEmpty()
                && (in == Intent.ASK_WHAT || in == Intent.CHITCHAT || in == Intent.UNCLEAR || in == Intent.INVITE_ME && s.place == Place.WINDOW)) {
            pitch(s, ch, out);
            return;
        }
        switch (in) {
            case CANCEL -> {
                sayOnce(s, out, SayKey.K_BYE, ch);
                fail(s, Fail.CANCEL, out);
            }
            case TRUST_FIRST -> trustFirst(s, sl, ch, out);
            case ASK_GIFT -> askGift(s, ch, out);
            case BEG_MESOS -> {
                say(s, out, SayKey.BEG_NO, ch);
                if (++s.begs == BEG_LIMIT) {
                    s.rel.add("BEG");
                }
            }
            case WAIT -> waitFor(s, ch, out);
            case WHERE -> sayOnce(s, out, SayKey.MEET_HERE, ch, "map", s.myMap, "ch", s.myCh);
            case INVITE_ME -> inviteMe(s, ch, out);
            case UNCLEAR -> sayOnce(s, out, SayKey.UNCLEAR, ch);
            case CHITCHAT, THANKS -> unanswered(s, in, ch, out);
            default -> {
                switch (s.phase) {
                    case CONTACT -> contact(s, e, sl, ch, out);
                    case HAGGLE -> haggle(s, e, sl, ch, out);
                    default -> agreedText(s, e, sl, ch, out);
                }
            }
        }
    }

    /** A scammer or a second player while one is being served: said, nothing else happens. */
    private static boolean blocked(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.scammer) {
            say(s, out, SayKey.SCAM_NO, ch);
            fail(s, Fail.SCAM, out);
            return true;
        }
        if (s.queueOf != 0) {
            sayOnce(s, out, SayKey.QUEUE, ch);
            return true;
        }
        return false;
    }

    private static void trustFirst(Session s, Slots sl, BotTalk.Chan ch, List<Act> out) {
        if (s.phase == Phase.LOCKED) {
            s.note = "ignored: TRUST_FIRST";
            return;
        }
        if (sells(s) && !s.myPlaced.isEmpty() && BotDealIntent.MESOS_FIRST.equals(sl.spec())) { // "u first" to a seller whose item is already in: he means the mesos
            long total = s.terms != null ? s.terms.total() : s.standing != null ? s.standing.total() : 0;
            say(s, out, SayKey.MESOS_IN, ch, "n", total > 0 ? total : null);
            return;
        }
        if (sells(s) && s.place == Place.WINDOW && !s.lines.isEmpty() && BotDealIntent.SHOW_FIRST.equals(sl.spec())) { // in a window nothing moves until both accept: showing first is safe
            if (s.myPlaced.size() < s.lines.size()) {
                placeItems(s, out);
            } else {
                sayOnce(s, out, SayKey.IN_WINDOW, ch);
            }
            return;
        }
        say(s, out, SayKey.SCAM_NO, ch);
        if (s.pushy) {
            fail(s, Fail.SCAM, out);
        } else {
            s.pushy = true;
            s.rel.add("PUSHY");
        }
    }

    private static void askGift(Session s, BotTalk.Chan ch, List<Act> out) {
        if (!s.giftOk || s.pending == null || s.phase.compareTo(Phase.AGREED) >= 0) {
            say(s, out, SayKey.BEG_NO, ch);
            return;
        }
        s.lines.clear();
        s.lines.add(s.pending);
        s.role = Role.GIVER;
        s.terms = new Terms(copies(s.lines), 0, false);
        s.holdUntil = s.now + HOLD_MS;
        go(s, Phase.AGREED);
        say(s, out, SayKey.GIFT_GIVE, ch, "item", itemName(s));
        enter(s, ch, out);
    }

    private static void waitFor(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.slow == 1) {
            s.slow = 3;
            if (s.holdUntil > s.now) {
                s.holdUntil = s.now + 3 * (s.holdUntil - s.now);
            }
        }
        sayOnce(s, out, SayKey.K, ch);
        boolean subject = !s.lines.isEmpty() || s.terms != null;
        if (subject && sells(s) && !s.reserved) {
            s.reserved = true;
            s.reservedUntil = s.now + RESERVE_MS;
        }
    }

    /** The bot opened this trade with an item of his own to sell: he says what it is and the price, and answers a player who asks why he is there with the same. */
    private static boolean offering(Session s) {
        return s.origin == Origin.BOT && sells(s) && !s.lines.isEmpty() && (s.phase == Phase.CONTACT || s.phase == Phase.HAGGLE);
    }

    private static void pitch(Session s, BotTalk.Chan ch, List<Act> out) {
        if (freeze(s, ch, out)) {
            say(s, out, SayKey.LIST, ch, "item", itemName(s));
            price(s, Slots.NONE, ch, out);
        }
    }

    private static void inviteMe(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.place == Place.WINDOW) {
            s.inviteAsked = true;
            sayOnce(s, out, SayKey.K, ch);
        } else if (s.place == Place.SHOP) {
            s.note = "ignored: INVITE_ME";
        } else if (s.place == Place.APART) {
            sayOnce(s, out, SayKey.MEET_HERE, ch, "map", s.myMap, "ch", s.myCh);
        } else if (s.hisInvite) {
            out.add(new Act(ActType.INVITE, null, vars("accept", true), null, 0, 0));
            s.place = Place.INVITED;
            s.inviteAt = s.now;
        } else if (s.inviteAt == 0 || s.now - s.inviteAt >= INVITE_MS) {
            invite(s, out);
        } else {
            s.note = "ignored: invite out";
        }
    }

    private static void invite(Session s, List<Act> out) {
        out.add(Act.of(ActType.WALK));
        out.add(Act.of(ActType.INVITE));
        s.place = Place.INVITED;
        s.inviteAt = s.now;
        s.invites++;
    }

    // ---- CONTACT ----

    private static void contact(Session s, Event e, Slots sl, BotTalk.Chan ch, List<Act> out) {
        Intent in = e.intent();
        if (in == Intent.ASK_WHAT && sl.side() != null) {
            say(s, out, SayKey.LIST, ch, "item", s.menu.isEmpty() ? null : String.join(", ", s.menu));
            return;
        }
        switch (in) {
            case NAME_ITEM, ASK_PRICE, WANT_OFFERS, ASK_SHOW, ASK_WHAT, ACCEPT, OFFER -> {
                if (subject(s, sl.item() != null, ch, out)) {
                    haggle(s, e, sl, ch, out);
                }
            }
            default -> s.note = "ignored: " + in;
        }
    }

    /** Takes the subject (a named one, the live ad, the window item, the only sellable one) and freezes the bounds; false = said why not. */
    private static boolean subject(Session s, boolean named, BotTalk.Chan ch, List<Act> out) {
        if (s.heldBy != null) {
            say(s, out, SayKey.HELD, ch, "who", s.heldBy);
            return false;
        }
        if (named && s.serve != Serve.OK) {
            refuse(s, ch, out);
            return false;
        }
        if (s.lines.isEmpty()) {
            Line c = named ? null : s.adLine != null ? s.adLine : s.windowLine != null ? s.windowLine : s.onlyLine;
            if (c == null) {
                if (named) {
                    s.serve = Serve.NOT_HAVE;
                    refuse(s, ch, out);
                } else {
                    say(s, out, SayKey.ASK_WHICH, ch);
                }
                return false;
            }
            s.lines.add(c);
        }
        return freeze(s, ch, out);
    }

    private static void refuse(Session s, BotTalk.Chan ch, List<Act> out) {
        switch (s.serve) {
            case NOT_WANTED -> sayOnce(s, out, SayKey.NOT_WANTED, ch, "wanted", s.wantedItem);
            case CANT_TRADE -> sayOnce(s, out, SayKey.CANT_TRADE_THAT, ch);
            default -> sayOnce(s, out, SayKey.NOT_HAVE, ch, "alt", s.altItem, "price", s.altPrice, "item", s.asked);
        }
        if (++s.refusals >= 2) {
            fail(s, Fail.NOT_WANTED, out);
        }
    }

    /** All he can spend, as a player writes it: 441k, not 441787; nothing stays nothing. */
    private static long cash(long c) {
        return c > 0 ? BotTrade.roundDown(c) : c;
    }

    private static long[] totals(Session s) {
        long open = 0, limit = 0;
        for (Line l : s.lines) {
            open += l.unitOpen * l.qty;
            limit += l.unitLimit * l.qty;
        }
        if (s.role == Role.BUYER) {
            limit = Math.min(limit, cash(Math.min(s.botMesos - reserve(s), s.lvRoom)));
            open = Math.min(open, limit);
        } else if (s.lines.size() > 1) {
            open = Math.max(limit, BotTrade.roundDown(Math.round(open * (1 - BotTrade.BUNDLE_DISCOUNT))));
        }
        return new long[]{open, limit};
    }

    /** Bounds are taken once per session (I3): a second subject keeps the walk. */
    private static boolean freeze(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.walker == null) {
            long[] t = totals(s);
            if (s.role == Role.BUYER && t[1] <= 0) {
                say(s, out, SayKey.BROKE, ch);
                fail(s, Fail.BROKE, out);
                return false;
            }
            int patience = s.bounds != null ? s.bounds.patience() : BotTrade.HAGGLE_ROUNDS;
            s.walker = new BotTrade.Haggler(s.role == Role.BUYER, t[0], t[1], patience, s.concede);
        }
        if (s.phase == Phase.CONTACT) {
            go(s, Phase.HAGGLE);
        }
        return true;
    }

    // ---- HAGGLE ----

    private static void haggle(Session s, Event e, Slots sl, BotTalk.Chan ch, List<Act> out) {
        if (s.walker == null && !subject(s, false, ch, out)) {
            return;
        }
        switch (e.intent()) {
            case NAME_ITEM -> {
                if (sl.amount() > 0 || sl.delta() != 0) {
                    offer(s, sl, ch, out);
                } else {
                    price(s, sl, ch, out);
                }
            }
            case ASK_PRICE, WANT_OFFERS -> {
                if (e.intent() == Intent.ASK_PRICE && sl.qty() > 0 && s.lines.size() == 1 && sl.qty() != s.lines.get(0).qty) { // "how much for 100": the quantity first
                    setQty(s, sl.qty(), false, ch, out);
                } else {
                    price(s, sl, ch, out); // his "offer?": the bot's number on the table is its bid when it buys
                }
            }
            case ASK_WHAT -> {
                if (sl.side() != null) {
                    say(s, out, SayKey.LIST, ch, "item", s.menu.isEmpty() ? null : String.join(", ", s.menu));
                } else {
                    price(s, sl, ch, out);
                }
            }
            case ASK_SHOW -> show(s, ch, out);
            case OFFER -> offer(s, sl, ch, out);
            case ACCEPT -> accept(s, ch, out);
            case REJECT -> apply(s, walker(s).walk(0, false, false), ch, out);
            case ADD_ITEM -> addItem(s, ch, out);
            case DROP_ITEM -> dropItem(s, ch, out);
            case SET_QTY -> setQty(s, sl.qty(), sl.all(), ch, out);
            case SWAP -> swap(s, sl, ch, out);
            default -> s.note = "ignored: " + e.intent();
        }
    }

    private static Object[] priceVars(Session s, long n, Object... more) {
        Object[] v = new Object[]{"n", n, "item", itemName(s), "stats", s.lines.isEmpty() ? null : s.lines.get(0).statSig, "qty", s.lines.size() == 1 ? s.lines.get(0).qty : 0};
        Object[] all = Arrays.copyOf(v, v.length + more.length);
        System.arraycopy(more, 0, all, v.length, more.length);
        return all;
    }

    /** The bot's own number on the table: the first quote, or a rebuilt total. */
    private static void quote(Session s, BotTalk.Chan ch, List<Act> out) {
        BotTrade.Haggler w = walker(s);
        s.standing = new Standing(true, w.mine, w.myFinal);
        s.myLast = w.mine;
        if (s.place == Place.WINDOW) {
            placeItems(s, out);
        }
        if (w.mine > s.lvRoom) {
            say(s, out, SayKey.CAP_LV15, ch, "room", s.lvRoom, "n", w.mine);
        } else {
            say(s, out, s.role == Role.BUYER ? SayKey.NAME_AND_BID : s.pc && s.unsure ? SayKey.PC_UNSURE : SayKey.QUOTE, ch, priceVars(s, w.mine));
        }
    }

    /** The real item in plain words, said once per distinct answer; kind = BotDealIntent.SLOTS / LEVEL, else the stats. A fact the item does not carry is a dunno. */
    private static void describe(Session s, String kind, BotTalk.Chan ch, List<Act> out) {
        Line l = s.lines.get(0);
        Look k = l.look;
        String what;
        if (k == null) {
            what = l.statSig;
        } else if (BotDealIntent.LEVEL.equals(kind)) {
            what = k.level();
        } else if (BotDealIntent.SLOTS.equals(kind)) {
            what = k.slots() + (k.used() > 0 ? ", " + k.used() + " used" : "");
        } else {
            what = k.stats() + ", " + k.slotsLeft() + " slots";
            if (k.passed() > 0 && (what + ", " + k.scrolled()).split(" ").length <= 6) {
                what += ", " + k.scrolled();
            }
        }
        if (what == null) {
            say(s, out, SayKey.DUNNO, ch);
        } else {
            say(s, out, SayKey.DESCRIBE, ch, "item", itemName(s), "stats", what);
        }
    }

    /** A question about the line the walk is on, answered from the real item; false = nothing to answer from, the caller reads it as the plain ask. */
    private static boolean lineTalk(Session s, Intent in, Slots sl, BotTalk.Chan ch, List<Act> out) {
        Line l = s.lines.get(s.lines.size() - 1);
        switch (in) {
            case ASK_MORE -> {
                if (!sells(s) || l.have <= 0 || l.qty < l.have) {
                    return false;
                }
                say(s, out, SayKey.ALL_GONE, ch);
            }
            case ASK_STATS -> {
                if (!sells(s) || s.lines.size() != 1 || l.look == null) {
                    return false;
                }
                describe(s, sl.spec(), ch, out);
                placeItems(s, out);
            }
            case ASK_FACT -> {
                if (!sells(s)) {
                    return false;
                }
                say(s, out, SayKey.DUNNO, ch);
            }
            default -> {
                if (l.look == null || sl.spec() == null) {
                    return false;
                }
                String[] wrong = wrongClaim(sl.spec(), l.look);
                if (wrong != null) {
                    say(s, out, SayKey.WRONG_CLAIM, ch, "stat", wrong[0], "want", wrong[1]);
                }
            }
        }
        return true;
    }

    /** {what it is, what he said} for the first claim ("10 att", "7 slots", "clean") the real item does not bear out; null = it holds. */
    static String[] wrongClaim(String spec, Look k) {
        for (String c : spec.split(",")) {
            String w = c.strip().replace('_', ' ');
            int n = w.replaceAll("\\D", "").isEmpty() ? -1 : Integer.parseInt(w.replaceAll("\\D", ""));
            if (w.endsWith(" att") && n >= 0 && n != k.att()) {
                return new String[]{k.att() + " att", n + " att"};
            }
            if (w.endsWith(" slots") && n >= 0 && n != k.slotsLeft()) {
                return new String[]{k.slotsLeft() + " slots", n + " slots"};
            }
            if (w.equals("clean") && k.passed() + k.used() > 0) {
                return new String[]{k.scrolled(), "clean"};
            }
        }
        return null;
    }

    private static void price(Session s, Slots sl, BotTalk.Chan ch, List<Act> out) {
        if ((sl.qty() > 0 || sl.all()) && s.lines.size() == 1 && (sl.all() || sl.qty() != s.lines.get(0).qty)) {
            s.pendingIdx = 0;
            setQty(s, sl.qty(), sl.all(), ch, out);
        } else if (s.standing == null) {
            quote(s, ch, out);
        } else {
            say(s, out, SayKey.MY_NUMBER, ch, "n", s.standing.total());
        }
    }

    private static void show(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.role == Role.BUYER) {
            say(s, out, SayKey.PUT_ITEM_PLS, ch);
            return;
        }
        int n = ++s.showCount;
        if (n == 1) {
            boolean quoted = s.standing != null;
            if (!quoted) {
                quote(s, ch, out);
            } else {
                placeItems(s, out);
            }
            if (s.place == Place.NEAR) {
                invite(s, out);
            } else if (s.place != Place.WINDOW && s.place != Place.INVITED && s.standing != null || s.place == Place.WINDOW && quoted && s.lines.get(0).look != null) {
                describe(s, null, ch, out);
            }
        } else if (n == 2) {
            describe(s, null, ch, out);
        } else if (n == 3) {
            say(s, out, SayKey.IN_WINDOW, ch);
        } else {
            s.note = "ignored: ASK_SHOW";
        }
    }

    private static void placeItems(Session s, List<Act> out) {
        if (!sells(s) || s.place != Place.WINDOW) {
            return;
        }
        for (int i = 0; i < s.lines.size(); i++) {
            if (s.myPlaced.add(i)) {
                out.add(new Act(ActType.PUT_ITEM, null, Map.of(), null, i, 0));
            }
        }
    }

    /** His number: absolute, or relative to the bot's own ask (selling) or to his last ask (buying); -1 = relative with nothing to be relative to. */
    private static long amount(Session s, Slots sl) {
        long a = sl.amount();
        if (a == 0 && sl.delta() != 0) {
            BotTrade.Haggler w = walker(s);
            long base = w.buying ? w.hisLast : w.mine;
            return base == 0 ? -1 : Math.max(0, base + sl.delta());
        }
        long r = s.standing == null ? 0 : s.standing.total();
        if (!sl.each() && a > 0 && a < 1000 && r >= 1000 && a * 1000 >= r / 5 && a * 1000 <= r * 5) {
            a *= 1000; // "15" at a 7.3k deal is 15k
        }
        if (sl.each() && s.lines.size() == 1) {
            a *= Math.max(1, s.lines.get(0).qty);
        }
        return sl.net() && a > 0 ? BotDeal.gross(a) : a;
    }

    private static void offer(Session s, Slots sl, BotTalk.Chan ch, List<Act> out) {
        long a = amount(s, sl);
        if (a == 0 && sl.split() && walker(s).hisLast > 0) { // "meet in the middle" alone: between his last number and the bot's
            a = walker(s).hisLast;
        }
        if (a < 0) {
            say(s, out, SayKey.ASK_WHICH, ch);
            return;
        }
        walk(s, a, sl.fin(), sl.split(), ch, out);
    }

    /** He asks far under what the bot would pay: a typo is asked about first; a bot that tells says what it is worth and bids at least the low end. */
    private static boolean corrects(Session s, long a, BotTalk.Chan ch, List<Act> out) {
        if (s.role != Role.BUYER || s.fair <= 0 || a <= 0 || a >= s.fairLow && a * 100 >= s.fair * BotTrade.FAIR_PCT) {
            return false;
        }
        if (a * 100 < s.fair * BotTrade.TYPO_PCT && s.typoAsked == 0) {
            s.typoAsked = 1;
            say(s, out, SayKey.TYPO_MEAN, ch, "n", s.fair);
            return true;
        }
        BotTrade.Haggler w = walker(s);
        long bid = Math.min(Math.max(s.fairLow, w.mine), cash(Math.min(s.botMesos - s.reserve, s.lvRoom)));
        if (!s.tellsWorth || s.worthTold || bid <= a) {
            return false;
        }
        s.worthTold = true;
        w.limit = Math.max(w.limit, bid);
        w.mine = Math.max(w.mine, bid);
        s.standing = new Standing(true, bid, false);
        s.myLast = bid;
        say(s, out, SayKey.WORTH_MORE, ch, "lo", bid, "hi", s.fair);
        return true;
    }

    private static void walk(Session s, long a, boolean fin, boolean split, BotTalk.Chan ch, List<Act> out) {
        if (corrects(s, a, ch, out)) {
            return;
        }
        if (fin && a > 0) {
            s.hisFinal = true;
        }
        apply(s, walker(s).walk(a, fin, split), ch, out);
    }

    private static void accept(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.standing == null) {
            quote(s, ch, out);
        } else if (s.standing.byMe()) {
            agree(s, s.standing.total(), ch, out);
        } else {
            walk(s, s.standing.total(), true, false, ch, out);
        }
    }

    /** One walk result becomes a standing offer, a line, or the terms. */
    private static void apply(Session s, BotTrade.Step r, BotTalk.Chan ch, List<Act> out) {
        BotTrade.Haggler w = walker(s);
        s.hisLast = w.hisLast;
        s.myLast = w.mine;
        s.rounds = w.rounds;
        s.myFinal = w.myFinal;
        long off = s.role == Role.SWAP ? s.swapValue : 0;
        long shown = Math.max(0, r.price() - off);
        if (r.lowball()) {
            s.lowball = true;
            s.rel.add("LOWBALL");
        }
        switch (r.kind()) {
            case ACCEPT -> agree(s, shown, ch, out);
            case COUNTER -> {
                s.standing = new Standing(true, shown, false);
                say(s, out, SayKey.COUNTER, ch, priceVars(s, shown));
            }
            case FINAL -> {
                s.standing = new Standing(true, shown, true);
                say(s, out, SayKey.FINAL, ch, priceVars(s, shown));
            }
            case DECLINE -> {
                s.declined = true;
                if (s.standing == null) {
                    s.standing = new Standing(false, w.hisLast, s.hisFinal);
                }
                sayOnce(s, out, SayKey.DECLINE_PRICE, ch);
            }
            default -> say(s, out, SayKey.MY_NUMBER, ch, "n", shown);
        }
    }

    /** Preflight (5.5); null = fine. A soft failure only says why and keeps the haggle going. */
    private static Fail pre(Session s, long total, BotTalk.Chan ch, List<Act> out) {
        s.preSoft = false;
        if (sells(s) && s.itemGone) {
            say(s, out, SayKey.SOLD_ALREADY, ch);
            return Fail.SOLD;
        }
        if (s.role == Role.SELLER && s.cantHold) {
            say(s, out, SayKey.CANT_HOLD, ch);
            return Fail.CAP;
        }
        if (total > s.lvRoom) {
            say(s, out, SayKey.CAP_LV15, ch, "room", s.lvRoom, "n", total);
            s.preSoft = true;
            return Fail.CAP;
        }
        if (s.role == Role.BUYER && s.botMesos - reserve(s) < total) {
            say(s, out, SayKey.BROKE, ch);
            return Fail.BROKE;
        }
        if ((s.role == Role.BUYER || s.role == Role.RECEIVER) && s.bagFull) {
            say(s, out, SayKey.INV_FULL_ME, ch, "qty", s.fitQty);
            s.preSoft = s.fitQty > 0;
            return Fail.BAG_FULL;
        }
        return null;
    }

    /** The terms are frozen here and never change (I2). */
    private static void agree(Session s, long total, BotTalk.Chan ch, List<Act> out) {
        Fail f = pre(s, total, ch, out);
        if (f != null) {
            if (!s.preSoft) {
                fail(s, f, out);
            }
            return;
        }
        s.standing = new Standing(s.standing != null && s.standing.byMe(), total, s.standing != null && s.standing.fin());
        s.terms = new Terms(copies(s.lines), total, s.role == Role.BUYER);
        s.holdUntil = s.now + HOLD_MS;
        s.holdFail = Fail.NO_SHOW;
        go(s, Phase.AGREED);
        say(s, out, SayKey.ACCEPT, ch, priceVars(s, total));
        enter(s, ch, out);
    }

    /** AGREED enter: settle in an open window, invite when near, say where when apart. */
    private static void enter(Session s, BotTalk.Chan ch, List<Act> out) {
        switch (s.place) {
            case WINDOW -> {
                go(s, Phase.SETTLE);
                s.settleAt = s.now;
                settle(s, out, false);
            }
            case NEAR -> {
                if (s.invites < MAX_INVITES && (s.inviteAt == 0 || s.now - s.inviteAt >= INVITE_MS)) {
                    invite(s, out);
                }
            }
            case APART -> sayOnce(s, out, SayKey.MEET_HERE, ch, "map", s.myMap, "ch", s.myCh);
            default -> {
            }
        }
    }

    /** New totals, then a new quote; no walk yet (the haggle never began) starts one from these totals. */
    private static void requote(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.walker == null) {
            if (!freeze(s, ch, out)) {
                return;
            }
        } else {
            long[] t = totals(s);
            s.walker.reprice(t[0], t[1]);
        }
        quote(s, ch, out);
    }

    private static void addItem(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.pending == null) {
            say(s, out, SayKey.ASK_WHICH, ch);
            return;
        }
        s.lines.add(s.pending);
        s.pending = null;
        requote(s, ch, out);
    }

    private static void dropItem(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.lines.isEmpty()) {
            return;
        }
        s.lines.remove(s.pendingIdx >= 0 && s.pendingIdx < s.lines.size() ? s.pendingIdx : s.lines.size() - 1);
        s.pendingIdx = -1;
        s.myPlaced.clear();
        if (s.lines.isEmpty()) {
            s.walker = null;
            s.standing = null;
            go(s, Phase.CONTACT);
            return;
        }
        requote(s, ch, out);
    }

    /** A quantity above stock (selling) or above the want (buying) is cut to it and said; the total is rebuilt keeping the concession (H9). */
    private static void setQty(Session s, int qty, boolean all, BotTalk.Chan ch, List<Act> out) {
        if (s.lines.isEmpty()) {
            return;
        }
        int idx = s.pendingIdx >= 0 && s.pendingIdx < s.lines.size() ? s.pendingIdx : s.lines.size() - 1;
        s.pendingIdx = -1;
        Line l = s.lines.get(idx);
        int cap = l.have > 0 ? l.have : Integer.MAX_VALUE;
        int q = all ? (l.have > 0 ? l.have : l.qty) : qty;
        if (q > cap) {
            q = cap;
            say(s, out, SayKey.HAVE, ch, "n", cap, "have", cap, "unit", l.unitOpen, "item", l.name, "buying", s.role == Role.BUYER);
        }
        if (q <= 0 || q == l.qty) {
            return;
        }
        l.qty = q;
        s.myPlaced.remove(idx);
        requote(s, ch, out);
    }

    /** His item for the bot's: the walk runs on his item's value plus the top-up he offers; the terms carry the top-up. */
    private static void swap(Session s, Slots sl, BotTalk.Chan ch, List<Act> out) {
        if (s.swapLines.isEmpty() && s.swapValue <= 0) {
            say(s, out, SayKey.ASK_WHICH, ch);
            return;
        }
        s.role = Role.SWAP;
        if (sl.amount() == 0 && s.swapOk) {
            agree(s, 0, ch, out);
        } else {
            walk(s, s.swapValue + sl.amount(), sl.fin(), sl.split(), ch, out);
        }
    }

    // ---- AGREED, SETTLE, LOCKED ----

    private static void agreedText(Session s, Event e, Slots sl, BotTalk.Chan ch, List<Act> out) {
        switch (e.intent()) {
            case ACCEPT -> {
                if (s.phase == Phase.AGREED) {
                    if (!s.reEntered) {
                        s.reEntered = true;
                        enter(s, ch, out);
                    }
                } else if (s.phase == Phase.SETTLE) {
                    settle(s, out, true);
                } else if (!s.hisConfirmed) {
                    sayOnce(s, out, SayKey.CONFIRM_PLS, ch);
                }
            }
            case ASK_PRICE, WANT_OFFERS, ASK_SHOW, ASK_WHAT -> sayOnce(s, out, SayKey.ACCEPT_AGAIN, ch, "n", s.terms.total());
            case NAME_ITEM -> {
                if (s.pending != null) {
                    changeItem(s, ch, out);
                } else {
                    sayOnce(s, out, SayKey.ACCEPT_AGAIN, ch, "n", s.terms.total());
                }
            }
            case DROP_ITEM -> changeItem(s, ch, out);
            case OFFER -> agreedOffer(s, sl, ch, out);
            case ASK_PAY -> askPay(s, ch, out);
            case SWAP -> {
                if (s.phase == Phase.AGREED) { // nothing traded yet: his item instead of the mesos is a new offer
                    s.terms = null;
                    go(s, Phase.HAGGLE);
                    swap(s, sl, ch, out);
                } else {
                    unanswered(s, e.intent(), ch, out);
                }
            }
            default -> unanswered(s, e.intent(), ch, out);
        }
    }

    private static void unanswered(Session s, Intent in, BotTalk.Chan ch, List<Act> out) {
        s.note = "ignored: " + in;
        if (s.phase == Phase.SETTLE && ++s.unanswered >= 3) { // three of his lines with nothing done: he hears where it stands
            s.unanswered = 0;
            askPay(s, ch, out);
        }
    }

    /** "where is the money": in a window the put happens now or he hears what holds it; apart, where to meet. Never silence. */
    private static void askPay(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.phase == Phase.AGREED) {
            enter(s, ch, out);
            return;
        }
        if (s.phase != Phase.SETTLE) {
            sayOnce(s, out, SayKey.CONFIRM_PLS, ch);
            return;
        }
        int before = out.size();
        settle(s, out, true);
        if (out.size() > before) {
            return;
        }
        if (s.terms.botPays() && s.myMesos >= s.terms.total()) {
            say(s, out, SayKey.MESOS_IN, ch, "n", s.terms.total());
        } else {
            nudge(s, verify(s, hisLines(s)), out);
            if (out.size() == before) {
                say(s, out, SayKey.PUT_ITEM_PLS, ch);
            }
        }
    }

    private static void agreedOffer(Session s, Slots sl, BotTalk.Chan ch, List<Act> out) {
        long a = sl.amount();
        boolean betterOrEqual = s.terms.botPays() ? a <= s.terms.total() : a >= s.terms.total();
        if (betterOrEqual) {
            sayOnce(s, out, SayKey.ACCEPT_AGAIN, ch, "n", s.terms.total());
        } else if (++s.reneges >= 2) {
            s.rel.add("FLAKE");
            fail(s, Fail.FLAKE, out);
        } else {
            say(s, out, SayKey.MY_NUMBER, ch, "n", s.terms.total());
        }
    }

    /** The bot put the wrong one of several similar items, or he put too much: the window closes and opens again with the price unchanged, no strike. */
    private static void changeItem(Session s, BotTalk.Chan ch, List<Act> out) {
        if (s.phase == Phase.LOCKED || s.terms == null) {
            s.note = "ignored: change item";
            return;
        }
        if (s.pending != null) {
            List<Line> ls = copies(s.terms.lines());
            int idx = s.pendingIdx >= 0 && s.pendingIdx < ls.size() ? s.pendingIdx : 0;
            ls.set(idx, s.pending.copy());
            s.terms = new Terms(ls, s.terms.total(), s.terms.botPays());
            if (idx < s.lines.size()) {
                s.lines.set(idx, s.pending);
            }
            s.pending = null;
            s.pendingIdx = -1;
        } else if (!s.over) {
            sayOnce(s, out, SayKey.ASK_WHICH, ch);
            return;
        }
        sayOnce(s, out, SayKey.K, ch);
        if (s.place == Place.WINDOW) {
            out.add(Act.of(ActType.CHANGE_ITEM));
            clearWindow(s);
            s.place = Place.NEAR;
            s.autoInvite = true;
            s.invites = 0;
            s.inviteAt = 0;
            go(s, Phase.AGREED);
        }
    }

    // ---- the window ----

    private static void windowOpen(Session s, List<Act> out) {
        if (s.place == Place.WINDOW) {
            s.note = "ignored: window already open";
            return;
        }
        s.place = Place.WINDOW;
        s.windowAt = s.now;
        s.inviteAt = 0; // his answer to the invite: a later "trade me" is a new ask
        clearWindow(s);
        switch (s.phase) {
            case CONTACT -> {
                if (offering(s)) {
                    pitch(s, bot(s), out);
                }
                if (s.lines.isEmpty() && s.role == Role.SELLER && s.adLine != null) {
                    s.lines.add(s.adLine);
                    if (!freeze(s, bot(s), out)) {
                        return;
                    }
                }
                placeItems(s, out);
            }
            case HAGGLE -> placeItems(s, out);
            case AGREED -> enter(s, bot(s), out);
            default -> {
            }
        }
    }

    private static void hePutItem(Session s, Event e, List<Act> out) {
        s.lastHeardAt = s.now;
        if (s.place != Place.WINDOW) {
            windowOpen(s, out);
            if (s.phase == Phase.FAILED) {
                return;
            }
        }
        Line l = new Line();
        l.itemId = e.itemId();
        l.qty = e.qty();
        l.statSig = e.sig();
        l.name = e.name();
        s.hisItems.add(l);
        BotTalk.Chan ch = bot(s);
        switch (s.phase) {
            case CONTACT, HAGGLE -> {
                boolean known = false;
                for (Line x : s.lines) {
                    known |= x.itemId == l.itemId;
                }
                if (known) {
                    s.pending = null; // the deal's own item, not one more
                    if (!grow(s, l.itemId, ch, out)) {
                        reread(s, l, ch, out);
                    }
                } else if (s.phase == Phase.CONTACT) {
                    if (s.serve != Serve.OK || s.windowLine == null) {
                        s.serve = s.serve == Serve.OK ? Serve.NOT_WANTED : s.serve;
                        refuse(s, ch, out);
                    } else {
                        s.lines.add(s.windowLine);
                        s.role = s.role == null ? Role.BUYER : s.role;
                        if (freeze(s, ch, out)) {
                            quote(s, ch, out);
                        }
                    }
                } else if (s.role == Role.BUYER && s.pending != null) {
                    Line first = s.lines.isEmpty() ? null : s.lines.get(0);
                    boolean guess = s.lines.size() == 1 && s.hisItems.stream().noneMatch(h -> h.itemId == first.itemId)
                            && BotTradeParse.catOf(first.itemId) == BotTradeParse.catOf(s.pending.itemId); // the ad's pick of a kind, and he put his own of that kind
                    if (guess) {
                        s.lines.set(0, s.pending);
                    } else {
                        s.lines.add(s.pending);
                    }
                    s.pending = null;
                    requote(s, ch, out);
                } else if (s.role == Role.BUYER) {
                    say(s, out, SayKey.NOT_WANTED, ch, "item", l.name, "wanted", s.wantedItem, "only", s.lines.size() == 1 ? itemName(s) : null);
                }
            }
            case SETTLE -> settle(s, out, false);
            default -> s.note = "ignored: HE_PUT_ITEM";
        }
    }

    /** The item he named is in the window: a claim he made about it ("10 att") that the real one does not bear out is said, and the walk is repriced from what is really there. */
    private static void reread(Session s, Line put, BotTalk.Chan ch, List<Act> out) {
        Line mine = null;
        for (Line x : s.lines) {
            mine = x.itemId == put.itemId ? x : mine;
        }
        Line real = s.windowLine;
        String[] wrong = mine == null || mine.claim == null || real == null || real.look == null ? null : wrongClaim(mine.claim, real.look);
        if (wrong == null) {
            if (s.phase == Phase.HAGGLE && s.standing != null && s.standing.byMe()) { // the item he was bid on is in: the bid again, in the window
                say(s, out, SayKey.MY_NUMBER, ch, "n", s.standing.total());
            } else {
                s.note = "ignored: item already in the deal";
            }
            return;
        }
        say(s, out, SayKey.WRONG_CLAIM, ch, "stat", wrong[0], "want", wrong[1]);
        mine.unitOpen = real.unitOpen;
        mine.unitLimit = real.unitLimit;
        mine.look = real.look;
        mine.statSig = real.statSig;
        mine.claim = null;
        requote(s, ch, out);
    }

    /** He put more of a deal item than its line holds (a second stack): the line takes all of it and the bot names one new total for everything, back to the haggle if terms were set. */
    private static boolean grow(Session s, int itemId, BotTalk.Chan ch, List<Act> out) {
        Line mine = null;
        for (Line x : s.lines) {
            mine = x.itemId == itemId ? x : mine;
        }
        if (mine == null || s.role != Role.BUYER) {
            return false;
        }
        int put = 0;
        for (Line h : s.hisItems) {
            put += h.itemId == itemId && sameSig(mine, h) ? h.qty : 0;
        }
        if (put <= mine.qty) {
            return false;
        }
        mine.qty = put;
        if (s.phase != Phase.HAGGLE) {
            s.terms = null;
            go(s, Phase.HAGGLE);
        }
        requote(s, ch, out);
        return true;
    }

    private static void hePutMesos(Session s, Event e, List<Act> out) {
        s.lastHeardAt = s.now;
        if (s.place != Place.WINDOW) {
            windowOpen(s, out);
            if (s.phase == Phase.FAILED) {
                return;
            }
        }
        s.hisMesos = e.mesos();
        BotTalk.Chan ch = bot(s);
        switch (s.phase) {
            case CONTACT, HAGGLE -> {
                if (s.role == Role.BUYER) {
                    s.note = "ignored: HE_PUT_MESOS";
                } else if (s.phase == Phase.CONTACT && !subject(s, false, ch, out)) {
                    return;
                } else {
                    walk(s, s.hisMesos, false, false, ch, out);
                }
            }
            case SETTLE -> settle(s, out, false);
            default -> s.note = "ignored: HE_PUT_MESOS";
        }
    }

    private static void heConfirmed(Session s, List<Act> out) {
        s.hisConfirmed = true;
        s.lastHeardAt = s.now;
        switch (s.phase) {
            case SETTLE -> settle(s, out, true);
            case CONTACT -> {
                boolean gift = s.standing == null && (!s.hisItems.isEmpty() || s.hisMesos > 0) && s.myPlaced.isEmpty() && s.myMesos == 0;
                if (gift) {
                    s.role = Role.RECEIVER;
                    s.terms = new Terms(List.of(), 0, false);
                    out.add(Act.of(ActType.CONFIRM));
                    say(s, out, SayKey.GIFT_THANKS, bot(s));
                    go(s, Phase.LOCKED);
                } else if (s.terms == null && s.standing == null && s.hisItems.isEmpty() && s.hisMesos == 0 && (s.myMesos > 0 || !s.myPlaced.isEmpty())) { // his gift is in the window: he locks when the player does
                    out.add(Act.of(ActType.CONFIRM));
                    go(s, Phase.LOCKED);
                } else {
                    s.note = "ignored: HE_CONFIRMED";
                }
            }
            default -> s.note = "ignored: HE_CONFIRMED";
        }
    }

    private static void tradeDone(Session s, List<Act> out) {
        if (s.phase == Phase.SETTLE || s.phase == Phase.LOCKED || s.role == Role.RECEIVER) {
            if (s.role == Role.RECEIVER) {
                s.rel.add("GIFT_FROM_HIM");
            } else {
                s.rel.add("FAIR_DEAL");
            }
            say(s, out, SayKey.THANKS_DONE, bot(s));
            s.reserved = false;
            go(s, Phase.DONE);
        } else {
            s.note = "ignored: TRADE_DONE";
        }
    }

    private static void windowClosed(Session s, Event e, List<Act> out) {
        if (s.place != Place.WINDOW) {
            s.note = "ignored: window already left";
            return;
        }
        Cause c = e.cause() == null ? Cause.MANUAL : e.cause();
        clearWindow(s);
        s.place = c == Cause.MANUAL || c == Cause.SERVER ? Place.NEAR : Place.APART;
        boolean again = s.inviteAsked && c == Cause.MANUAL;
        s.inviteAsked = false;
        if (s.phase != Phase.SETTLE && s.phase != Phase.LOCKED) {
            s.chan = s.outChan;
            if (again) {
                invite(s, out);
            }
            return;
        }
        go(s, Phase.AGREED);
        s.autoInvite = false;
        s.holdUntil = s.now + HOLD_MS;
        s.holdFail = Fail.NO_SHOW;
        switch (c) {
            case MANUAL -> {
                if (again) {
                    invite(s, out);
                } else {
                    s.stillWantAt = s.now + STILL_WANT_MS;
                    s.stillWantChan = s.outChan;
                    strike(s, out);
                }
            }
            case CC -> {
                s.holdUntil = s.now + CC_HOLD_MS;
                s.holdFail = Fail.LEFT;
                s.stillWantAt = s.now + STILL_WANT_MS;
                s.stillWantChan = BotTalk.Chan.WHISPER;
            }
            case MAP -> {
                s.holdFail = Fail.LEFT;
                s.stillWantAt = s.now + STILL_WANT_MS;
                s.stillWantChan = BotTalk.Chan.WHISPER;
            }
            case DC -> s.holdFail = Fail.LEFT;
            default -> say(s, out, SayKey.INV_FULL_YOU, s.outChan);
        }
    }

    private static void strike(Session s, List<Act> out) {
        if (++s.strikes >= MAX_STRIKES) {
            s.rel.add("FLAKE");
            fail(s, Fail.FLAKE, out);
        }
    }

    /** The bot leaves its own window: terms kept, a strike on him (he did not fill his part in time). */
    private static void leaveWindow(Session s, List<Act> out) {
        out.add(leave("his part was not filled in time"));
        clearWindow(s);
        s.place = Place.NEAR;
        s.autoInvite = false;
        s.holdUntil = s.now + HOLD_MS;
        s.holdFail = Fail.NO_SHOW;
        go(s, Phase.AGREED);
        strike(s, out);
    }

    private static void inviteIn(Session s, List<Act> out) {
        s.lastHeardAt = s.now;
        if (s.scammer || s.queueOf != 0) {
            blocked(s, bot(s), out);
            out.add(new Act(ActType.LEAVE, null, vars("decline", true, "why", s.scammer ? "scam check: known scammer" : "busy with another player"), null, 0, 0));
        } else if (s.place == Place.WINDOW) {
            s.note = "ignored: window already open";
        } else {
            out.add(new Act(ActType.INVITE, null, vars("accept", true), null, 0, 0));
            s.place = Place.INVITED;
            s.inviteAt = s.now;
        }
    }

    private static void heLeftMap(Session s, List<Act> out) {
        s.place = s.place == Place.WINDOW ? s.place : Place.APART;
        if (s.phase == Phase.AGREED) {
            s.holdUntil = s.now + HOLD_MS;
            sayOnce(s, out, SayKey.MEET_HERE, bot(s), "map", s.myMap, "ch", s.myCh);
        } else {
            s.note = "parked";
        }
    }

    private static void heArrived(Session s, List<Act> out) {
        s.lastHeardAt = s.now;
        if (s.place == Place.APART) {
            s.place = Place.NEAR;
        }
        if (s.phase == Phase.AGREED) {
            s.holdUntil = s.now + HOLD_MS;
            s.holdFail = Fail.NO_SHOW;
            s.stillWantAt = 0;
            s.reEntered = true;
            enter(s, bot(s), out);
        } else {
            s.note = "ignored: HE_ARRIVED";
        }
    }

    private static void mobNear(Session s, List<Act> out) {
        if (s.phase != Phase.SETTLE && s.phase != Phase.LOCKED) {
            s.note = "ignored: MOB_NEAR";
            return;
        }
        say(s, out, SayKey.SAFE_MOVE, BotTalk.Chan.TRADE);
        out.add(leave("mobs reached him"));
        out.add(Act.of(ActType.WALK));
        clearWindow(s);
        s.place = Place.NEAR;
        s.autoInvite = true;
        s.invites = 0;
        s.inviteAt = 0;
        go(s, Phase.AGREED);
    }

    private static void itemGone(Session s, List<Act> out) {
        if (sells(s)) {
            s.itemGone = true;
            say(s, out, SayKey.SOLD_ALREADY, bot(s));
            fail(s, Fail.SOLD, out);
        } else {
            s.note = "ignored: ITEM_GONE";
        }
    }

    private static void mesosShort(Session s, List<Act> out) {
        if (s.role == Role.BUYER) {
            say(s, out, SayKey.BROKE, bot(s));
            fail(s, Fail.BROKE, out);
        } else {
            s.note = "ignored: MESOS_SHORT";
        }
    }

    private static void bagFull(Session s, List<Act> out) {
        say(s, out, SayKey.INV_FULL_ME, bot(s), "qty", s.fitQty);
        if (s.role == Role.BUYER || s.role == Role.RECEIVER) {
            fail(s, Fail.BAG_FULL, out);
        }
    }

    // ---- a stall's chat ----

    private static void heEntered(Session s, List<Act> out) {
        s.place = Place.SHOP;
        s.chan = s.outChan = BotTalk.Chan.SHOP;
        if (s.role == Role.BUYER && s.adLine != null) { // a listing a little over his limit, the owner sits inside: one ask
            sayOnce(s, out, SayKey.SHOP_ASK_LOWER, s.chan, "n", s.adLine.unitOpen * s.adLine.qty, "item", s.adLine.name);
        }
    }

    /** The owner answers from the listing the driver found (windowLine). An open shop cannot be repriced, so a lower price is always firm. */
    private static void shopText(Session s, Intent in, Slots sl, List<Act> out) {
        BotTalk.Chan ch = BotTalk.Chan.SHOP;
        Line l = s.windowLine;
        long price = l == null ? 0 : l.unitOpen * l.qty;
        if (l == null && (in == Intent.ASK_PRICE || in == Intent.NAME_ITEM || in == Intent.WANT_OFFERS || in == Intent.ASK_SHOW || in == Intent.REJECT || in == Intent.OFFER)) {
            if (s.serve == Serve.NOT_HAVE) {
                say(s, out, SayKey.NOT_HAVE, ch, "item", sl.item());
            } else {
                say(s, out, SayKey.ASK_WHICH, ch);
            }
            return;
        }
        switch (in) {
            case ASK_PRICE, NAME_ITEM, WANT_OFFERS -> say(s, out, SayKey.QUOTE, ch, "n", price, "item", l.name);
            case ASK_SHOW -> {
                if (l.statSig != null) {
                    say(s, out, SayKey.DESCRIBE, ch, "item", l.name, "stats", l.statSig);
                } else {
                    say(s, out, SayKey.QUOTE, ch, "n", price, "item", l.name);
                }
            }
            case ASK_WHAT -> say(s, out, SayKey.LIST, ch, "item", s.menu.isEmpty() ? null : String.join(", ", s.menu));
            case REJECT -> say(s, out, SayKey.SHOP_FIRM, ch, "n", price);
            case OFFER -> {
                if (sl.amount() < price) {
                    say(s, out, SayKey.SHOP_FIRM, ch, "n", price);
                } else {
                    s.note = "ignored: OFFER";
                }
            }
            default -> s.note = "ignored: " + in;
        }
    }

    private static void betterSeen(Session s, List<Act> out) {
        if (s.role == Role.BUYER && (s.phase == Phase.CONTACT || s.phase == Phase.HAGGLE)) {
            say(s, out, SayKey.FOUND_CHEAPER, bot(s));
            fail(s, Fail.FOUND_CHEAPER, out);
        } else {
            s.note = "ignored: BETTER_SEEN";
        }
    }

    // ---- SETTLE rule (5.2) ----

    private static boolean sameSig(Line want, Line seen) {
        return want.statSig == null || want.statSig.equals(seen.statSig);
    }

    /** His items against the priced ones: per line the right id and signature at the right quantity. */
    private static Check verify(Session s, List<Line> expected) {
        Check first = Check.FINE;
        boolean unmet = false;
        for (Line x : expected) {
            int same = 0, other = 0;
            String seen = null;
            for (Line p : s.hisItems) {
                if (p.itemId == x.itemId) {
                    if (sameSig(x, p)) {
                        same += p.qty;
                    } else {
                        other += p.qty;
                        seen = p.name;
                    }
                }
            }
            Check c;
            if (same > x.qty) {
                c = new Check(Bad.OVER, x, same, null);
            } else if (same == x.qty) {
                continue;
            } else if (same > 0) {
                c = new Check(Bad.SHORT, x, same, null);
                unmet = true;
            } else if (other > 0) {
                c = new Check(Bad.WRONG, x, other, seen);
                unmet = true;
            } else {
                c = new Check(Bad.MISSING, x, 0, null);
                unmet = true;
            }
            if (first.bad() == Bad.OK || severity(c.bad()) > severity(first.bad())) {
                first = c;
            }
        }
        if (unmet && first.bad() != Bad.WRONG) {
            for (Line p : s.hisItems) {
                boolean owed = false;
                for (Line x : expected) {
                    owed |= x.itemId == p.itemId;
                }
                if (!owed) {
                    return new Check(Bad.WRONG, first.want(), p.qty, p.name);
                }
            }
        }
        return first;
    }

    private static int severity(Bad b) {
        return switch (b) {
            case OK -> 0;
            case OVER -> 1;
            case MISSING -> 2;
            case SHORT -> 3;
            case WRONG -> 4;
        };
    }

    private static List<Line> hisLines(Session s) {
        return s.role == Role.SWAP ? s.swapLines : sells(s) ? List.of() : s.terms.lines();
    }

    /** Run on every window event and once a second: place the bot's part, check his, nudge what is missing, confirm only from a passed verify (I10). */
    private static void settle(Session s, List<Act> out, boolean pressed) {
        Terms t = s.terms;
        if (t == null || s.phase != Phase.SETTLE) {
            return;
        }
        if (s.settleAt == 0) {
            s.settleAt = s.now;
        }
        BotTalk.Chan ch = BotTalk.Chan.TRADE;
        boolean botPays = t.botPays(), canStep = s.stepAt == 0 || s.now - s.stepAt >= STEP_MS;
        long total = t.total();
        Check c = verify(s, hisLines(s));
        boolean mesosShort = !botPays && s.hisMesos < total;
        boolean over = c.bad() == Bad.OVER || !botPays && total > 0 && s.hisMesos >= OVERPUT_X * total;
        s.over = over;
        if (c.bad() == Bad.WRONG) {
            if (s.wrongAt == 0) {
                s.wrongAt = s.now;
            }
            say(s, out, SayKey.WRONG_ITEM, ch, "seen", c.seen() != null ? c.seen() : "other", "expected", c.want() == null ? null : c.want().name);
            return;
        }
        s.wrongAt = 0;
        if (c.bad() == Bad.SHORT) {
            say(s, out, SayKey.SHORT_QTY, ch, "have", c.have(), "need", c.want().qty);
        }
        if (!botPays && s.hisMesos > 0 && s.hisMesos < total) {
            say(s, out, SayKey.SHORT_MESOS, ch, "put", s.hisMesos, "need", BotTrade.roundUp(total - s.hisMesos), "n", total); // rounded up as a player writes it: what he types back covers it
        }
        if (c.bad() == Bad.OVER && botPays && c.want() != null && grow(s, c.want().itemId, ch, out)) {
            return;
        }
        if (over) {
            say(s, out, SayKey.OVERPUT, ch, "put", c.bad() == Bad.OVER ? c.have() : s.hisMesos, "need", c.bad() == Bad.OVER ? c.want().qty : total);
            return;
        }
        int next = -1;
        if (sells(s)) {
            for (int i = 0; i < s.lines.size() && next < 0; i++) {
                next = s.myPlaced.contains(i) ? -1 : i;
            }
        }
        if (next >= 0) {
            if (canStep) {
                out.add(new Act(ActType.PUT_ITEM, null, Map.of(), null, next, 0));
                s.myPlaced.add(next);
                s.stepAt = s.now;
            }
            return;
        }
        if (botPays && c.bad() == Bad.OK && s.myMesos < total) {
            if (canStep) {
                out.add(new Act(ActType.PUT_MESOS, null, Map.of(), null, 0, total - s.myMesos));
                s.myMesos = total;
                s.stepAt = s.now;
                sayOnce(s, out, SayKey.MESOS_IN, ch, "n", total);
            }
            return;
        }
        boolean allIn = c.bad() == Bad.OK && !mesosShort && (!botPays || s.myMesos >= total);
        if (allIn) {
            if (canStep) {
                Fail f = pre(s, total, ch, out);
                if (f != null) {
                    fail(s, f, out);
                    return;
                }
                out.add(Act.of(ActType.CONFIRM));
                s.windowSig = windowSig(s);
                s.stepAt = s.now;
                go(s, Phase.LOCKED);
            }
        } else if (pressed) {
            nudge(s, c, out);
        }
    }

    private static String windowSig(Session s) {
        StringBuilder b = new StringBuilder("m").append(s.hisMesos);
        for (Line l : s.hisItems) {
            b.append(',').append(l.itemId).append('x').append(l.qty).append('/').append(l.statSig);
        }
        return b.toString();
    }

    /** What is missing on his side, said in the words of rules 2 to 4. */
    private static void nudge(Session s, Check c, List<Act> out) {
        BotTalk.Chan ch = BotTalk.Chan.TRADE;
        if (c.bad() == Bad.MISSING) {
            say(s, out, SayKey.PUT_ITEM_PLS, ch);
        } else if (c.bad() == Bad.SHORT) {
            say(s, out, SayKey.SHORT_QTY, ch, "have", c.have(), "need", c.want().qty);
        } else if (!s.terms.botPays() && s.hisMesos < s.terms.total()) {
            say(s, out, SayKey.SHORT_MESOS, ch, "put", s.hisMesos, "need", BotTrade.roundUp(s.terms.total() - s.hisMesos), "n", s.terms.total());
        }
    }

    // ---- timers ----

    private static void tick(Session s, List<Act> out) {
        long now = s.now;
        if (s.reserved && now >= s.reservedUntil) {
            s.reserved = false;
        }
        if (s.place == Place.INVITED && s.inviteAt > 0 && now - s.inviteAt >= INVITE_MS) {
            s.place = Place.NEAR;
        }
        switch (s.phase) {
            case CONTACT, HAGGLE -> idle(s, out);
            case AGREED -> agreedTick(s, out);
            case SETTLE -> settleTick(s, out);
            case LOCKED -> lockedTick(s, out);
            default -> {
            }
        }
    }

    private static void idle(Session s, List<Act> out) {
        long now = s.now, quiet = now - s.lastHeardAt;
        BotTalk.Chan ch = bot(s);
        if (s.phase == Phase.CONTACT && s.place == Place.WINDOW && s.said.isEmpty() && s.myPlaced.isEmpty() && s.hisItems.isEmpty() && s.hisMesos == 0
                && now - s.windowAt >= ASK_WHAT_MS) {
            sayOnce(s, out, SayKey.ASK_WHAT, ch);
        }
        if (quiet >= IDLE_END_MS * s.slow) {
            say(s, out, SayKey.BYE_IDLE, ch);
            fail(s, s.declined || s.myFinal ? Fail.PRICE : Fail.NO_SHOW, out);
        } else if (quiet >= IDLE_PING_MS * s.slow) {
            sayOnce(s, out, SayKey.IDLE_PING, ch);
        }
    }

    private static void agreedTick(Session s, List<Act> out) {
        long now = s.now;
        if (s.stillWantAt > 0 && now >= s.stillWantAt) {
            s.stillWantAt = 0;
            sayOnce(s, out, SayKey.STILL_WANT, s.stillWantChan);
        }
        if (s.autoInvite && s.place == Place.NEAR && s.invites == 0 && now - s.phaseAt >= SAFE_SETTLE_MS) {
            invite(s, out);
        }
        if (now >= s.holdUntil) {
            fail(s, s.holdFail, out);
        }
    }

    private static void settleTick(Session s, List<Act> out) {
        long now = s.now;
        settle(s, out, false);
        if (s.phase != Phase.SETTLE) {
            return;
        }
        if (s.wrongAt > 0 && now - s.wrongAt >= WRONG_MS) {
            s.rel.add("SCAM");
            s.scamStrike = true;
            fail(s, Fail.WRONG_ITEM, out);
            return;
        }
        Terms t = s.terms;
        Check c = verify(s, hisLines(s));
        boolean missing = c.bad() == Bad.MISSING || c.bad() == Bad.SHORT || !t.botPays() && s.hisMesos < t.total();
        if (!missing) {
            return;
        }
        double el = (now - s.settleAt) / s.slow;
        if (el >= SETTLE_LEAVE_MS) {
            leaveWindow(s, out);
        } else if (el >= NUDGE2_MS && !s.nudge2) {
            s.nudge2 = true;
            nudge(s, c, out);
        } else if (el >= NUDGE1_MS && !s.nudge1) {
            s.nudge1 = true;
            boolean breaker = t.botPays() && s.hisItems.isEmpty() && !s.scammer && !s.wary && s.myMesos < t.total();
            if (breaker) {
                out.add(new Act(ActType.PUT_MESOS, null, Map.of(), null, 0, t.total() - s.myMesos));
                s.myMesos = t.total();
                s.stepAt = now;
                say(s, out, SayKey.MESOS_IN, BotTalk.Chan.TRADE, "n", t.total());
            } else {
                nudge(s, c, out);
            }
        }
    }

    private static void lockedTick(Session s, List<Act> out) {
        double el = (s.now - s.phaseAt) / s.slow;
        if (s.hisConfirmed) {
            return;
        }
        if (el >= LOCK_LEAVE_MS) {
            leaveWindow(s, out);
        } else if (el >= LOCK_NUDGE_MS) {
            sayOnce(s, out, SayKey.CONFIRM_PLS, BotTalk.Chan.TRADE);
        }
    }
}
