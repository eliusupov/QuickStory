package server.bot.life;

import server.bot.Bot;
import server.bot.BotEvents;
import server.bot.fight.BotGate;
import server.bot.fight.BotHit;
import server.bot.move.BotNav;
import server.bot.physics.BotPhysics;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;

/** One step of a map-to-map trip: warm the route, walk it, deal with a mob met on the way. */
public final class BotTrip {
    private static final int LAND_PX = 25, JUMP_AT_PX = 30, MEET_KILL_MS = 8000; // landing margin past a mob, take-off distance from its near edge, longest stop to kill one on a trip

    private final Bot b;
    private String warmKey = "";
    private java.util.concurrent.CompletableFuture<Void> warm;
    private long meetUntil;

    public BotTrip(Bot b) {
        this.b = b;
    }

    /** A portal in mid-rope: up to it, then press up. True when that took this tick. */
    public boolean rope(MapleMap map, Point pos) {
        if (b.move.route.rope != null && (!b.travel.active() || b.body == null || !b.body.busy())) {
            b.move.route.rope = null; // on a floor again: the travel step below picks the rope anew
        }
        Point ropeSpot = b.move.route.rope == null ? null : b.travel.next(b.bot); // a portal in mid-rope: up to it, then press up
        if (ropeSpot != null) {
            if (b.body.phys.climbing() && pos.y <= ropeSpot.y && b.travel.enter(b.bot)) {
                b.mapChanged();
                return true;
            }
            b.move.keys |= b.move.route.hang(BotNav.of(map), b.body, b.move.route.rope, ropeSpot.y, true);
            return true;
        }
        return false;
    }

    /** Walks the active trip one tick; true when that took it. */
    public boolean tick(MapleMap map, Point pos, long now) {
        if (b.travel.active() && warmed(map)) {
            Point to = b.travel.next(b.bot);
            if (to != null) {
                if (b.body != null && b.body.phys.onGround() && b.engage.lootOnTrip(map, pos, now)) {
                    b.note("mode", "travel: loot on the way");
                    return true;
                }
                b.note("mode", "travel to map " + b.travel.dest());
                if (b.move.go(map, pos, to, BotTravel.STOP)) {
                    meet(map, pos, to, now);
                    return true;
                }
                if (b.travel.enter(b.bot)) {
                    b.mapChanged();
                    return true;
                }
                BotNav nav = BotNav.of(map);
                int up = nav == null || b.move.noWay || b.body == null ? -1 : b.move.route.toSpot(nav, b.body, nav.platformOf(b.body.phys, pos), to);
                if (up >= 0) {
                    b.move.keys |= up;
                    return true;
                }
                if (nav != null && !b.move.noWay) {
                    return true;
                }
                int dest = b.travel.dest(); // owner: no way on foot is an edge case to fix: he warps there and the case is logged (NAV_FAIL c=1)
                BotEvents.emit(b.bot, BotEvents.Kind.NAV_FAIL, map.getId(), dest, 1, 0);
                b.travel.cancel();
                b.bot.changeMap(dest);
                b.mapChanged();
                return true;
            }
        }
        return false;
    }

    /** A mob ahead on his walking line (same platform): per mob he jumps over it, stops and kills it, or walks into it; the trip goes on once it is behind him or dead. */
    private void meet(MapleMap map, Point pos, Point to, long now) {
        BotNav nav = BotNav.of(map);
        int dir = (b.move.keys & BotPhysics.RIGHT) != 0 ? 1 : (b.move.keys & BotPhysics.LEFT) != 0 ? -1 : 0;
        int plat = nav == null || b.body == null ? -1 : nav.platformOf(b.body.phys, pos);
        if (plat < 0 || dir == 0 || !b.body.phys.onGround()) {
            return;
        }
        Monster m = map.getMonsterByOid(b.travel.meetOid);
        if (b.travel.meetPlan == BotTravel.Plan.KILL && m != null && m.isAlive() && now < meetUntil && nav.platformAt(m.getPosition()) == plat) {
            b.move.keys = 0;
            b.note("mode", "travel: kill the mob on the way");
            b.engage.fight(map, pos, now, m, null);
            return;
        }
        boolean toHere = nav.platformAt(to) == plat;
        int reach = toHere ? (to.x - pos.x) * dir + BotTravel.STOP : Integer.MAX_VALUE;
        BotNav.Plat p = nav.plats.get(plat);
        int room = toHere ? reach : dir > 0 ? p.x2() - pos.x : pos.x - p.x1();
        Monster first = null;
        Rectangle fb = null;
        int near = 0, mobs = 0;
        for (Monster c : map.getAllMonsters()) {
            Rectangle hb = c.isAlive() && c.getPADamage() > 0 && !c.getStats().isFriendly() ? BotHit.body(c) : null;
            int ahead = (c.getPosition().x - pos.x) * dir;
            int n = hb == null ? 0 : dir > 0 ? hb.x - pos.x : pos.x - (hb.x + hb.width);
            if (hb == null || ahead <= 0 || ahead > reach || n > 2 * BotTravel.AHEAD_PX || nav.platformAt(c.getPosition()) != plat) {
                continue;
            }
            mobs++;
            if (first == null || n < near) {
                first = c;
                fb = hb;
                near = n;
            }
        }
        if (first == null || near > BotTravel.AHEAD_PX) {
            return;
        }
        if (first.getObjectId() != b.travel.meetOid) {
            int land = (dir > 0 ? fb.x + fb.width - pos.x : pos.x - fb.x) + LAND_PX;
            double rise = BotNav.JUMP_SPEED * BotNav.JUMP_SPEED / (2 * BotNav.GRAVITY) - (pos.y - fb.y); // apex above the mob's top
            boolean small = rise > 0 && 2 * Math.sqrt(2 * rise / BotNav.GRAVITY) * BotNav.WALK_SPEED * 1.3 >= fb.width + LAND_PX; // clears its width at 1.3 x walk speed in the air
            b.travel.meetOid = first.getObjectId();
            b.travel.meetPlan = BotTravel.pick(b.bot.getLevel(), first.getLevel(), mobs, small, land <= room && b.can(BotGate.Action.JUMP), b.target.farmable(first), Bot.rng().nextDouble());
            meetUntil = now + MEET_KILL_MS;
        }
        if (b.travel.meetPlan == BotTravel.Plan.JUMP && near <= JUMP_AT_PX) {
            b.move.passKeys = b.move.keys & (BotPhysics.LEFT | BotPhysics.RIGHT);
            b.move.jump();
        }
    }

    /** The first route search parses many maps: it runs on another thread, and he goes on as before until it is done. */
    private boolean warmed(MapleMap map) {
        String key = map.getId() + ">" + b.travel.dest();
        if (!key.equals(warmKey)) {
            warmKey = key;
            int from = map.getId(), to = b.travel.dest(), level = b.bot.getLevel();
            long mesos = b.bot.getMeso();
            warm = java.util.concurrent.CompletableFuture.runAsync(() -> BotTravelMap.route(from, to, BotTravel.boat(level, mesos)));
        }
        return warm.isDone();
    }
}
