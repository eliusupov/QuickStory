package server.bot.party;

import client.Character;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import scripting.event.EventInstanceManager;
import scripting.npc.NPCConversationManager;
import scripting.npc.NPCScriptManager;
import server.bot.Bot;
import server.bot.BotRoster;
import server.bot.life.BotTravel;
import server.bot.life.BotWorld;
import server.bot.move.BotNav;
import server.life.NPC;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapleMap;
import server.maps.Portal;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Kerning PQ with no real player: now and then bots of the Kerning lobby form a party and one of them leads it like a player
 * (Lakelis, Cloto's passes and checks, the portals, the bonus, Nella out). One run at a time in the whole world, so bots
 * hold at most one of a channel's lobbies. The members play it as under a real leader (BotKpq, BotKpqPuzzle).
 */
public final class BotKpqLead {
    static final long GAP_MS = 2 * 60 * 60_000L;   // owner: 12 bot-only runs a day across the world
    static final long RETRY_MS = 10 * 60_000L;     // behaviour: no party to form or no free lobby, tried again this soon
    static final long FORM_MS = 3 * 60_000L;       // behaviour: the party forms and enters within this, else it breaks up
    static final long RUN_MS = 50 * 60_000L;       // KerningPQ.js eventTime (30 min), the bonus and the way out: past this the run is ended
    static final long BONUS_MS = 2 * 60_000L;      // behaviour: the bonus is hunted this long once all are in
    static final long BONUS_MAX_MS = 5 * 60_000L;  // behaviour: a member who never takes his prize is not waited for longer
    static final long GATHER_MS = 60_000L;         // behaviour: on the way out he waits this long at most for the party to catch up
    static final long SETTLE_MS = 2000;            // behaviour: the three stand in a combo this long before he checks with Cloto
    static final long STEP_MS = 2000;              // behaviour: a dialogue answer or a portal try at most this often
    static final int MAX_LEVEL = 35;               // owner: bot-only runs are for the lobby's levels, up to 35
    static final int NELLA = 9020002, EXIT_MAP = 103000890; // 9020002.js, KerningPQ.js exitMap

    static final class Lead {
        final int leader;
        final List<Integer> members;
        final long startedAt;
        final BotPqJoin.Wait join; // a real player's "join pq" run, else null
        volatile boolean done, entered;
        boolean released, invited, asked;
        long stepAt, readySince, bonusAt, allInAt, gatherAt;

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

    private BotKpqLead() {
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

    /** A real player's "join pq" in Kerning City: lobby bots of his channel make a run that takes him (BotPqJoin). Why not in his words, "" = his run is on, null = started. */
    static String join(Character p, Random rnd) {
        Lead j = joined;
        if (j != null && !j.done) {
            if (j.join.player.getId() != p.getId()) {
                return "full rn, try in a bit";
            }
            j.join.reinvite = p.getParty() == null;
            return "";
        }
        String why = BotPqJoin.why(p, BotKpq.script().minLevel(), "kpq");
        if (why != null) {
            return why;
        }
        List<Integer> party = pick(rnd, BotKpq.script().maxPlayers() - 1, p.getClient().getChannel());
        if (party == null) {
            return "not enough ppl for kpq rn";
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
        return pick(rnd, BotKpq.script().maxPlayers(), -1);
    }

    /** channel -1 = any. */
    static List<Integer> pick(Random rnd, int size, int channel) {
        Map<Integer, List<Integer>> byChannel = new HashMap<>();
        for (int id : BotKpq.lobby()) {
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

    /** Standing in Kerning City, free, in the level range. */
    static boolean fit(Bot b) {
        Character c = b.bot;
        return c != null && c.isAlive() && c.getMapId() == BotKpq.kerning() && c.getParty() == null && c.getEventInstance() == null
                && c.getLevel() >= BotKpq.script().minLevel() && c.getLevel() <= MAX_LEVEL && !b.travel.active() && server.bot.shop.BotDeal.free(c);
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
        return stage(l, b, eim, map, pos, now) || BotKpqPuzzle.area(eim, map, c.getId()) == null; // in the event nothing but the run moves him (the puzzle, for his own area)
    }

    // ---- Kerning City ----

    private static boolean form(Lead l, Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (map.getId() != BotKpq.kerning()) {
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
            return c.getParty().getMembers().size() >= BotKpq.script().minPlayers() - (l.join == null ? 0 : 1) || end(l, c);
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
        if (dialog(c, BotKpq.LAKELIS)) { // "I want to participate in the party quest."
            step(l, c, 0, now);
            l.asked = true;
            return true;
        }
        if (l.asked) { // Lakelis said no: no free lobby, or the party is not eligible
            return end(l, c);
        }
        return BotKpq.talk(b, b.kpq, BotKpq.LAKELIS, map, pos, now) || end(l, c);
    }

    // ---- the stages ----

    private static boolean stage(Lead l, Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now) {
        BotKpq.Script s = BotKpq.script();
        int stage = map.getId() - s.firstMap() + 1, last = s.bonusMap() - s.firstMap();
        if (stage < 1 || stage > last + 1) {
            return false;
        }
        BotKpq.arrived(b.kpq, map.getId());
        b.kpq.hunt = false;
        if (stage == last + 1) {
            return bonus(l, b, eim, map, pos, now);
        }
        boolean cleared = eim.getProperty(stage + "stageclear") != null;
        if (stage == last) {
            return cleared ? BotKpq.reward(b, b.kpq, map, pos, now) || leave(l, b, map, pos, now) : passes(b, map, pos, now, s.passes());
        }
        if (cleared) {
            return BotKpqPuzzle.tick(b, map, pos) || portal(l, b, map, pos, now); // off the rope first
        }
        return stage == 1 ? passes(b, map, pos, now, eim.getPlayerCount() - 1) : puzzle(l, b, eim, map, pos, now, stage);
    }

    /** Stages 1 and 5: he hunts with the party (owner) until it holds the passes, then waits by Cloto, picks up those dropped for him and hands them in. */
    private static boolean passes(Bot b, MapleMap map, Point pos, long now, int need) {
        Character c = b.bot;
        if (c.getItemQuantity(BotKpq.PASS, false) >= need) {
            return BotKpq.talk(b, b.kpq, BotKpq.CLOTO, map, pos, now);
        }
        MapItem pass = dropped(b, map, pos);
        if (pass != null) {
            b.engage.fight(map, pos, now, null, pass, true);
            return true;
        }
        if (!BotKpq.gathered(b, c, map, BotKpq.PASS, need) && BotKpq.hunt(b, b.kpq, map, pos, now, id -> id == BotKpq.PASS, false)) { // his kills' coupons lie for the others
            return true;
        }
        return byCloto(b, map, pos);
    }

    /** Stages 2-4: Cloto's first word draws the answer; then he checks each combo the party stands in (BotKpqPuzzle searches them). */
    private static boolean puzzle(Lead l, Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now, int stage) {
        if (eim.getProperty("stg" + stage + "Property") == null) {
            return BotKpq.talk(b, b.kpq, BotKpq.CLOTO, map, pos, now);
        }
        NPC cloto = BotTravel.npc(b.bot, BotKpq.CLOTO);
        boolean onScreen = cloto != null && BotTravel.clickable(pos, cloto.getPosition());
        if (BotKpqPuzzle.ready(eim, map)) {
            l.readySince = l.readySince == 0 ? now : l.readySince;
            if (onScreen && now - l.readySince >= SETTLE_MS) {
                l.readySince = 0;
                return BotKpq.talk(b, b.kpq, BotKpq.CLOTO, map, pos, now);
            }
        } else {
            l.readySince = 0;
        }
        if (BotKpqPuzzle.area(eim, map, b.bot.getId()) != null) { // the party is short: he stands in an area himself
            return false;
        }
        return byCloto(b, map, pos);
    }

    private static boolean portal(Lead l, Bot b, MapleMap map, Point pos, long now) {
        Portal p = map.getPortal("next00");
        if (p == null) {
            return false;
        }
        Point at = p.getPosition();
        if (Math.abs(pos.x - at.x) > BotTravel.REACH_X / 2 || Math.abs(pos.y - at.y) > BotTravel.REACH_Y) {
            if (!b.move.inMotion()) {
                b.move.go(map, pos, at, BotTravel.REACH_X / 4);
            }
            return true;
        }
        if (now >= l.stepAt) {
            l.stepAt = now + STEP_MS;
            BotTravel.changeMap(b.bot, p.getName());
        }
        return true;
    }

    /** The bonus: hunt while all take their prize and a while after, then out through Nella. */
    private static boolean bonus(Lead l, Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now) {
        l.bonusAt = l.bonusAt == 0 ? now : l.bonusAt;
        if (l.allInAt == 0 && all(eim.getPlayers(), map.getId())) {
            l.allInAt = now;
        }
        if (l.allInAt != 0 && now - l.allInAt >= BONUS_MS || now - l.bonusAt >= BONUS_MAX_MS) {
            return leave(l, b, map, pos, now);
        }
        BotKpq.hunt(b, b.kpq, map, pos, now, id -> true, false);
        return true;
    }

    private static boolean all(List<Character> players, int mapId) {
        for (Character p : players) {
            if (p.getMapId() != mapId) {
                return false;
            }
        }
        return true;
    }

    // ---- the way out ----

    /** Out of the event: from Nella's exit map back to Kerning City, each time once the party caught up; there the party breaks up. */
    private static boolean out(Lead l, Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (map.getId() != EXIT_MAP && map.getId() != BotKpq.kerning()) { // the run broke off somewhere else
            return end(l, c);
        }
        l.gatherAt = l.gatherAt == 0 ? now : l.gatherAt;
        if (!gathered(c, map.getId()) && now - l.gatherAt < GATHER_MS) {
            return true;
        }
        if (map.getId() == BotKpq.kerning()) {
            return end(l, c);
        }
        if (leave(l, b, map, pos, now)) {
            return true;
        }
        return end(l, c);
    }

    /** Every member online is on this map (or left the party). */
    private static boolean gathered(Character c, int mapId) {
        Party p = c.getParty();
        if (p == null) {
            return true;
        }
        for (PartyCharacter pc : p.getMembers()) {
            Character m = pc.getPlayer();
            if (m != null && m != c && m.isLoggedin() && m.getMapId() != mapId) {
                return false;
            }
        }
        return true;
    }

    /** Nella: "yes" to leaving (the bonus, a failed prize) or "next" on the exit map; false when she is not here. */
    private static boolean leave(Lead l, Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (dialog(c, NELLA)) {
            if (step(l, c, 0, now)) {
                l.gatherAt = 0;
            }
            return true;
        }
        return BotKpq.talk(b, b.kpq, NELLA, map, pos, now);
    }

    /** Stands within a click of Cloto. */
    private static boolean byCloto(Bot b, MapleMap map, Point pos) {
        NPC cloto = BotTravel.npc(b.bot, BotKpq.CLOTO);
        if (cloto == null) {
            return false;
        }
        Point at = cloto.getPosition();
        if (!b.move.inMotion() && !b.move.go(map, pos, at, TALK_STOP_X)) {
            b.move.idle(map, pos, at);
        }
        return true;
    }

    private static final int TALK_STOP_X = 60; // as BotKpq's walk to an NPC

    /** The nearest pass a teammate dropped that he can walk to (the leader's tick only: one bot in the world). */
    private static MapItem dropped(Bot b, MapleMap map, Point pos) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformOf(b.body.phys, pos);
        Map<Integer, BotNav.Edge> reach = here < 0 ? Map.of() : nav.bfs(here);
        MapItem best = null;
        double bestD = Double.MAX_VALUE;
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == BotKpq.PASS && it.isPlayerDrop() && it.getDropper() != b.bot) {
                int p = nav == null ? -1 : nav.platformAt(it.getPosition());
                double d = it.getPosition().distance(pos);
                if ((nav == null || p == here || reach.containsKey(p)) && d < bestD) {
                    best = it;
                    bestD = d;
                }
            }
        }
        return best;
    }

    /** He talks to this NPC now. */
    private static boolean dialog(Character c, int npcId) {
        NPCConversationManager cm = c.getClient().getCM();
        return cm != null && cm.getNpc() == npcId;
    }

    /** The client's answer to the open dialogue (next / yes / the first option); true when sent now. */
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
