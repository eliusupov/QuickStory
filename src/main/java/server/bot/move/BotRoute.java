package server.bot.move;

import server.bot.physics.BotPhysics;

import java.awt.Point;
import java.util.function.BiConsumer;

/** The hop across platforms in progress and the keys to hold for it. */
public final class BotRoute {
    public BotNav.Edge plan;
    public BotNav.Edge rope; // the rope he climbs to a portal in mid air
    BotPath.Profile who; // null: the plain fewest-hops route
    private int planDest = -1;
    private BotNav.Edge tried; // the plan he has been walking to for a while, and since when / last seen
    private long triedSince, triedAt, flyFrom;
    private final BiConsumer<String, String> note;
    static final long FAILED_MS = 30_000; // behavior: a missed hop is left alone this long
    private final java.util.Map<BotNav.Edge, Long> failed = new java.util.HashMap<>(); // missed hop -> when
    private BotNav failedOn;
    private final java.util.Set<BotNav.Edge> cannot = new java.util.HashSet<>(); // hops that do not land at his speed and jump
    private int cannotAt;
    private BotNav.Edge flying; // the hop he is in the air or on a rope for
    private int stallX, stallY, stallTicks;
    private BotNav.Edge arrived; // the last hop that put him where it meant to
    private long arrivedAt;
    static final long TRY_GAP_MS = 1000; // behavior: a plan not walked to for this long starts its stuck clock again
    static final long THROWN_MS = 5000; // behavior: off his landing platform this soon after a hop, the hop counts as missed

    public BotRoute(BiConsumer<String, String> note) {
        this.note = note;
    }

    public BotRoute() {
        this((topic, msg) -> { });
    }

    /** Keys for this tick toward platform `dest` from platform `from`, or -1 when no route exists. */
    public int toward(BotNav nav, BotBody body, int from, int dest, int x) {
        if (failedOn != nav) {
            failed.clear();
            cannot.clear();
            failedOn = nav;
        }
        int stats = body.phys.speedStat() << 16 | body.phys.jumpStat();
        if (stats != cannotAt) {
            cannot.clear();
            cannotAt = stats;
        }
        long now = server.bot.BotClock.now();
        failed.values().removeIf(at -> now - at >= FAILED_MS);
        int need = BotNavGraph.need(body.phys);
        BotNav.Edge going = plan != null ? plan : now - triedAt <= TRY_GAP_MS ? tried : null; // a bump on the way to the takeoff ends the plan: he keeps to that takeoff
        BotNav.Edge e = going != null && who != null && going.from() == from && planDest == dest && !failed.containsKey(going) && nav.usable(going, need) ? going : able(nav, body, from, dest, x, need);
        if (e == null) {
            return -1;
        }
        planDest = dest;
        if (who != null && stuck(nav, e, x, now)) {
            plan = null;
            return toward(nav, body, from, dest, x);
        }
        if (plan == null || plan.from() != e.from() || plan.to() != e.to() || !nav.usable(plan, need)) {
            plan = e;
            note.accept("route", e.kind() + " platform " + e.from() + " -> " + e.to() + " at x " + e.x());
        }
        return steer(body, plan, nav.plats.get(plan.from()), nav.plats.get(plan.to()));
    }

    private static final int ABLE_TRIES = 8; // other hops looked at per choice; the ones ruled out stay so

    /** The next hop that lands at his own speed and jump; with none, the one the graph would take. */
    private BotNav.Edge able(BotNav nav, BotBody body, int from, int dest, int x, int need) {
        for (int i = 0; i < ABLE_TRIES; i++) {
            java.util.Set<BotNav.Edge> avoid = failed.keySet();
            if (!cannot.isEmpty()) {
                avoid = new java.util.HashSet<>(avoid);
                avoid.addAll(cannot);
            }
            BotNav.Edge e = step(nav, from, dest, x, avoid, need);
            if (e == null) {
                break;
            }
            if (nav.lands(e, body.phys)) {
                return e;
            }
            cannot.add(e);
        }
        BotNav.Edge e = step(nav, from, dest, x, failed.keySet(), need);
        if (e == null && !failed.isEmpty()) { // every way left was missed once: try them all again
            failed.clear();
            e = step(nav, from, dest, x, failed.keySet(), need);
        }
        return e;
    }

    private BotNav.Edge step(BotNav nav, int from, int dest, int x, java.util.Set<BotNav.Edge> avoid, int need) {
        return who == null ? nav.step(from, dest, x, avoid, need) : nav.step(who, from, dest, x, avoid, need);
    }

    /** Still not off the floor by the time a hop takes (the engine check's carry time, a wait for a mob to clear, the walk to its takeoff): the way is stuck, logged for every bot and left alone a while. */
    private boolean stuck(BotNav nav, BotNav.Edge e, int x, long now) {
        if (e != tried || now - triedAt > TRY_GAP_MS) {
            tried = e;
            triedSince = now;
        }
        triedAt = now;
        if (now - triedSince <= BotNavGraph.CARRY_MS + BotMove.CLEAR_WAIT_MS + (long) (Math.abs(x - e.x()) * 1000 / BotNavGraph.WALK_SPEED)) {
            return false;
        }
        BotRouteLearn.record(nav.mapId, e, false, 0);
        failed.put(e, now);
        tried = null;
        return true;
    }

    static final int NARROW_PX = (int) (2 * BotNavGraph.WALK_SPEED * 200 / 1000); // a floor one late tick (BotBody's 200 ms catch-up) of walking each way can carry him off: the barrels

    private static int steer(BotBody body, BotNav.Edge e, BotNav.Plat from, BotNav.Plat to) {
        boolean narrow = e.kind() == BotNav.Kind.JUMP && e.via() == null && to != null && to.x2() - to.x1() <= NARROW_PX;
        boolean[] flew = {!body.phys.onGround() && !body.phys.climbing()}, off = {body.busy()};
        body.steer = () -> {
            boolean air = !body.phys.onGround() && !body.phys.climbing();
            if (narrow && flew[0] && body.phys.onGround() && body.phys.xi() >= to.x1() && body.phys.xi() <= to.x2()) { // landed inside a late tick: the hop is over, so he brakes against his momentum (a player taps the other way) and walks nowhere on its old keys
                double vx = body.phys.hspeedPxPerSec();
                return Math.abs(vx) < 1 ? 0 : vx > 0 ? BotPhysics.LEFT : BotPhysics.RIGHT;
            }
            boolean landed = off[0] && !body.busy();
            flew[0] |= air;
            off[0] |= body.busy();
            return !landed ? body.keys(e, from, to) : e.kind() == BotNav.Kind.JUMP ? body.keys(e, from, to) & ~BotPhysics.JUMP : 0; // landed inside a late tick: he may walk on, but the old hop is not taken again
        };
        return body.keys(e, from, to);
    }

    static final int ROPE_STALL_TICKS = 40; // behavior: this many ticks (2 s) on a rope without moving and he lets go

    /** Keys while in the air or on a rope: the hop in progress, else straight up the rope. */
    public int busy(BotNav nav, BotBody body) {
        if (plan != null && flying == null) {
            flyFrom = server.bot.BotUptime.now();
        }
        flying = plan != null ? plan : flying;
        int k = plan != null ? steer(body, plan, nav.plats.get(plan.from()), nav.plats.get(plan.to())) : body.phys.climbing() ? BotPhysics.UP : 0;
        return unstall(body, k);
    }

    /** Climbing keys held on a rope or ladder that moved him nowhere for ROPE_STALL_TICKS (live: a rope's top with nothing above, the wrong rope): he jumps off, and that way is left alone a while. */
    private int unstall(BotBody body, int k) {
        int x = body.phys.xi(), y = body.phys.yi();
        boolean trying = body.phys.climbing() && (body.phys.input() & (BotPhysics.UP | BotPhysics.DOWN)) != 0; // the keys his body last took: one held still on purpose (a puzzle rope, a rest) is not stuck
        stallTicks = trying && x == stallX && y == stallY ? stallTicks + 1 : 0;
        stallX = x;
        stallY = y;
        if (stallTicks < ROPE_STALL_TICKS) {
            return k;
        }
        stallTicks = 0;
        if (plan != null) {
            failed.put(plan, server.bot.BotClock.now());
        }
        plan = null;
        flying = null;
        body.steer = null;
        return BotPhysics.JUMP | (body.phys.facingRight() ? BotPhysics.RIGHT : BotPhysics.LEFT);
    }

    /** On his feet on platform `on`: a hop that put him anywhere but its target is not taken again while another way is left. */
    public void landed(int on) {
        long now = server.bot.BotClock.now();
        if (flying != null && who != null && failedOn != null) {
            BotRouteLearn.record(failedOn.mapId, flying, on == flying.to(), server.bot.BotUptime.now() - flyFrom);
        }
        if (flying != null && on != flying.to()) {
            failed.put(flying, now);
            if (flying == plan) { // back on the platform he left: the plan would take the same hop again
                plan = null;
            }
        }
        if (arrived != null && on != arrived.to() && (flying == null || flying.from() == arrived.to() && on != flying.to()) && now - arrivedAt < THROWN_MS) { // thrown off (knocked, slid) right after the hop that brought him: that way is left alone a while too; taking the next hop on purpose is no miss
            if (who != null && failedOn != null) {
                BotRouteLearn.record(failedOn.mapId, arrived, false, 0);
            }
            failed.put(arrived, now);
            arrived = null;
        }
        if (flying != null && on == flying.to()) {
            arrived = flying;
            arrivedAt = now;
        }
        flying = null;
    }

    /** Keys to hang on the rope of `e` at hangY: walk to it, grab it, climb up to hangY and let go of the keys. With `stay` false: climb down and off; -1 once he stands on a floor again. */
    public int hang(BotNav nav, BotBody body, BotNav.Edge e, int hangY, boolean stay) {
        plan = null;
        if (body.phys.climbing()) {
            return !stay ? BotPhysics.DOWN : body.phys.yi() > hangY ? BotPhysics.UP : 0;
        }
        if (!stay) {
            return body.phys.onGround() ? -1 : 0;
        }
        return steer(body, e, nav.plats.get(e.from()), nav.plats.get(e.to()));
    }

    /** Keys to climb to `spot` on a rope from platform `here`, or -1 when no rope leads there. */
    public int toSpot(BotNav nav, BotBody body, int here, Point spot) {
        rope = nav.ropeTo(here, spot);
        return rope == null ? -1 : hang(nav, body, rope, spot.y, true);
    }
}
