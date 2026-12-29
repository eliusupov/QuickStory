package server.bot.move;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotMaps;
import server.bot.physics.BotPhysics;
import server.maps.Foothold;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Random platform pairs per map, followed the way Bot.go does (replan every grounded tick, UP in a portal), pass = standing on the target. */
@Tag("sim")
class BotRouteSweepTest {
    private static final int[] MAPS = {100000000, 100010000, 100020000, 100030000, 100040000, 100040100, 101000000, 101010000, 101010100,
            101020000, 101030000, 101030100, 101040000, 102000000, 102010000, 102020000, 102030000, 102040000, 103000000, 103010000,
            103020000, 103030000, 103000101, 103000102, 105040300, 105040301, 105040302, 105040304, 105070001, 105050000, 105060000, 200010100};
    private static final int PAIRS = "full".equals(System.getProperty("bot.sweep")) ? 30 : 5;
    private static final int BASE_MS = 20_000;
    private static final int TICK = 16;
    private static final int NONE = Integer.MIN_VALUE;

    /** Per planned edge: hops started, hops that landed off target, rope grabs. */
    private static final class Stat {
        int hops, misses, grabs, apex, landMis;
        String lastLanding = "";
        String lastTakeoff = "";
    }

    private static final Map<Integer, List<Foothold>> WALLS = new HashMap<>();
    private static final Map<Integer, List<int[]>> ROPES = new HashMap<>();
    private static int mapId;

    private static void load(int id) {
        mapId = id;
        List<Foothold> w = new ArrayList<>();
        for (Foothold f : BotMaps.all(id)) {
            if (f.isWall()) {
                w.add(f);
            }
        }
        WALLS.put(id, w);
        ROPES.put(id, BotMaps.ropes(id));
    }

    /** Wall within 15 px of p on the side of x `toward`, tall enough to stop a walker: "" or a description with its height above the feet. */
    private static String wallNear(Point p, int toward) {
        for (Foothold f : WALLS.get(mapId)) {
            int top = Math.min(f.getY1(), f.getY2()), bot = Math.max(f.getY1(), f.getY2());
            int d = (f.getX1() - p.x) * Integer.signum(toward - p.x);
            if (d >= -4 && d <= 15 && top < p.y - 1 && bot >= p.y - 1) {
                return " [WALL fh" + f.getId() + " x" + f.getX1() + " y" + top + ".." + bot + " height " + (p.y - top) + "]";
            }
        }
        return "";
    }

    /** Rope edge: how far above the feet the rope's bottom hangs (a jump rises 79). */
    private static String ropeTag(BotNav.Edge e, Point from) {
        if (e.kind() != BotNav.Kind.ROPE && e.kind() != BotNav.Kind.LADDER || e.toY() >= from.y) {
            return "";
        }
        for (int[] r : ROPES.get(mapId)) {
            if (Math.abs(r[0] - e.x()) <= 2 && r[1] <= e.toY() + 12) {
                int gap = from.y - r[2];
                return gap > 75 ? " [ROPE-TOO-HIGH bottom y" + r[2] + " is " + gap + " above takeoff y" + from.y + "]" : "";
            }
        }
        return "";
    }

    record Run(boolean ok, String edge, String what, String path) {
    }

    private static int spotX(MapleMap map, BotNav nav, BotNav.Plat p, Random rnd, int avoid) {
        for (int i = 0; i < 200; i++) {
            int x = p.x1() + 10 + rnd.nextInt(Math.max(1, p.x2() - p.x1() - 20));
            if (avoid != NONE && Math.abs(x - avoid) < 20) {
                continue;
            }
            if (spot(map, nav, p, x) != null) {
                return x;
            }
        }
        return NONE;
    }

    private static Point spot(MapleMap map, BotNav nav, BotNav.Plat p, int x) {
        for (int py = p.y() - 300; py <= p.y() + 300; py += 10) {
            Foothold fh = map.getFootholds().findBelow(new Point(x, py));
            if (fh != null && !fh.isWall()) {
                Point s = new Point(x, BotNav.footingY(fh, x));
                BotBody b = new BotBody(BotPhysics.forMap(map), s.x, s.y, 0);
                b.advance(8, 0);
                if (nav.platformAt(s) == p.id() && truePlat(nav, b) == p.id()) { // the body must stay on the integer spot, not slip off a slope
                    return s;
                }
            }
        }
        return null;
    }

    /** Platform of the foothold the body really stands on (BotNav.platformAt probes 30 px above the feet and can name a ledge above), or -1 in the air. */
    @SuppressWarnings("unchecked")
    private static int truePlat(BotNav nav, BotBody body) {
        try {
            java.lang.reflect.Field f = BotNavGraph.class.getDeclaredField("platformOf");
            f.setAccessible(true);
            return body.phys.onGround() ? ((Map<Integer, Integer>) f.get(nav)).getOrDefault(body.phys.foothold(), -1) : -1;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Flags a hop executed from somewhere the edge was not built for: the body stood on another platform than the plan's, or at another height. */
    private static String tag(BotNav.Edge e, Point from, int truePlat) {
        return tag(e, from, truePlat, true);
    }

    private static String tag(BotNav.Edge e, Point from, int truePlat, boolean hopped) {
        String t = "";
        if (truePlat != e.from()) {
            t += " [FROM-MISID plan from " + e.from() + " but standing on " + truePlat + "]";
        }
        t += ropeTag(e, from);
        if (hopped && Math.abs(from.x - e.x()) > 30) {
            t += " [UNPLANNED-FALL left ground at x" + from.x + ", edge takeoff is x" + e.x() + "]";
        }
        int h = from.y - e.toY();
        if (e.kind() == BotNav.Kind.DROP && h > 8 || e.kind() == BotNav.Kind.JUMP && (h < 8 || h > 75)) {
            t += " [LAYER takeoff y " + from.y + " vs target y " + e.toY() + "]";
        }
        return t;
    }

    private static String edgeStr(BotNav.Edge e) {
        return e == null ? "none" : e.kind() + " " + e.from() + "->" + e.to() + " x" + e.x() + " land " + e.landX() + "," + e.toY();
    }

    /** Walking time the planned route needs at the walk speed, twice over: a long route is not a failure for taking long. */
    private static long budgetMs(BotNav nav, int from, int dst, int x) {
        List<BotNav.Edge> route = BotNav.path(nav.bfs(from), from, dst);
        double px = 0;
        for (BotNav.Edge e : route == null ? List.<BotNav.Edge>of() : route) {
            px += Math.abs(e.x() - x);
            if (e.kind() == BotNav.Kind.ROPE || e.kind() == BotNav.Kind.LADDER) {
                px += Math.abs(e.toY() - nav.plats.get(e.from()).y()); // climbing is as slow as walking
            }
            x = e.landX();
        }
        return (long) (2000 * px / BotNav.WALK_SPEED);
    }

    private static Run run(MapleMap map, BotNav nav, int dst, Point start) {
        BotBody body = new BotBody(BotPhysics.forMap(map), start.x, start.y, 0);
        BotRoute route = new BotRoute();
        Map<BotNav.Edge, Stat> stats = new HashMap<>();
        BotNav.Edge hop = null, firstMiss = null;
        boolean air = false, grabbed = false;
        Point takeoff = null, ground = new Point(start);
        int apex = 0, groundPlat = truePlat(nav, body);
        List<String> path = new ArrayList<>();
        long maxMs = BASE_MS + budgetMs(nav, nav.platformAt(start), dst, start.x);
        for (long t = 0; t < maxMs; t += TICK) {
            Point p = new Point(body.phys.xi(), body.phys.yi());
            int keys;
            if (body.busy()) {
                if (!air) {
                    air = true;
                    grabbed = false;
                    hop = route.plan;
                    takeoff = ground;
                    apex = 0;
                    if (hop != null) {
                        Stat s = stats.computeIfAbsent(hop, k -> new Stat());
                        s.hops++;
                        s.lastTakeoff = ground.x + "," + ground.y + tag(hop, ground, groundPlat);
                    }
                }
                apex = Math.max(apex, takeoff.y - p.y);
                if (body.phys.climbing() && !grabbed) {
                    grabbed = true;
                    if (hop != null) {
                        stats.get(hop).grabs++;
                    }
                }
                keys = route.busy(nav, body);
            } else {
                int at = nav.platformOf(body.phys, p);
                ground = p;
                groundPlat = truePlat(nav, body);
                if (air) {
                    air = false;
                    int landed = truePlat(nav, body);
                    if (hop != null && at != hop.to() && landed == hop.to()) {
                        stats.get(hop).landMis++;
                    }
                    if (hop != null && at != hop.to()) {
                        Stat s = stats.get(hop);
                        s.misses++;
                        s.apex = apex;
                        s.lastLanding = "plat " + at + "/fh" + body.phys.foothold() + " at " + p.x + "," + p.y + " from takeoff " + takeoff.x + ","
                                + takeoff.y + " apex " + apex + " need " + (takeoff.y - hop.toY()) + tag(hop, takeoff, groundPlat)
                                + (landed == hop.to() ? " [LAND-MISID landed on target plat " + landed + " but platformAt says " + at + "]" : "");
                        if (firstMiss == null) {
                            firstMiss = hop;
                        }
                    }
                }
                if (at == dst && truePlat(nav, body) == dst) {
                    return new Run(true, "", "", "");
                }
                BotNav.Edge before = route.plan;
                keys = route.toward(nav, body, at, dst, p.x);
                if (route.plan != before && route.plan != null) {
                    path.add(route.plan.kind() + " " + route.plan.from() + ">" + route.plan.to());
                }
                if (keys < 0) {
                    return new Run(false, edgeStr(firstMiss), "no route from platform " + at + " at " + p.x + "," + p.y, String.join(", ", path));
                }
                if (route.plan.kind() == BotNav.Kind.PORTAL && Math.abs(p.x - route.plan.x()) <= BotBody.ARRIVE) { // as BotMove.go
                    body = new BotBody(BotPhysics.forMap(map), route.plan.landX(), route.plan.toY(), t);
                    route = new BotRoute();
                    continue;
                }
            }
            body.advance(t + TICK, keys);
        }
        Point p = new Point(body.phys.xi(), body.phys.yi());
        BotNav.Edge cur = route.plan;
        BotNav.Edge bad = firstMiss != null ? firstMiss : cur;
        Stat s = bad == null ? new Stat() : stats.getOrDefault(bad, new Stat());
        boolean rope = bad != null && (bad.kind() == BotNav.Kind.ROPE || bad.kind() == BotNav.Kind.LADDER);
        int real = truePlat(nav, body);
        String mis = real >= 0 && real != nav.platformAt(p) ? " [MISID platformAt " + nav.platformAt(p) + " but fh" + body.phys.foothold() + " is plat " + real + "]" : "";
        String drop = bad != null && bad.kind() == BotNav.Kind.DROP ? " [dy " + (bad.toY() - p.y) + "]" : "";
        String what;
        if (firstMiss != null) {
            what = (rope && s.grabs == 0 ? "never grabbed, " : "") + "wrong landing x" + s.misses + "/" + s.hops + " last " + s.lastLanding;
        } else if (body.phys.climbing()) {
            what = "stuck on rope at " + p.x + "," + p.y;
        } else if (s.hops == 0) {
            what = "never left platform, at " + p.x + "," + p.y + " plat " + nav.platformAt(p);
        } else if (rope && s.grabs == 0) {
            what = "never grabbed rope, hops " + s.hops + " takeoff " + s.lastTakeoff;
        } else {
            what = "hopped " + s.hops + "x no result, at " + p.x + "," + p.y + " plat " + nav.platformAt(p);
        }
        what += mis + drop + (firstMiss == null && bad != null ? tag(bad, p, real, s.hops > 0) + (s.hops == 0 ? wallNear(p, bad.x()) : "") : "");
        return new Run(false, edgeStr(bad), what + " | end " + edgeStr(cur) + " at " + p.x + "," + p.y, String.join(", ", path));
    }

    private static int width(BotNav.Plat p) {
        return p.x2() - p.x1();
    }

    @Test
    void sweep() {
        int tp = 0, tn = 0;
        StringBuilder summary = new StringBuilder();
        java.util.Arrays.stream(MAPS).parallel().forEach(id -> { // nav builds are most of the time: all maps at once, BotNav caches them
            try {
                BotNav.of(BotMaps.real(id));
            } catch (RuntimeException ignored) { // reported by the walk below
            }
        });
        for (int id : MAPS) {
            MapleMap map;
            BotNav nav;
            try {
                map = BotMaps.real(id);
                nav = BotNav.of(map);
            } catch (Exception ex) {
                System.out.println("[route] " + id + " unreadable: " + ex);
                continue;
            }
            if (nav == null) {
                System.out.println("[route] " + id + " not walkable");
                continue;
            }
            load(id);
            Random rnd = new Random(id * 31L + 7);
            List<BotNav.Plat> srcs = new ArrayList<>();
            for (BotNav.Plat p : nav.plats.values()) {
                if (width(p) >= 40 && nav.bfs(p.id()).keySet().stream().anyMatch(d -> width(nav.plats.get(d)) >= 60)) {
                    srcs.add(p);
                }
            }
            srcs.sort(java.util.Comparator.comparingInt(BotNav.Plat::id));
            int pass = 0, n = 0, flukes = 0;
            for (int i = 0; i < PAIRS && !srcs.isEmpty(); i++) {
                BotNav.Plat s = srcs.get(rnd.nextInt(srcs.size()));
                List<Integer> dsts = new ArrayList<>();
                for (int d : nav.bfs(s.id()).keySet()) {
                    if (width(nav.plats.get(d)) >= 60) {
                        dsts.add(d);
                    }
                }
                dsts.sort(null);
                BotNav.Plat d = nav.plats.get(dsts.get(rnd.nextInt(dsts.size())));
                int x0 = spotX(map, nav, s, rnd, NONE);
                if (x0 == NONE) {
                    continue;
                }
                n++;
                Run r = run(map, nav, d.id(), spot(map, nav, s, x0));
                if (r.ok()) {
                    pass++;
                    continue;
                }
                int fails = 1;
                int[] xs = {x0, spotX(map, nav, s, rnd, x0), spotX(map, nav, s, rnd, x0)};
                Run[] rs = {r, null, null};
                for (int k = 1; k < 3; k++) {
                    if (xs[k] != NONE) {
                        rs[k] = run(map, nav, d.id(), spot(map, nav, s, xs[k]));
                        fails += rs[k].ok() ? 0 : 1;
                    }
                }
                boolean fluke = fails < 2;
                flukes += fluke ? 1 : 0;
                System.out.println("[route-fail] " + id + " plat " + s.id() + "(y" + s.y() + " x" + s.x1() + ".." + s.x2() + ")->" + d.id() + "(y"
                        + d.y() + " x" + d.x1() + ".." + d.x2() + ") startx " + x0 + (fluke ? " FLUKE " : " REAL ") + fails + "/3 | " + r.edge()
                        + " | " + r.what() + " | plan " + r.path());
                for (int k = 1; k < 3; k++) {
                    if (rs[k] != null && !rs[k].ok()) {
                        System.out.println("[route-fail]   rerun startx " + xs[k] + " | " + rs[k].edge() + " | " + rs[k].what());
                    }
                }
            }
            tp += pass;
            tn += n;
            summary.append(String.format("%-10d %d/%d (flukes %d)%n", id, pass, n, flukes));
        }
        System.out.println("[route] map pass/total\n" + summary + "[route] total " + tp + "/" + tn);
        assertTrue(tn > 0, "sweep ran no pairs");
        assertEquals(tn, tp, "routes that did not arrive: see [route-fail] above\n" + summary);
    }
}
