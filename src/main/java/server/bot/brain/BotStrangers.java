package server.bot.brain;

import client.Character;
import net.server.world.Party;
import client.command.commands.gm2.ReachCommand;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotTalk;
import server.bot.life.BotWorld;
import server.maps.MapleMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Real players around him: shy on arrival, told to leave, avoided maps, called over. */
public final class BotStrangers {
    private static final int SHY_IDLE_MS = 5000; // behaviour: arriving among strangers he waits this long, then moves on
    private static final long AVOID_MS = 1_800_000; // behaviour: a map he was told to leave (or found crowded) is skipped this long

    private final Bot b;
    private final Map<Integer, Integer> avoidBy = new ConcurrentHashMap<>(); // map id -> player who told him to leave it
    public final java.util.Set<Integer> told = ConcurrentHashMap.newKeySet(); // real players who instructed him since he reached this map
    public int arrivedMap;
    private long arrivedAt;
    private boolean shyHere; // he arrived among real players who had not asked for him

    public BotStrangers(Bot b) {
        this.b = b;
    }

    /** Solo among strangers for SHY_IDLE_MS: this map is dropped, BotSolo picks another. */
    public void shyIdle(MapleMap map, Character lead, long now) {
        if (shyHere && lead == null && !b.travel.active() && now - arrivedAt >= SHY_IDLE_MS && shy(map, lead)) {
            avoidMap(map, 0, now); // solo among strangers: BotSolo picks another map
        }
    }

    public void arrive(MapleMap map, long now) {
        BotEvents.emit(b.bot, BotEvents.Kind.MAP, arrivedMap, b.via, 0, 0);
        b.via = BotEvents.Via.PORTAL.ordinal();
        arrivedMap = map.getId();
        arrivedAt = now;
        told.clear();
        b.camp.partyPlat = -1;
        shyHere = !around(map, true).isEmpty();
    }

    /** Real players (not bots) on the map who are not his leader or party: with `consent` false also those who instructed him. */
    public List<Character> around(MapleMap map, boolean consent) {
        Character lead = b.leader();
        List<Character> out = new ArrayList<>();
        for (Character p : map.getAllPlayers()) {
            if (p != b.bot && !(p.getClient() instanceof BotClient) && p != lead && !b.bot.isPartyMember(p) && !(consent && told.contains(p.getId()))) {
                out.add(p);
            }
        }
        return out;
    }

    /** He arrived among real players who have not asked for him, and they are still there: he does not fight (his leader on the map is who he plays for). */
    public boolean shy(MapleMap map, Character lead) {
        if (shyHere && around(map, true).isEmpty()) {
            shyHere = false;
        }
        return shyHere && !(lead != null && lead.getMap() == map);
    }

    private void avoidMap(MapleMap map, int by, long now) {
        b.avoid.put(map.getId(), now + AVOID_MS);
        if (by != 0) {
            avoidBy.put(map.getId(), by);
        }
        shyHere = false;
    }

    public void pruneAvoid(long now) {
        b.avoid.entrySet().removeIf(e -> {
            Integer by = avoidBy.get(e.getKey());
            Character who = by == null ? null : b.bot.getClient().getWorldServer().getPlayerStorage().getCharacterById(by);
            boolean done = e.getValue() <= now || by != null && (who == null || who.getMapId() != e.getKey());
            if (done) {
                avoidBy.remove(e.getKey());
            }
            return done;
        });
    }

    /** "Go away": this map is off limits for a while, the speaker's party and lead are given up, and he walks to the return town. */
    void leave(Character speaker) {
        synchronized (Bot.class) {
            if (b.bot == null) {
                return;
            }
            MapleMap map = b.bot.getMap();
            avoidMap(map, speaker == null ? 0 : speaker.getId(), BotClock.now());
            Party party = b.bot.getParty();
            if (party != null && speaker != null && speaker.getParty() != null && speaker.getParty().getId() == party.getId()) {
                BotEvents.emit(b.bot, BotEvents.Kind.PARTY, 0, party.getLeaderId(), 0, 0);
                BotTalk.why("told to go away by " + speaker.getName());
                Party.leaveParty(party, b.bot.getClient());
            }
            if (speaker != null && b.ownLeader() == speaker) {
                b.lead(null);
            }
            if (speaker != null) {
                told.remove(speaker.getId());
            }
            b.farmSpot = null;
            b.stay = false;
        }
    }

    /** The gm-2 warp-to-player command's function, no gm check: he appears on the speaker's map. */
    void bringTo(Character speaker) {
        synchronized (Bot.class) {
            if (b.bot != null) {
                BotWorld.invitedBy(b.bot.getId(), speaker.getId());
            }
            if (b.bot != null && speaker.getMap() != b.bot.getMap() && ReachCommand.reach(b.bot, speaker)) {
                b.bot.setMapTransitionComplete();
            }
        }
    }
}
