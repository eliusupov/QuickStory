package server.bot.life;

import client.Character;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotEvents;
import server.bot.fight.BotGate;
import server.bot.fight.BotHit;
import server.bot.move.BotNav;
import server.bot.physics.BotPhysics;
import server.bot.shop.BotPotion;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

/** One step of a map-to-map trip: warm the route, walk it, deal with a mob met on the way. */
public final class BotTrip {
    private static final int SETTLE_MS = 10_000, HIDE_MS = 30_000, VIEW_X = 500, VIEW_Y = 400; // longest he finishes a fight before he sets off, longest he walks to a hiding place before he warps anyway, half the 800x600 screen plus a margin
    private static final int LAND_PX = 25, JUMP_AT_PX = 30, MEET_KILL_MS = 8000; // landing margin past a mob, take-off distance from its near edge, longest stop to kill one on a trip

    private final Bot b;
    private String warmKey = "";
    private java.util.concurrent.CompletableFuture<Void> warm;
    private long meetUntil;
    private long settleSince, killsAtSettle, hideSince, lootSince;
    private int lootMap = -1, stillMap = -1;
    private Point stillAt;
    private long stillSince;
    private int watchStep = -2;
    static final long STILL_MS = 60_000, STILL_PX = 30; // live: a trip that has not moved him STILL_PX in STILL_MS (a rope he hangs on, a ledge the graph misreads) warps on
    static final long WALK_MS = 180_000; // behaviour: a trip that has walked this long on one map without leaving it (a hop he keeps missing) warps on
    private long walkMs, watchAt;
    private int walkMap = -1;
    static final long LOOT_TRIP_MS = 20_000; // live: loot on the way swings at every mob in reach, and on a spawn spot they never run out: he walks on after this long a map
    public boolean forceWarp; // BotDry: this trip is stuck, so no route is trusted: he hides from real players and warps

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
            if ((b.body.phys.climbing() || !b.body.phys.onGround()) && pos.y <= Math.max(ropeSpot.y, b.move.route.rope.toY()) && b.travel.enter(b.bot)) { // a portal above the rope's top is taken from the top
                b.mapChanged();
                return true;
            }
            b.move.keys |= b.move.route.hang(BotNav.of(map), b.body, b.move.route.rope, ropeSpot.y, true);
            return true;
        }
        return false;
    }

    /** Every tick, before anything else can take it: a trip that holds him still for STILL_MS, with no fight or rest to explain it, ends in the warp, unseen by real players. True when it warped. */
    public boolean watch(MapleMap map, Point pos, long now) {
        boolean steady = watchStep == b.steps - 1; // a step something else took (a deal, a stay) is time he was not on this trip
        watchStep = b.steps;
        if (!b.travel.active() || walkMap != map.getId()) {
            walkMap = map.getId();
            walkMs = 0;
        } else if (steady && !b.engage.fighting && !b.rest.resting() && !b.shopper.running() && !b.travel.waiting(b.bot)) {
            walkMs += now - watchAt;
        }
        watchAt = now;
        if (walkMs > WALK_MS && !forceWarp) {
            BotEvents.emit(b.bot, BotEvents.Kind.STUCK, pos.x, pos.y, (int) walkMs, -1);
            forceWarp = true;
        }
        if (!steady || !b.travel.active() || b.engage.fighting || b.rest.resting() || b.shopper.running() || b.travel.waiting(b.bot) || stillAt == null || stillMap != map.getId()
                || Math.abs(pos.x - stillAt.x) + Math.abs(pos.y - stillAt.y) > STILL_PX) {
            stillAt = new Point(pos);
            stillMap = map.getId();
            stillSince = now;
            return false;
        }
        if (now - stillSince < STILL_MS || hideSpot(map, pos, now) != null) {
            return false;
        }
        int dest = b.travel.dest();
        BotEvents.emit(b.bot, BotEvents.Kind.STUCK, pos.x, pos.y, (int) (now - stillSince), -1);
        b.travel.cancel();
        b.via = BotEvents.Via.WARP.ordinal();
        b.bot.changeMap(dest);
        b.mapChanged();
        stillAt = null;
        return true;
    }

    /** Walks the active trip one tick; true when that took it. */
    public boolean tick(MapleMap map, Point pos, long now) {
        if (!b.travel.active()) {
            settleSince = hideSince = 0;
            lootMap = -1;
            forceWarp = false;
        }
        if (b.travel.active() && warmed(map)) {
            Point to = b.travel.next(b.bot);
            if (to != null) {
                if (settling(map, pos, now)) {
                    return false; // the fight and the loot first: engage takes this tick
                }
                if (lootMap != map.getId()) {
                    lootMap = map.getId();
                    lootSince = now;
                }
                if (b.body != null && b.body.phys.onGround() && !fleeing() && now - lootSince < LOOT_TRIP_MS && b.engage.lootOnTrip(map, pos, now)) {
                    b.note("mode", "travel: loot on the way");
                    return true;
                }
                if (forceWarp) {
                    Point away = hideSpot(map, pos, now);
                    if (away != null && b.move.go(map, pos, away, BotTravel.STOP)) {
                        return true;
                    }
                    int dest = b.travel.dest();
                    b.travel.cancel();
                    b.via = BotEvents.Via.WARP.ordinal();
                    b.bot.changeMap(dest);
                    b.mapChanged();
                    return true;
                }
                boolean warp = b.travel.warpLeg();
                Point hide = warp ? hideSpot(map, pos, now) : null;
                b.note("mode", "travel to map " + b.travel.dest());
                if (hide == null && !fleeing() && b.move.dawdle(now)) {
                    return true;
                }
                BotNav near = hide == null && b.body != null ? BotNav.of(map) : null;
                Point foot = near == null || to.equals(pos) ? null : near.ropeFoot(near.platformOf(b.body.phys, pos), to); // a portal up a rope that hangs off a ledge: to the ledge's takeoff first
                if (b.move.go(map, pos, hide != null ? hide : foot != null ? foot : to, BotTravel.STOP)) {
                    if (hide == null) {
                        meet(map, pos, to, now);
                    }
                    return true;
                }
                b.via = warp ? BotEvents.Via.GOTO.ordinal() : b.travel.boatLeg() ? BotEvents.Via.BOAT.ordinal() : BotEvents.Via.PORTAL.ordinal();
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
                Point away = hideSpot(map, pos, now);
                if (away != null && b.move.go(map, pos, away, BotTravel.STOP)) {
                    return true;
                }
                int dest = b.travel.dest(); // owner: no way on foot is an edge case to fix: he warps there and the case is logged (NAV_FAIL c=1)
                BotEvents.emit(b.bot, BotEvents.Kind.NAV_FAIL, map.getId(), dest, 1, 0);
                b.travel.cancel();
                b.via = BotEvents.Via.WARP.ordinal();
                b.bot.changeMap(dest);
                b.mapChanged();
                return true;
            }
        }
        return false;
    }

    /** A solo bot who set off in the middle of a fight kills what he is on and takes the drops first, for at most SETTLE_MS. */
    private boolean settling(MapleMap map, Point pos, long now) {
        if (b.leader() != null || !b.engage.fighting || fleeing()) {
            return false;
        }
        if (settleSince == 0) {
            settleSince = now;
            killsAtSettle = b.stats.killsEver;
        }
        boolean done = b.stats.killsEver > killsAtSettle && !b.loot.hasLoot(map, pos);
        return !done && now - settleSince < SETTLE_MS;
    }

    /** Low on HP, resting, just knocked back, or out of HP potions: he leaves at once, by whatever way is quickest, with no fight, loot or hiding first. */
    private boolean fleeing() {
        Character c = b.bot;
        return !c.isAlive() || b.rest.resting() || b.body != null && b.body.phys.hurt()
                || c.getHp() < BotPotion.hpLine(c.getJob().getId(), c.getCurrentMaxHp(), 0) || b.shopper.dire();
    }

    private static boolean sees(List<Character> viewers, Point at) {
        for (Character v : viewers) {
            if (Math.abs(v.getPosition().x - at.x) <= VIEW_X && Math.abs(v.getPosition().y - at.y) <= VIEW_Y) {
                return true;
            }
        }
        return false;
    }

    /**
     * Before a teleport (@goto, or the warp when there is no way on foot): where to walk first so no real player sees him vanish, the nearest
     * spot on his reachable platforms out of every viewer's screen. Null when he is unseen already, is fleeing, has no such spot, or has walked too long.
     */
    private Point hideSpot(MapleMap map, Point pos, long now) {
        List<Character> viewers = new ArrayList<>();
        for (Character p : map.getAllPlayers()) {
            if (p != b.bot && !(p.getClient() instanceof BotClient)) {
                viewers.add(p);
            }
        }
        BotNav nav = BotNav.of(map);
        if (viewers.isEmpty() || !sees(viewers, pos) || nav == null || b.body == null || fleeing()) {
            return null;
        }
        hideSince = hideSince == 0 ? now : hideSince;
        if (now - hideSince > HIDE_MS) {
            return null;
        }
        int here = nav.platformOf(b.body.phys, pos);
        Point best = null;
        long near = Long.MAX_VALUE;
        for (BotNav.Plat p : nav.plats.values()) {
            for (int x : new int[]{p.x1() + 10, (p.x1() + p.x2()) / 2, p.x2() - 10}) {
                Point q = new Point(Math.max(p.x1(), Math.min(p.x2(), x)), p.y());
                long d = Math.abs(q.x - pos.x) + Math.abs(q.y - pos.y);
                if (d < near && !sees(viewers, q) && nav.reaches(here, q)) {
                    best = q;
                    near = d;
                }
            }
        }
        return best;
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
        for (Monster c : map.monsters()) {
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
            b.travel.meetPlan = BotTravel.pick(b.bot.getLevel(), first.getLevel(), mobs, small, land <= room && b.can(BotGate.Action.JUMP), b.target.farmable(first) && !server.bot.fight.BotTarget.aloft(first, nav) && !fleeing(), Bot.rng().nextDouble());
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
            int from = map.getId(), to = b.travel.dest();
            boolean boat = BotTravel.sails(b.bot);
            warm = BotTravelMap.cached(from, to, boat) ? java.util.concurrent.CompletableFuture.completedFuture(null)
                    : java.util.concurrent.CompletableFuture.runAsync(() -> BotTravelMap.route(from, to, boat));
        }
        return warm.isDone();
    }
}
