package server.bot.party;

import client.Character;
import net.server.world.Party;
import net.server.world.PartyCharacter;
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
import java.util.function.Predicate;

/**
 * A party quest led by a bot: now and then bots of the quest's lobby form a party that can finish it and one leads it like a player, or a real
 * player's "join pq" makes them form one around him (BotPqJoin). One run of each kind at a time in the world; what happens inside is the quest's `play`.
 */
public final class BotPqLead {
    /** The quest: its lobby, the NPC's dialogue choice that enters, the most and least players, its time and the way home, the work inside, and the jobs a party cannot do without. */
    record Quest(BotKpq.Pq lobby, int size, int least, long runMs, Play play, List<Predicate<Bot>> duties) {
    }

    interface Play {
        boolean tick(Bot b, Point pos, long now);
    }

    private final Quest q;

    BotPqLead(Quest q) {
        this.q = q;
    }

    static final long GAP_MS = 2 * 60 * 60_000L;   // owner: like Kerning PQ, about every 2 h
    static final long RETRY_MS = 10 * 60_000L;     // behaviour: no party to form or no free lobby, tried again this soon
    static final long FORM_MS = 3 * 60_000L;       // behaviour: the party forms and enters within this, else it breaks up
    static final long GATHER_MS = 60_000L;         // behaviour: back in the lobby he waits this long at most for the party
    static final long STEP_MS = 2000;              // behaviour: a dialogue answer at most this often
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

    private volatile Lead active, joined; // the bot run; a real player's join run
    private long nextAt; // the minute thread's
    /** Tests. */
    void reset() {
        active = null;
        joined = null;
        nextAt = 0;
    }

    Lead active() {
        return active;
    }

    Lead joined() {
        return joined;
    }

    /** The run this bot leads, if any. */
    private Lead of(Character c) {
        Lead l = active;
        if (l != null && !l.done && c != null && l.leader == c.getId()) {
            return l;
        }
        l = joined;
        return l != null && !l.done && c != null && l.leader == c.getId() ? l : null;
    }

    private boolean taken(int id) {
        Lead a = active, j = joined;
        return a != null && !a.done && a.members.contains(id) || j != null && !j.done && j.members.contains(id);
    }

    /** A real player's "join pq" in the lobby's town: lobby bots of his channel make a run that takes him (BotPqJoin). Why not in his words, "" = his run is on, null = started. */
    String join(Character p, Random rnd) {
        Lead j = joined;
        if (j != null && !j.done) {
            if (j.join.player.getId() != p.getId()) {
                return "full rn, try in a bit";
            }
            j.join.reinvite = p.getParty() == null;
            return "";
        }
        String why = BotPqJoin.why(p, q.lobby().minLevel(), q.lobby().tag());
        if (why != null) {
            return why;
        }
        List<Integer> party = pick(rnd, q.size() - 1, p.getClient().getChannel());
        if (party == null) {
            return "not enough ppl for " + q.lobby().tag() + " rn";
        }
        joined = new Lead(party, server.bot.BotClock.now(), new BotPqJoin.Wait(p));
        return null;
    }

    BotPqJoin.Wait waiting(int playerId) {
        Lead j = joined;
        return j != null && !j.done && !j.entered && j.join.player.getId() == playerId ? j.join : null;
    }

    /** Tests: this party's run, formed already. */
    Lead begin(List<Integer> party, long now) {
        Lead l = new Lead(party, now);
        l.invited = true;
        active = l;
        return l;
    }

    /** He leads the bot run now: the life director leaves him alone. */
    public boolean leads(Bot b) {
        return of(b.bot) != null;
    }

    /** Once a minute: a run that is over (or ran too long) is cleared; the next starts GAP_MS after the last one began. */
    public void minute(long now, Random rnd) {
        Lead j = joined;
        if (j != null && (j.done || now - j.startedAt >= (j.entered ? q.runMs() : FORM_MS) + BotPqJoin.SETUP_MS)) {
            if (!j.done) {
                breakUp(j);
            }
            joined = null;
        }
        Lead l = active;
        if (l != null) {
            if (!l.done && now - l.startedAt < q.runMs()) {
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
    List<Integer> pick(Random rnd) {
        return pick(rnd, q.size(), -1);
    }

    /** channel -1 = any. */
    List<Integer> pick(Random rnd, int size, int channel) {
        Map<Integer, List<Bot>> byChannel = new HashMap<>();
        for (int id : q.lobby().members()) {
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

    /** From shuffled lobby bots: one for each duty, then the next ones to its size; the leader one whose duty another covers too (or the first). */
    List<Bot> party(List<Bot> bots) {
        return party(bots, q.size());
    }

    List<Bot> party(List<Bot> bots, int size) {
        if (bots.size() < size) {
            return null;
        }
        List<Bot> out = new ArrayList<>();
        for (Predicate<Bot> duty : q.duties()) {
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
            if (q.duties().stream().allMatch(d -> rest.stream().anyMatch(d))) {
                lead = o;
                break;
            }
        }
        out.remove(lead);
        out.add(0, lead);
        return out;
    }

    /** Standing in the lobby, free, in the level range. */
    boolean fit(Bot b) {
        Character c = b.bot;
        return c != null && c.isAlive() && c.getMapId() == q.lobby().town() && c.getParty() == null && c.getEventInstance() == null
                && c.getLevel() >= q.lobby().minLevel() && c.getLevel() <= q.lobby().maxLevel() && !b.travel.active() && server.bot.shop.BotDeal.free(c);
    }

    /** The leader's tick: true while the run has him this tick (inside the event the quest's own code plays his part). */
    public boolean tick(Bot b, MapleMap map, Point pos, long now) {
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
        return q.play().tick(b, pos, now);
    }

    private boolean form(Lead l, Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (map.getId() != q.lobby().town()) {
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
            return c.getParty().getMembers().size() >= q.least() - (l.join == null ? 0 : 1) || end(l, c); // the script's minPlayers, the player one of them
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
        if (BotLpq.dialog(c, q.lobby().npc())) { // "I want to participate in the party quest."
            step(l, c, 0, now);
            l.asked = true;
            return true;
        }
        if (l.asked) { // the sign said no: no free lobby, or the party is not eligible
            return end(l, c);
        }
        return BotKpq.talk(b, b.kpq, q.lobby().npc(), map, pos, now) || end(l, c);
    }

    /** Back in the lobby (a failed run: its exit map): he waits for the party, then it breaks up. */
    private boolean out(Lead l, Bot b, MapleMap map, long now) {
        Character c = b.bot;
        if (map.getId() != q.lobby().town()) {
            return end(l, c);
        }
        l.gatherAt = l.gatherAt == 0 ? now : l.gatherAt;
        if (!gathered(c) && now - l.gatherAt < GATHER_MS) {
            return true;
        }
        return end(l, c);
    }

    private boolean gathered(Character c) {
        Party p = c.getParty();
        if (p == null) {
            return true;
        }
        for (PartyCharacter pc : p.getMembers()) {
            Character m = pc.getPlayer();
            if (m != null && m != c && m.isLoggedin() && m.getMapId() != q.lobby().town()) {
                return false;
            }
        }
        return true;
    }

    private boolean step(Lead l, Character c, int selection, long now) {
        if (now < l.stepAt) {
            return false;
        }
        l.stepAt = now + STEP_MS;
        scripting.npc.NPCScriptManager.getInstance().action(c.getClient(), (byte) 1, (byte) 1, selection);
        return true;
    }

    private boolean end(Lead l, Character c) {
        Party p = c.getParty();
        if (p != null) {
            Party.leaveParty(p, c.getClient());
        }
        l.done = true;
        return false;
    }

    private void breakUp(Lead l) {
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
