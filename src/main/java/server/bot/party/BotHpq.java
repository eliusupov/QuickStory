package server.bot.party;

import client.Character;
import client.inventory.Item;
import net.server.channel.handlers.ReactorHitHandler;
import scripting.event.EventInstanceManager;
import scripting.npc.NPCScriptManager;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotPackets;
import server.bot.fight.BotAttack;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapleMap;
import server.maps.Reactor;

import java.awt.Point;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Henesys PQ (Primrose Hill) for a bot of the party, under a real leader or a bot one (BotHpqLead): the bushes at the bottom give the seeds, each seed
 * goes down on its own flower above; with all six planted the Moon Bunny makes rice cakes while the party fights the mobs off; the cakes go to the
 * leader's feet, he takes ten to Growlie. Tory gives the prize on the clear map (HenesysPqReward). Maps and ids: HenesysPQ.js, the stage's reactors.
 */
public final class BotHpq {
    static final int TORY = 1012112, GROWLIE = 1012114, TOMMY = 1012113;
    static final int PARK = 100000200, STAGE = 910010000, CLEAR = 910010100, BONUS = 910010200, FAILED = 910010300, OUT = 910010400; // HenesysPQ.js
    public static final int SEED = 4001095, FLOWERS = 6, CAKE = 4001101, CAKES = 10; // flower 9108000+i takes seed 4001095+i (Reactor.wz); Growlie's 10 cakes (1012114.js)
    static final int FLOWER = 9108000, BUSH = 9102002; // bush 9102002+i drops seed 4001095+i (reactordrops)
    static final int MIN_LEVEL = 10, MAX_LEVEL = 20; // HenesysPQ.js minLevel (no max); owner: the bots who wait for it are 10-20
    private static final int MOB = 9300083; // the stage's strongest mob (level 11)
    /** The Henesys Park lobby by Tory: a bot in the levels goes there 15% of his activities, 12 at a time. */
    public static final BotKpq.Pq LOBBY = new BotKpq.Pq("hpq", PARK, TORY, MOB, MIN_LEVEL, MAX_LEVEL, 15, 12, ConcurrentHashMap.newKeySet());
    // Behaviour constants, not game formulas:
    private static final int HIT_X = 40, HIT_Y = 30, PLANT_X = 10, PLANT_Y = 30, STOP_X = 5;
    private static final int SEED_NEAR_PX = 60; // a seed lying this near its flower is on its way in (the flower takes it 5 s after the drop)
    private static final long WAIT_LEAD_MS = 120_000; // on the clear map he waits this long for a real leader (Tommy's bonus may come) before his prize

    private BotHpq() {
    }

    static boolean pqMap(int mapId) {
        return mapId >= STAGE && mapId <= OUT;
    }

    /** A seed or a rice cake: the party's, not one player's. */
    public static boolean pqItem(int itemId) {
        return itemId >= SEED && itemId <= CAKE;
    }

    /** True when he is busy with the quest this tick; false: he plays on as a party member who follows the leader. */
    public static boolean tick(Bot b, Point pos, long now) {
        Character c = b.bot;
        MapleMap map = c.getMap();
        EventInstanceManager eim = c.getEventInstance();
        if (map.getId() == FAILED && c.isAlive() && b.body != null) { // the bunny was lost: Tommy sends him home
            return BotKpq.talk(b, b.kpq, TOMMY, map, pos, now) && next(b, now);
        }
        Character lead = b.leader();
        if (eim == null || !pqMap(map.getId()) || lead == null || eim.isEventLeader(c) || !c.isAlive() || b.body == null) {
            return false;
        }
        BotKpq.Run run = b.kpq;
        run.hunt = false;
        BotKpq.arrived(run, map.getId());
        return switch (map.getId()) {
            case STAGE -> lead.getMap() == map && (bunny(eim) ? cakes(b, run, lead, map, pos, now) : seeds(b, run, map, pos, now));
            case CLEAR -> lead.getMap() == map && !(lead.getClient() instanceof server.bot.BotClient) && now - run.since < WAIT_LEAD_MS || prize(b, run, map, pos, now);
            case BONUS -> BotKpq.hunt(b, run, map, pos, now, id -> true, false);
            case OUT -> prize(b, run, map, pos, now);
            default -> false;
        };
    }

    /** All six flowers are up: the Moon Bunny is out. */
    static boolean bunny(EventInstanceManager eim) {
        String s = eim.getProperty("stage");
        return s != null && Integer.parseInt(s) >= FLOWERS;
    }

    // ---- the seeds ----

    /** A seed of a bare flower in his bag goes down on it; else he picks up one lying about; else he beats a bush of a colour no one has yet. */
    static boolean seeds(Bot b, BotKpq.Run run, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        for (int i = 0; i < FLOWERS; i++) {
            Reactor f = flower(map, i);
            if (f != null && bare(map, f, i) && c.getItemQuantity(SEED + i, false) > 0) {
                return plant(b, run, map, pos, f, SEED + i, now);
            }
        }
        if (BotKpq.hunt(b, run, map, pos, now, id -> id >= SEED && id < SEED + FLOWERS && wanted(map, id - SEED), true)) {
            return true;
        }
        Reactor bush = bush(b, map, pos);
        return bush != null && hit(b, run, map, pos, bush, now);
    }

    static Reactor flower(MapleMap map, int i) {
        for (MapObject o : map.getReactors()) {
            if (o instanceof Reactor r && r.getId() == FLOWER + i) {
                return r;
            }
        }
        return null;
    }

    /** Nothing grows on it yet and no seed of its colour lies at its foot. */
    static boolean bare(MapleMap map, Reactor f, int i) {
        if (f.getState() != 0) {
            return false;
        }
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == SEED + i && it.getPosition().distance(f.getPosition()) <= SEED_NEAR_PX) {
                return false;
            }
        }
        return true;
    }

    /** A seed of this colour is still needed: its flower is bare and no one on the map carries one. */
    static boolean wanted(MapleMap map, int i) {
        Reactor f = flower(map, i);
        if (f == null || !bare(map, f, i)) {
            return false;
        }
        for (Character p : map.getAllPlayers()) {
            if (p.getItemQuantity(SEED + i, false) > 0) {
                return false;
            }
        }
        return true;
    }

    /** At the flower's foot he drops the seed. */
    private static boolean plant(Bot b, BotKpq.Run run, MapleMap map, Point pos, Reactor f, int seed, long now) {
        Point at = f.getPosition();
        if (Math.abs(pos.x - at.x) > PLANT_X || Math.abs(pos.y - at.y) > PLANT_Y) {
            return b.move.inMotion() || b.move.go(map, pos, at, STOP_X) || !b.move.noWay;
        }
        return BotKpq.drop(b, run, seed, 1, now);
    }

    /** The nearest standing bush of a wanted colour that no teammate is beating; null when none. */
    private static Reactor bush(Bot b, MapleMap map, Point pos) {
        java.util.Set<Integer> taken = new java.util.HashSet<>();
        for (Bot o : server.bot.BotRoster.bots()) {
            if (o != b && o.bot != null && o.bot.getMap() == map) {
                taken.add(o.kpq.bushOid);
            }
        }
        Reactor best = null;
        double bestD = Double.MAX_VALUE;
        for (MapObject o : map.getReactors()) {
            if (o instanceof Reactor r && r.getId() >= BUSH && r.getId() < BUSH + FLOWERS && r.isAlive() && r.isActive() && wanted(map, r.getId() - BUSH)) {
                double d = r.getPosition().distance(pos) + (taken.contains(r.getObjectId()) ? 1_000_000 : 0);
                if (d < bestD) {
                    best = r;
                    bestD = d;
                }
            }
        }
        b.kpq.bushOid = best == null ? 0 : best.getObjectId();
        return best;
    }

    /** Beside the bush he swings at it as at a mob (an attack that hits nothing) and the client reports the reactor hit. */
    private static boolean hit(Bot b, BotKpq.Run run, MapleMap map, Point pos, Reactor bush, long now) {
        Point at = bush.getPosition();
        if (Math.abs(pos.x - at.x) > HIT_X || Math.abs(pos.y - at.y) > HIT_Y) {
            return b.move.inMotion() || b.move.go(map, pos, at, HIT_X / 2) || !b.move.noWay;
        }
        if (b.move.inMotion()) {
            return true;
        }
        boolean left = at.x < pos.x;
        Item w = b.weapon();
        long before = b.swingUntil; // the swing's own animation paces the hits (BotMelee.send waits it out)
        BotAttack.family(b.bot.getJob().getId(), w == null ? 0 : w.getItemId()).send(b, new BotAttack.Swing(0, null, List.of(), left));
        if (b.swingUntil != before) {
            new ReactorHitHandler().handlePacket(BotPackets.in(BotActs.reactorHit(bush.getObjectId(), left ? 1 : 0, (int) Math.max(0, b.swingUntil - now))), b.bot.getClient());
        }
        return true;
    }

    // ---- the rice cakes ----

    /** The bunny is out: he fights the mobs off, and the cakes go to the leader's feet until he has Growlie's ten. */
    private static boolean cakes(Bot b, BotKpq.Run run, Character lead, MapleMap map, Point pos, long now) {
        int has = lead.getItemQuantity(CAKE, false);
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == CAKE && it.isPlayerDrop()) {
                has += it.getItem().getQuantity();
            }
        }
        boolean holding = b.bot.getItemQuantity(CAKE, false) > 0 && has < CAKES;
        if (holding && BotKpq.reachable(b, map, pos, lead.getPosition()) && BotKpq.deliver(b, run, lead, map, pos, CAKE, Integer.MAX_VALUE, now)) {
            return true;
        }
        if (BotKpq.hunt(b, run, map, pos, now, id -> id == CAKE && lead.getItemQuantity(CAKE, false) < CAKES, false)) {
            return true;
        }
        return holding && BotKpq.deliver(b, run, lead, map, pos, CAKE, Integer.MAX_VALUE, now);
    }

    // ---- the prize ----

    /** Tory: "yes" to going home takes the prize (HenesysPqReward) and warps him to the park. */
    static boolean prize(Bot b, BotKpq.Run run, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (c.getClient().getCM() != null && c.getClient().getCM().getNpc() == TORY) {
            return next(b, now);
        }
        return BotKpq.talk(b, run, TORY, map, pos, now);
    }

    /** The client's "next" / "yes" to the open dialogue, at most once a talk gap. */
    static boolean next(Bot b, long now) {
        BotKpq.Run run = b.kpq;
        if (b.bot.getClient().getCM() != null && now >= run.talkAt) {
            run.talkAt = now + 2000;
            NPCScriptManager.getInstance().action(b.bot.getClient(), (byte) 1, (byte) 1, 0);
        }
        return true;
    }
}
