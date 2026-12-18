package server.bot.party;

import client.Character;
import client.inventory.Item;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import server.bot.Bot;
import server.bot.BotRoster;
import server.bot.fight.BotAttack;
import server.bot.fight.BotFight;
import server.bot.fight.BotRanged;
import server.bot.life.BotWorld;
import server.bot.move.BotNav;
import server.bot.move.BotSkillMove;
import server.life.Monster;
import server.maps.MapFactory;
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
 * Ludi PQ with no real player: now and then bots of the Ludibrium lobby (Eos Tower 100th floor) form a party of six and one leads it like a player.
 * The party is never a fixed line-up but always one that can finish: a mage with Teleport (stage 4's Shadow Eyes, stage 5's high room), a thief
 * with Dark Sight (stage 5's golem room) and one whose shot reaches the ledge Ratz (stages 7 and 9); the rest any job of the lobby. One run at a
 * time in the world; inside the leader is BotLpq's, like any bot that leads the event.
 */
public final class BotLpqLead {
    static final long GAP_MS = 2 * 60 * 60_000L;   // owner: like Kerning PQ, about every 2 h
    static final long RETRY_MS = 10 * 60_000L;     // behaviour: no party to form or no free lobby, tried again this soon
    static final long FORM_MS = 3 * 60_000L;       // behaviour: the party forms and enters within this, else it breaks up
    static final long RUN_MS = 50 * 60_000L;       // LudiPQ.js eventTime 45 min and the way home: past this the run is ended
    static final long GATHER_MS = 60_000L;         // behaviour: back in the lobby he waits this long at most for the party
    static final long STEP_MS = 2000;              // behaviour: a dialogue answer at most this often
    static final int SIZE = 6;                     // LudiPQ.js maxPlayers: a death (which drops a player out) still leaves minPlayers
    private static final int[] SNIPE_MAPS = {922010700, 922010900}; // the stages whose Ratz stand on a ledge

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
    private static volatile int shotPx = -1;

    private BotLpqLead() {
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

    /** A real player's "join pq" on Eos Tower's 100th floor: lobby bots of his channel make a run that takes him (BotPqJoin). Why not in his words, "" = his run is on, null = started. */
    static String join(Character p, Random rnd) {
        Lead j = joined;
        if (j != null && !j.done) {
            if (j.join.player.getId() != p.getId()) {
                return "full rn, try in a bit";
            }
            j.join.reinvite = p.getParty() == null;
            return "";
        }
        String why = BotPqJoin.why(p, BotLpq.MIN_LEVEL, "lpq");
        if (why != null) {
            return why;
        }
        List<Integer> party = pick(rnd, SIZE - 1, p.getClient().getChannel());
        if (party == null) {
            return "not enough ppl for lpq rn";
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

    /** A party of lobby bots on one channel that can finish, the leader first; null when no channel has one. */
    static List<Integer> pick(Random rnd) {
        return pick(rnd, SIZE, -1);
    }

    /** channel -1 = any. */
    static List<Integer> pick(Random rnd, int size, int channel) {
        Map<Integer, List<Bot>> byChannel = new HashMap<>();
        for (int id : BotLpq.LOBBY.members()) {
            Bot b = BotRoster.BOTS.get(id);
            if (b != null && fit(b) && !taken(id) && (channel < 0 || b.bot.getClient().getChannel() == channel)) {
                byChannel.computeIfAbsent(b.bot.getClient().getChannel(), k -> new ArrayList<>()).add(b);
            }
        }
        for (List<Bot> bots : byChannel.values()) {
            bots.sort(java.util.Comparator.comparingInt(o -> o.bot.getId()));
            Collections.shuffle(bots, rnd);
            List<Bot> party = party(bots, size);
            if (party == null && channel >= 0 && bots.size() >= size) { // a player's run: he may cover the missing duty himself
                party = bots.subList(0, size);
            }
            if (party != null) {
                List<Integer> ids = new ArrayList<>();
                party.forEach(o -> ids.add(o.bot.getId()));
                return List.copyOf(ids);
            }
        }
        return null;
    }

    /** From shuffled lobby bots: the first mage, Dark Sight thief and shooter, then the next ones to six; the leader one whose duty another covers too (or the first). */
    static List<Bot> party(List<Bot> bots) {
        return party(bots, SIZE);
    }

    static List<Bot> party(List<Bot> bots, int size) {
        if (bots.size() < size) {
            return null;
        }
        List<Bot> out = new ArrayList<>();
        for (java.util.function.Predicate<Bot> duty : duties()) {
            if (out.stream().noneMatch(duty)) {
                Bot o = bots.stream().filter(duty).filter(x -> !out.contains(x)).findFirst().orElse(null);
                if (o == null) {
                    return null;
                }
                out.add(o);
            }
        }
        for (Bot o : bots) {
            if (out.size() < size && !out.contains(o)) {
                out.add(o);
            }
        }
        Bot lead = out.get(out.size() - 1);
        for (Bot o : out) {
            List<Bot> rest = new ArrayList<>(out);
            rest.remove(o);
            if (duties().stream().allMatch(d -> rest.stream().anyMatch(d))) {
                lead = o;
                break;
            }
        }
        out.remove(lead);
        out.add(0, lead);
        return out;
    }

    private static List<java.util.function.Predicate<Bot>> duties() {
        return List.of(o -> BotSkillMove.teleportRange(o.bot) > 0, o -> BotLpq.darkSight(o.bot), BotLpqLead::shooter);
    }

    /** His shot reaches a ledge Ratz from the nearest floor he gets to, at least when it walks to the ledge's near end. */
    static boolean shooter(Bot b) {
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        return BotAttack.family(b.bot.getJob().getId(), wid) == BotRanged.INSTANCE && BotRanged.basicRangePx(b.bot, BotFight.weaponType(wid)) >= shotPx();
    }

    /** The longest gap from a floor anyone gets to (walking, a running jump, off a rope's top) to the near end of a ledge a Ratz stands on, over the snipe stages. */
    static int shotPx() {
        int px = shotPx;
        if (px < 0) {
            px = 0;
            for (int id : SNIPE_MAPS) {
                px = Math.max(px, gap(MapFactory.loadMapFromWz(id, 0, 1, null)));
            }
            shotPx = px;
        }
        return px;
    }

    static int gap(MapleMap m) {
        BotNav nav = BotNav.of(m);
        Portal st = m.getPortal("st00");
        int start = nav == null || st == null ? -1 : nav.platformAt(st.getPosition());
        if (start < 0) {
            return 0;
        }
        List<BotLpqReach.Hop> hops = BotLpqReach.leaps(m, nav, 100, 100);
        int apex = BotLpq.apex(m, nav, start, 100, 100), worst = 0;
        for (Monster mob : m.getAllMonsters()) {
            int ledge = nav.platformAt(mob.getPosition());
            if (ledge < 0 || ledge == start || nav.bfs(start).containsKey(ledge)) {
                continue;
            }
            BotNav.Plat l = nav.plats.get(ledge);
            int best = Integer.MAX_VALUE;
            for (BotNav.Plat p : nav.plats.values()) {
                int dy = p.y() - l.y();
                if (dy < 0 || dy > apex || p.id() == ledge || BotLpqReach.route(nav, hops, start, p.id()) == null) {
                    continue;
                }
                int dx = l.x1() > p.x2() ? l.x1() - p.x2() : p.x1() > l.x2() ? p.x1() - l.x2() : 0;
                best = Math.min(best, dx);
            }
            if (best < Integer.MAX_VALUE) {
                worst = Math.max(worst, best);
            }
        }
        return worst;
    }

    /** Standing in the lobby, free, in the level range. */
    static boolean fit(Bot b) {
        Character c = b.bot;
        return c != null && c.isAlive() && c.getMapId() == BotLpq.TOWN && c.getParty() == null && c.getEventInstance() == null
                && c.getLevel() >= BotLpq.MIN_LEVEL && c.getLevel() <= BotLpq.MAX_LEVEL && !b.travel.active() && server.bot.shop.BotDeal.free(c);
    }

    /** The leader's tick: true while the run has him this tick (inside the event BotLpq plays his part). */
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
        if (c.getEventInstance() == null) {
            return l.entered ? out(l, b, map, now) : form(l, b, map, pos, now);
        }
        l.entered = true;
        return BotLpq.tick(b, pos, now);
    }

    private static boolean form(Lead l, Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (map.getId() != BotLpq.TOWN) {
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
            return c.getParty().getMembers().size() >= SIZE - 1 - (l.join == null ? 0 : 1) || end(l, c); // LudiPQ.js minPlayers, the player one of them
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
        if (BotLpq.dialog(c, BotLpq.ENTRY)) { // "I want to participate in the party quest."
            step(l, c, 0, now);
            l.asked = true;
            return true;
        }
        if (l.asked) { // the sign said no: no free lobby, or the party is not eligible
            return end(l, c);
        }
        return BotKpq.talk(b, b.kpq, BotLpq.ENTRY, map, pos, now) || end(l, c);
    }

    /** Back in the lobby (Arturo sends each home, a failed run its exit map): he waits for the party, then it breaks up. */
    private static boolean out(Lead l, Bot b, MapleMap map, long now) {
        Character c = b.bot;
        if (map.getId() != BotLpq.TOWN) {
            return end(l, c);
        }
        l.gatherAt = l.gatherAt == 0 ? now : l.gatherAt;
        if (!gathered(c) && now - l.gatherAt < GATHER_MS) {
            return true;
        }
        return end(l, c);
    }

    private static boolean gathered(Character c) {
        Party p = c.getParty();
        if (p == null) {
            return true;
        }
        for (PartyCharacter pc : p.getMembers()) {
            Character m = pc.getPlayer();
            if (m != null && m != c && m.isLoggedin() && m.getMapId() != BotLpq.TOWN) {
                return false;
            }
        }
        return true;
    }

    private static boolean step(Lead l, Character c, int selection, long now) {
        if (now < l.stepAt) {
            return false;
        }
        l.stepAt = now + STEP_MS;
        scripting.npc.NPCScriptManager.getInstance().action(c.getClient(), (byte) 1, (byte) 1, selection);
        return true;
    }

    private static boolean end(Lead l, Character c) {
        Party p = c.getParty();
        if (p != null) {
            Party.leaveParty(p, c.getClient());
        }
        l.done = true;
        return false;
    }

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
