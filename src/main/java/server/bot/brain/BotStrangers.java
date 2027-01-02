package server.bot.brain;

import client.Character;
import net.server.world.Party;
import client.command.commands.gm2.ReachCommand;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotTalk;
import server.maps.MapleMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Real players around him: told to leave, avoided maps, called over. */
public final class BotStrangers {
    private static final long AVOID_MS = 1_800_000; // behaviour: a map he was told to leave (or found crowded) is skipped this long

    private final Bot b;
    private final Map<Integer, Integer> avoidBy = new ConcurrentHashMap<>(); // map id -> player who told him to leave it
    public int arrivedMap;

    public BotStrangers(Bot b) {
        this.b = b;
    }

    public void arrive(MapleMap map, long now) {
        BotEvents.emit(b.bot, BotEvents.Kind.MAP, arrivedMap, b.via, 0, 0);
        b.via = BotEvents.Via.PORTAL.ordinal();
        arrivedMap = map.getId();
        b.camp.partyPlat = -1;
    }

    /** Real players (not bots) on the map who are not his leader or party: he yields the spot they stand on, not the map. */
    public List<Character> around(MapleMap map) {
        Character lead = b.leader();
        List<Character> out = new ArrayList<>();
        for (Character p : map.getAllPlayers()) {
            if (p != b.bot && !(p.getClient() instanceof BotClient) && p != lead && !b.bot.isPartyMember(p)) {
                out.add(p);
            }
        }
        return out;
    }

    private void avoidMap(MapleMap map, int by, long now) {
        b.avoid.put(map.getId(), now + AVOID_MS);
        if (by != 0) {
            avoidBy.put(map.getId(), by);
        }
    }

    /** A boss map is a real player's while he is on it (owner): he trains elsewhere until that player has left. */
    public void yieldMap(MapleMap map, Character player) {
        if (b.avoid.getOrDefault(map.getId(), 0L) <= BotClock.now()) {
            avoidMap(map, player.getId(), BotClock.now());
        }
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
            if (b.bot == null || b.bot.getEventInstance() != null) { // owner: never out of a party quest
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
            b.farmSpot = null;
            b.stay = false;
        }
    }

    /** The gm-2 warp-to-player command's function, no gm check: he appears on the speaker's map. */
    void bringTo(Character speaker) {
        synchronized (Bot.class) {
            if (b.bot != null && speaker.getMap() != b.bot.getMap() && ReachCommand.reach(b.bot, speaker)) {
                b.bot.setMapTransitionComplete();
            }
        }
    }
}
