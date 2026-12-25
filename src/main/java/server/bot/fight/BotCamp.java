package server.bot.fight;

import client.Character;
import net.server.world.PartyCharacter;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.life.BotZones;
import server.bot.move.BotNav;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Crowd and party platform holding: where each bot stands so they do not stack. */
public final class BotCamp {
    private static final long NO_SPOT_MS = 5000; // after finding no free stretch he roams this long before looking again
    private static final long ROTATE_MS = 120_000; // behaviour: a party member thinks about changing platform this often
    private static final double ROTATE_CHANCE = 0.3; // behaviour: and does so with this chance, when the map has room

    private final Bot b;
    public int partyPlat = -1; // the platform he fights on while in a party
    private long rotateAt;
    MapleMap spotOn; // the map where he camps `spot`; null spot while he roams
    BotFarm.Spot spot;
    private long noSpotUntil;
    private long yieldAt;
    Point spotBack; // the way back to it when he is off it and nothing is left to fight

    public BotCamp(Bot b) {
        this.b = b;
    }

    /** The bots on this map instance. */
    List<Bot> mates(MapleMap map) {
        List<Bot> group = BotRoster.GROUP.get();
        return (group != null ? group : BotRoster.bots()).stream().filter(o -> o.bot != null && o.bot.getMap() == map).toList();
    }

    /** Crowd on the map: he camps one stretch of his own instead of roaming. */
    boolean crowded(MapleMap map, List<Bot> mates) {
        return BotClock.now() >= noSpotUntil && BotFarm.crowded(mates.size(), BotZones.capOf(map.getId()));
    }

    /** He camps a stretch nobody else holds (`his`: the spots of real players, which he moves off when nothing is left for him there) and kills what spawns and walks in; with nothing in reach he goes back to it. No free stretch: he tries the map on another channel, then another map, and roams until then. */
    Monster camp(BotNav nav, MapleMap map, List<Bot> mates, List<BotFarm.Spot> his, Point pos, int here, Map<Integer, BotNav.Edge> reach, Map<Integer, List<Monster>> byPlatform) {
        if (spotOn != map || spot == null || spot.plat() != here && !reach.containsKey(spot.plat())) {
            List<BotFarm.Spot> taken = taken(map, mates);
            spotOn = map;
            spot = apart(nav, map, mates, his, here, reach, taken);
            if (spot == null) { // a player never costs him the map
                spot = BotFarm.free(nav, map, here, reach, taken, mates.size());
            }
            if (spot == null) {
                noSpotUntil = BotClock.now() + NO_SPOT_MS;
                b.solo.crowded(BotClock.now());
                return null;
            }
        }
        int plat = spot.plat();
        Monster mob = BotTarget.nearest(b.style, byPlatform.getOrDefault(plat, List.of()).stream()
                .filter(m -> m.getPosition().x >= spot.x1() - BotEngage.BODY_PX * 10 && m.getPosition().x <= spot.x2() + BotEngage.BODY_PX * 10).toList(), pos, b.target.targetId);
        if (mob == null && here != plat) { // what is under his feet on the way
            mob = BotTarget.nearest(b.style, byPlatform.getOrDefault(here, List.of()), pos, b.target.targetId);
        }
        if (mob == null && BotClock.now() >= yieldAt && his.stream().anyMatch(spot::overlaps)) {
            yieldAt = BotClock.now() + NO_SPOT_MS;
            BotFarm.Spot other = apart(nav, map, mates, his, here, reach, taken(map, mates));
            if (other != null) {
                spot = other;
                plat = spot.plat();
            }
        }
        if (mob == null && (here != plat || pos.x < spot.x1() || pos.x > spot.x2())) {
            Point to = nav.groundNear((spot.x1() + spot.x2()) / 2, nav.plats.get(plat).y(), 80);
            spotBack = to != null ? to : nav.plats.get(plat).centre();
        }
        return b.target.keep(mob);
    }

    private List<BotFarm.Spot> taken(MapleMap map, List<Bot> mates) {
        List<BotFarm.Spot> taken = new ArrayList<>();
        for (Bot o : mates) {
            if (o != b && o.camp.spotOn == map && o.camp.spot != null) {
                taken.add(o.camp.spot);
            }
        }
        return taken;
    }

    /** A free stretch clear of every real player's spot, or null. */
    private static BotFarm.Spot apart(BotNav nav, MapleMap map, List<Bot> mates, List<BotFarm.Spot> his, int here, Map<Integer, BotNav.Edge> reach, List<BotFarm.Spot> taken) {
        List<BotFarm.Spot> all = new ArrayList<>(taken);
        all.addAll(his);
        return BotFarm.free(nav, map, here, reach, all, mates.size());
    }

    /** The nearest mob platform no other party member holds or stands on (shared when all are taken); now and then another free one when the map has room. */
    int partyPlatform(BotNav nav, MapleMap map, Point pos, Map<Integer, List<Monster>> byPlatform, long now) {
        java.util.Set<Integer> held = new java.util.HashSet<>();
        int others = 0;
        for (PartyCharacter pc : b.bot.getParty().getMembers()) {
            Character c = pc.getPlayer();
            if (c != null && c != b.bot && c.getMap() == map) {
                others++;
                Bot other = BotRoster.BOTS.get(c.getId());
                held.add(other != null && other.camp.partyPlat >= 0 ? other.camp.partyPlat : nav.platformAt(c.getPosition()));
            }
        }
        List<Integer> free = new ArrayList<>(byPlatform.keySet());
        free.removeAll(held);
        Character lead = b.leader();
        Point at = lead != null && lead.getMap() == map ? lead.getPosition() : pos; // near him
        Comparator<Integer> near = Comparator.comparingInt(p -> Math.abs(nav.plats.get(p).cx() - at.x) + Math.abs(nav.plats.get(p).y() - at.y));
        free.sort(near);
        if (byPlatform.containsKey(partyPlat)) {
            if (now >= rotateAt && byPlatform.size() > others + 1 && !free.isEmpty()) {
                rotateAt = now + ROTATE_MS;
                if (Bot.rng().nextDouble() < ROTATE_CHANCE) {
                    partyPlat = free.get(0);
                }
            }
            return partyPlat;
        }
        List<Integer> all = new ArrayList<>(byPlatform.keySet());
        all.sort(near);
        partyPlat = free.isEmpty() ? all.isEmpty() ? -1 : all.get(0) : free.get(0);
        rotateAt = now + ROTATE_MS;
        return partyPlat;
    }
}
