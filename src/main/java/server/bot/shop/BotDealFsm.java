package server.bot.shop;

import server.bot.BotTalk;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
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
        NAME_ITEM, ASK_PRICE, OFFER, ACCEPT, REJECT, ASK_SHOW, ASK_WHAT, ADD_ITEM, DROP_ITEM, SET_QTY, SWAP, ASK_GIFT, BEG_MESOS,
        TRUST_FIRST, INVITE_ME, WHERE, WAIT, CANCEL, THANKS, CHITCHAT, UNCLEAR
    }

    public enum SayKey {
        ASK_WHAT, ASK_WHICH, LIST, QUOTE, NAME_AND_BID, COUNTER, FINAL, HOLD, ACCEPT, ACCEPT_AGAIN, DECLINE_PRICE, NOT_WANTED, NOT_HAVE, CANT_TRADE_THAT,
        DESCRIBE, IN_WINDOW, PUT_ITEM_PLS, MESOS_IN, SHORT_MESOS, WRONG_ITEM, CONFIRM_PLS, SOLD_ALREADY, INV_FULL_ME, INV_FULL_YOU, BROKE, CANT_HOLD,
        CAP_LV15, TAX_NOTE, BUSY, QUEUE, SAFE_MOVE, MEET_HERE, OMW, CC, SCAM_NO, BEG_NO, GIFT_GIVE, GIFT_THANKS, THANKS_DONE, STILL_WANT, IDLE_PING,
        BYE_IDLE, K, K_BYE, PC_ANSWER, PC_UNSURE, TYPO_CHECK, UNCLEAR, SHOP_FIRM, SHOP_RELIST, SHOP_ASK_LOWER,
        HAVE, SHORT_QTY, IN_SHOP, HELD, UNIQUE_HELD, DUNNO, OVERPUT, ASK_STATS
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

    /** One input. TEXT carries intent, slots and chan; window events carry itemId, qty, mesos; WINDOW_CLOSED carries cause; TICK only at (ms). */
    public record Event(Kind kind, long at, Intent intent, Slots slots, BotTalk.Chan chan, Cause cause, int itemId, int qty, long mesos) {
        public static Event text(long at, Intent intent, Slots slots, BotTalk.Chan chan) {
            return new Event(Kind.TEXT, at, intent, slots, chan, null, 0, 0, 0);
        }

        public static Event of(Kind kind, long at) {
            return new Event(kind, at, null, null, null, null, 0, 0, 0);
        }

        public static Event windowClosed(long at, Cause cause) {
            return new Event(Kind.WINDOW_CLOSED, at, null, null, null, cause, 0, 0, 0);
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

    /** One item of the deal; unit numbers are the frozen bounds. */
    public static final class Line {
        public int itemId;
        public int qty;
        public long unitOpen, unitLimit;
        public String statSig;
    }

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

        public Session(int bot, int partner) {
            this.bot = bot;
            this.partner = partner;
        }
    }

    private BotDealFsm() {
    }

    public static List<Act> step(Session s, Event e) {
        return List.of();
    }
}
