package server.bot.party;

import client.Character;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import scripting.event.EventInstanceManager;
import scripting.npc.NPCConversationManager;
import scripting.npc.NPCScriptManager;
import server.bot.Bot;
import server.bot.BotRoster;
import server.bot.life.BotWorld;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Henesys PQ with no real player: now and then bots of the Henesys Park lobby form a party and one leads it like a player (Tory, the seeds,
 * Growlie's ten cakes, Tory's prize). One run at a time in the world; the members play it as under a real leader (BotHpq).
 */
public final class BotHpqLead {
    static final long GAP_MS = 2 * 60 * 60_000L;   // owner: like Kerning PQ, about every 2 h
    static final long RETRY_MS = 10 * 60_000L;     // behaviour: no party to form or no free lobby, tried again this soon
    static final long FORM_MS = 3 * 60_000L;       // behaviour: the party forms and enters within this, else it breaks up
    static final long RUN_MS = 25 * 60_000L;       // HenesysPQ.js eventTime (10 min) and the way out: past this the run is ended
    static final long GATHER_MS = 60_000L;         // behaviour: back in the park he waits this long at most for the party
    static final long STEP_MS = 2000;              // behaviour: a dialogue answer at most this often
    static final int SIZE = 4;                     // owner: as Kerning PQ's bot runs (HenesysPQ.js takes 3-6)

    static final class Lead {
        final int leader;
        final List<Integer> members;
        final long startedAt;
        final BotPqJoin.Wait join; // a real player's "join pq" run, else null
        volatile boolean done, entered;
        boolean released, invited, asked;
        long stepAt, gatherAt;

        Lead(List<Integer> party, long now) {
            this(party, now, null);
        }

        Lead(List<Integer> party, long now, BotPqJoin.Wait join) {
            this.leader = party.get(0);
            this.members = List.copyOf(party);
            this.startedAt = now;
            this.join = join;
        }
    }

    private static volatile Lead active, joined; // the bot run; a real player's join run
    private static long nextAt; // the minute thread's

    private BotHpqLead() {
    }

    /** Tests. */
    static void reset() {
        active = null;
        joined = null;
        nextAt = 0;
    }

    static Lead active() {
        return active;
    }

    static Lead joined() {
        return joined;
    }

    /** The run this bot leads, if any. */
    private static Lead of(Character c) {
        Lead l = active;
        if (l != null && !l.done && c != null && l.leader == c.getId()) {
            return l;
        }
        l = joined;
        return l != null && !l.done && c != null && l.leader == c.getId() ? l : null;
    }

    private static boolean taken(int id) {
        Lead a = active, j = joined;
        return a != null && !a.done && a.members.contains(id) || j != null && !j.done && j.members.contains(id);
    }

    /** A real player's "join pq" in Henesys Park: lobby bots of his channel make a run that takes him (BotPqJoin). Why not in his words, "" = his run is on, null = started. */
    static String join(Character p, Random rnd) {
        Lead j = joined;
        if (j != null && !j.done) {
            if (j.join.player.getId() != p.getId()) {
                return "full rn, try in a bit";
            }
            j.join.reinvite = p.getParty() == null;
            return "";
        }
        String why = BotPqJoin.why(p, BotHpq.MIN_LEVEL, "hpq");
        if (why != null) {
            return why;
        }
        List<Integer> party = pick(rnd, SIZE - 1, p.getClient().getChannel());
        if (party == null) {
            return "not enough ppl for hpq rn";
        }
        joined = new Lead(party, server.bot.BotClock.now(), new BotPqJoin.Wait(p));
        return null;
    }

    static BotPqJoin.Wait waiting(int playerId) {
        Lead j = joined;
        return j != null && !j.done && !j.entered && j.join.player.getId() == playerId ? j.join : null;
    }

    /** Tests: this party's run, formed already. */
    static Lead begin(List<Integer> party, long now) {
        Lead l = new Lead(party, now);
        l.invited = true;
        active = l;
        return l;
    }

    /** He leads the bot run now: the life director leaves him alone. */
    public static boolean leads(Bot b) {
        return of(b.bot) != null;
    }

    /** Once a minute: a run that is over (or ran too long) is cleared; the next starts GAP_MS after the last one began. */
    public static void minute(long now, Random rnd) {
        Lead j = joined;
        if (j != null && (j.done || now - j.startedAt >= (j.entered ? RUN_MS : FORM_MS) + BotPqJoin.SETUP_MS)) {
            if (!j.done) {
                breakUp(j);
            }
            joined = null;
        }
        Lead l = active;
        if (l != null) {
            if (!l.done && now - l.startedAt < RUN_MS) {
                return;
            }
            if (!l.done) {
                breakUp(l);
            }
            active = null;
            nextAt = l.startedAt + (l.entered ? GAP_MS : RETRY_MS);
            return;
        }
        if (nextAt == 0) { // after a start: within one gap, not at once
            nextAt = now + (long) (rnd.nextDouble() * GAP_MS);
            return;
        }
        if (now < nextAt) {
            return;
        }
        List<Integer> party = pick(rnd);
        if (party == null) {
            nextAt = now + RETRY_MS;
            return;
        }
        active = new Lead(party, now);
    }

    /** A full party of lobby bots on one channel, the leader first; null when no channel has enough. */
    static List<Integer> pick(Random rnd) {
        return pick(rnd, SIZE, -1);
    }

    /** channel -1 = any. */
    static List<Integer> pick(Random rnd, int size, int channel) {
        Map<Integer, List<Integer>> byChannel = new HashMap<>();
        for (int id : BotHpq.LOBBY.members()) {
            Bot b = BotRoster.BOTS.get(id);
            if (b != null && fit(b) && !taken(id) && (channel < 0 || b.bot.getClient().getChannel() == channel)) {
                byChannel.computeIfAbsent(b.bot.getClient().getChannel(), k -> new ArrayList<>()).add(id);
            }
        }
        for (List<Integer> ids : byChannel.values()) {
            if (ids.size() >= size) {
                Collections.sort(ids);
                Collections.shuffle(ids, rnd);
                return List.copyOf(ids.subList(0, size));
            }
        }
        return null;
    }

    /** Standing in Henesys Park, free, in the level range. */
    static boolean fit(Bot b) {
        Character c = b.bot;
        return c != null && c.isAlive() && c.getMapId() == BotHpq.PARK && c.getParty() == null && c.getEventInstance() == null
                && c.getLevel() >= BotHpq.MIN_LEVEL && c.getLevel() <= BotHpq.MAX_LEVEL && !b.travel.active() && server.bot.shop.BotDeal.free(c);
    }

    /** The leader's tick: true while the run has him this tick. */
    public static boolean tick(Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        Lead l = of(c);
        if (l == null) {
            return false;
        }
        if (!l.released) {
            l.released = true;
            BotWorld.release(b);
            b.travel.cancel();
        }
        if (!c.isAlive() || b.body == null) {
            return false;
        }
        EventInstanceManager eim = c.getEventInstance();
        if (eim == null) {
            return l.entered ? out(l, b, map, pos, now) : form(l, b, map, pos, now);
        }
        l.entered = true;
        BotKpq.arrived(b.kpq, map.getId());
        b.kpq.hunt = false;
        switch (map.getId()) {
            case BotHpq.STAGE -> stage(l, b, eim, map, pos, now);
            case BotHpq.BONUS -> BotKpq.hunt(b, b.kpq, map, pos, now, id -> true, false);
            case BotHpq.CLEAR, BotHpq.OUT -> BotHpq.prize(b, b.kpq, map, pos, now);
            default -> {
                return false;
            }
        }
        return true; // in the event nothing but the run moves him
    }

    private static boolean form(Lead l, Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (map.getId() != BotHpq.PARK) {
            return end(l, c);
        }
        if (!l.invited) {
            l.invited = true;
            if (c.getParty() != null || !Party.createParty(c, true)) {
                return end(l, c);
            }
            int partyId = c.getParty().getId();
            for (int id : l.members) {
                Bot m = id == c.getId() ? null : BotRoster.BOTS.get(id);
                if (m != null && fit(m) && m.bot.getClient().getChannel() == c.getClient().getChannel()) {
                    Party.joinParty(m.bot, partyId, true);
                }
            }
            return c.getParty().getMembers().size() >= 3 - (l.join == null ? 0 : 1) || end(l, c); // HenesysPQ.js minPlayers, the player one of them
        }
        if (l.join != null) {
            int s = BotPqJoin.step(l.join, b, now);
            if (s != BotPqJoin.GO) {
                return s == BotPqJoin.WAIT || end(l, c);
            }
        }
        if (now - (l.join == null ? l.startedAt : l.join.readyAt) > FORM_MS) {
            return end(l, c);
        }
        if (dialog(c, BotHpq.TORY)) { // "I want to participate in the party quest."
            step(l, c, 0, now);
            l.asked = true;
            return true;
        }
        if (l.asked) { // Tory said no: no free lobby, or the party is not eligible
            return end(l, c);
        }
        return BotKpq.talk(b, b.kpq, BotHpq.TORY, map, pos, now) || end(l, c);
    }

    /** The seeds as any member; once the bunny is out he gathers the cakes and takes ten to Growlie. */
    private static void stage(Lead l, Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (!BotHpq.bunny(eim)) {
            BotHpq.seeds(b, b.kpq, map, pos, now);
            return;
        }
        if (c.getItemQuantity(BotHpq.CAKE, false) < BotHpq.CAKES) {
            BotKpq.hunt(b, b.kpq, map, pos, now, id -> id == BotHpq.CAKE, true);
            return;
        }
        if (dialog(c, BotHpq.GROWLIE)) { // "I have brought Moon Bunny's Rice Cake.", then his thanks
            step(l, c, 1, now);
            return;
        }
        BotKpq.talk(b, b.kpq, BotHpq.GROWLIE, map, pos, now);
    }

    /** Out of the event: Tommy's exile map sends him home; in the park he waits for the party, then it breaks up. */
    private static boolean out(Lead l, Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (map.getId() == BotHpq.FAILED) {
            return BotHpq.tick(b, pos, now);
        }
        if (map.getId() != BotHpq.PARK) {
            return end(l, c);
        }
        l.gatherAt = l.gatherAt == 0 ? now : l.gatherAt;
        if (!gathered(c) && now - l.gatherAt < GATHER_MS) {
            return true;
        }
        return end(l, c);
    }

    /** Every member online is in the park (or left the party). */
    private static boolean gathered(Character c) {
        Party p = c.getParty();
        if (p == null) {
            return true;
        }
        for (PartyCharacter pc : p.getMembers()) {
            Character m = pc.getPlayer();
            if (m != null && m != c && m.isLoggedin() && m.getMapId() != BotHpq.PARK) {
                return false;
            }
        }
        return true;
    }

    private static boolean dialog(Character c, int npcId) {
        NPCConversationManager cm = c.getClient().getCM();
        return cm != null && cm.getNpc() == npcId;
    }

    /** The client's answer to the open dialogue (next / yes / an option); true when sent now. */
    private static boolean step(Lead l, Character c, int selection, long now) {
        if (now < l.stepAt) {
            return false;
        }
        l.stepAt = now + STEP_MS;
        NPCScriptManager.getInstance().action(c.getClient(), (byte) 1, (byte) 1, selection);
        return true;
    }

    /** The run is over: he leaves the party (a leader leaving breaks it up) and all go back to their own lives. */
    private static boolean end(Lead l, Character c) {
        Party p = c.getParty();
        if (p != null) {
            Party.leaveParty(p, c.getClient());
        }
        l.done = true;
        return false;
    }

    /** A run that ran past RUN_MS: its party is broken up from outside. */
    private static void breakUp(Lead l) {
        for (int id : l.members) {
            Bot m = BotRoster.BOTS.get(id);
            Character c = m == null ? null : m.bot;
            Party p = c == null ? null : c.getParty();
            if (p != null && p.getLeaderId() == l.leader) {
                Party.leaveParty(p, c.getClient());
            }
        }
        l.done = true;
    }
}
