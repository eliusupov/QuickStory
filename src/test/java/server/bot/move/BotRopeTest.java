package server.bot.move;

import org.junit.jupiter.api.Test;
import server.bot.BotMaps;
import server.bot.fight.BotTarget;
import server.bot.life.BotTravel;
import server.bot.physics.BotPhysics;
import server.maps.Foothold;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real Map.wz maps: BotNav plans the hop, BotRoute/BotBody hold the keys, BotPhysics moves him, the way Bot.tick drives them. */
class BotRopeTest {
    private static final int HENESYS = 100000000;

    /** Standing on the floor 40..120 px beside the rope's foot. */
    private static BotBody startBeside(MapleMap map, BotNav nav, BotNav.Edge up) {
        int floor = nav.graph.get(up.to()).stream().filter(b -> b.to() == up.from() && b.x() == up.x()).findFirst().orElseThrow().toY();
        for (int d : new int[]{-120, 120, -80, 80, -40, 40}) {
            Foothold fh = map.getFootholds().findBelow(new Point(up.x() + d, floor - 30));
            if (fh != null && nav.platformAt(new Point(up.x() + d, BotNav.footingY(fh, up.x() + d))) == up.from()) {
                return new BotBody(BotPhysics.forMap(map), up.x() + d, BotNav.footingY(fh, up.x() + d), 0);
            }
        }
        return null;
    }

    private static List<BotNav.Edge> ropesUp(BotNav nav) {
        List<BotNav.Edge> out = new ArrayList<>();
        for (List<BotNav.Edge> es : nav.graph.values()) {
            for (BotNav.Edge e : es) {
                if ((e.kind() == BotNav.Kind.ROPE || e.kind() == BotNav.Kind.LADDER) && e.hop() == 0 && e.toY() < nav.plats.get(e.from()).y()
                        && e.grabX() == BotNav.Edge.NO_GRAB && nav.graph.get(e.to()).stream().anyMatch(b -> b.to() == e.from() && b.x() == e.x())) { // stood at the rope's x, with a way back down
                    out.add(e);
                }
            }
        }
        return out;
    }

    /** The loop of Bot.go / inMotion: hold the hop's keys while he is on a rope or in the air, else plan from the platform he stands on. */
    private static boolean walkTo(BotNav nav, BotBody body, Point spot, int seconds) {
        BotRoute route = new BotRoute();
        for (long t = 0; t < seconds * 1000L; t += 50) {
            Point p = new Point(body.phys.xi(), body.phys.yi());
            int keys = 0;
            if (body.busy()) {
                keys = route.busy(nav, body);
            } else if (BotTarget.awayFromSpot(nav, p, spot)) {
                keys = Math.max(0, route.toward(nav, body, nav.platformAt(p), nav.platformAt(spot), p.x));
            } else if (nav.platformAt(p) == nav.platformAt(spot)) {
                return true;
            }
            body.advance(t + 50, keys);
        }
        return false;
    }

    /** Ropes side by side on maps outside the KPQ: a hop off one, caught in mid-air on the other, is a way on that the engine check keeps. */
    @Test
    void catchesASecondRopeInMidAir() {
        StringBuilder seen = new StringBuilder();
        for (int id : new int[]{101000000, 101040000, 103030000, 100030000}) {
            BotNav nav = BotNav.of(BotMaps.real(id));
            long n = nav.graph.values().stream().flatMap(List::stream).filter(e -> e.via() != null).count();
            seen.append(id).append(": ").append(n).append(' ');
        }
        assertTrue(seen.toString().matches(".*: [1-9].*"), "no rope-to-rope catch kept on any map: " + seen);
    }

    /** Orbis 200010100: the clouds' three exits are reached only by catching rope after rope in mid-air (bots warped there, NAV_FAIL). */
    @Test
    void climbsAChainOfRopesToTheTopOfTheClouds() {
        MapleMap map = BotMaps.real(200010100);
        BotNav nav = BotNav.of(map);
        int bottom = nav.platformAt(new Point(-873, 37));
        java.util.Set<Integer> seen = new java.util.HashSet<>(List.of(bottom));
        java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>(seen);
        while (!todo.isEmpty()) {
            nav.graph.getOrDefault(todo.pop(), List.of()).forEach(e -> {
                if (seen.add(e.to())) {
                    todo.add(e.to());
                }
            });
        }
        for (Point top : new Point[]{new Point(-321, -813), new Point(45, -933), new Point(399, -1053)}) { // portals top00..02 (Map.wz)
            assertTrue(seen.contains(nav.platformAt(top)), top + " not reached from the bottom");
        }
    }

    @Test
    void walksUnderTheRopeJumpsGrabsClimbsAndExitsAtTheTop() {
        for (int id : new int[]{HENESYS, 100010000, 101010100}) {
            MapleMap map = BotMaps.real(id);
            BotNav nav = BotNav.of(map);
            List<BotNav.Edge> ropes = ropesUp(nav);
            assertFalse(ropes.isEmpty(), "map " + id + " has no rope edge");
            for (BotNav.Edge e : ropes) {
                BotBody body = startBeside(map, nav, e);
                assertNotNull(body, "no floor beside " + e);
                assertTrue(walkTo(nav, body, nav.plats.get(e.to()).centre(), 30), "map " + id + " stuck on " + e + " at " + body.phys.xi() + "," + body.phys.yi());
                assertTrue(body.phys.onGround());
            }
        }
    }

    /** A resting bot climbs to the height no floor mob reaches, holds there with no key, and comes back down to the same floor. */
    @Test
    void hangsOutOfTheMobsReachThenClimbsDown() {
        int tried = 0;
        for (int id : new int[]{HENESYS, 100010000, 101010100}) {
            MapleMap map = BotMaps.real(id);
            BotNav nav = BotNav.of(map);
            for (BotNav.Edge e : ropesUp(nav)) {
                BotBody body = startBeside(map, nav, e);
                BotNav.Plat foot = nav.plats.get(e.from());
                if (body == null || nav.hangRope(e.from(), new Point(e.x(), foot.y())) == null) {
                    continue;
                }
                BotNav.Edge rope = nav.hangRope(e.from(), new Point(body.phys.xi(), body.phys.yi()));
                int hangY = BotNav.hangY(rope, foot);
                BotRoute route = new BotRoute();
                long t = 0;
                for (; t < 40_000 && !(body.phys.climbing() && body.phys.yi() <= hangY); t += 50) {
                    body.advance(t + 50, Math.max(0, route.hang(nav, body, rope, hangY, true)));
                }
                String at = "map " + id + " rope " + rope + " at " + body.phys.xi() + "," + body.phys.yi() + " hangY " + hangY;
                assertTrue(body.phys.climbing() && body.phys.yi() <= hangY, "never hung: " + at);
                assertTrue(body.phys.yi() > hangY - 20 && body.phys.yi() >= rope.toY() + BotNav.HANG_BELOW_TOP - 20, "overshot: " + at);
                int y = body.phys.yi();
                for (long end = t + 3000; t < end; t += 50) {
                    body.advance(t + 50, Math.max(0, route.hang(nav, body, rope, hangY, true)));
                }
                assertTrue(body.phys.climbing() && Math.abs(body.phys.yi() - y) <= 6, "did not hold: " + at);
                int k = 0;
                for (long end = t + 30_000; t < end && k >= 0; t += 50) {
                    k = route.hang(nav, body, rope, hangY, false);
                    body.advance(t + 50, Math.max(0, k));
                }
                assertTrue(k < 0 && body.phys.onGround() && nav.platformAt(new Point(body.phys.xi(), body.phys.yi())) == e.from(), "did not come down: " + at);
                tried++;
            }
        }
        assertTrue(tried > 0, "no rope with a hanging stretch");
    }

    @Test
    void goPlatformUpARopeOnlyPathArrivesAndStopsBeingAway() {
        MapleMap map = BotMaps.real(HENESYS);
        BotNav nav = BotNav.of(map);
        BotNav.Edge e = ropesUp(nav).get(0);
        BotBody body = startBeside(map, nav, e);
        Point spot = nav.plats.get(e.to()).centre();
        Point start = new Point(body.phys.xi(), body.phys.yi());
        assertTrue(BotTarget.awayFromSpot(nav, start, spot), "reachable and elsewhere: he travels before fighting");
        assertTrue(BotNav.path(nav.bfs(e.from()), e.from(), e.to()).stream().anyMatch(h -> h.kind() == BotNav.Kind.ROPE || h.kind() == BotNav.Kind.LADDER));
        assertTrue(walkTo(nav, body, spot, 30));
        assertFalse(BotTarget.awayFromSpot(nav, new Point(body.phys.xi(), body.phys.yi()), spot), "arrived: farming the spot's platform, no travel");
    }

    /** Henesys Hunting Ground I and II hang their portal to the next ground in the middle of a rope (in00): he climbs up to it from the floor, where the route used to end. */
    @Test
    void climbsToAPortalHangingInTheMiddleOfARope() {
        for (int[] c : new int[][]{{104040000, 1625, 216, 958, -851}, {104040001, 1233, -26, 854, -1231}}) {
            MapleMap map = BotMaps.real(c[0]);
            BotNav nav = BotNav.of(map);
            BotBody body = new BotBody(BotPhysics.forMap(map), c[1], BotNav.footingY(map.getFootholds().findBelow(new Point(c[1], c[2] - 30)), c[1]), 0);
            Point spot = new Point(c[3], c[4]);
            BotRoute route = new BotRoute();
            boolean there = false;
            for (long t = 0; t < 300_000 && !there; t += 50) {
                Point p = new Point(body.phys.xi(), body.phys.yi());
                int keys = 0;
                if (body.busy() && route.rope != null) {
                    there = body.phys.climbing() && p.y <= spot.y;
                    keys = Math.max(0, route.hang(nav, body, route.rope, spot.y, true));
                } else if (body.busy()) {
                    keys = route.busy(nav, body);
                } else {
                    route.rope = null;
                    int here = nav.platformOf(body.phys, p), dest = nav.platformAt(spot);
                    if (here != dest) {
                        keys = Math.max(0, route.toward(nav, body, here, dest, p.x));
                    } else if (Math.abs(spot.x - p.x) > BotTravel.STOP) {
                        keys = spot.x < p.x ? BotPhysics.LEFT : BotPhysics.RIGHT;
                    } else {
                        keys = Math.max(0, route.toSpot(nav, body, here, spot));
                    }
                }
                body.advance(t + 50, keys);
            }
            Point p = new Point(body.phys.xi(), body.phys.yi());
            assertTrue(there && Math.abs(p.x - spot.x) <= BotTravel.REACH_X && Math.abs(p.y - spot.y) <= BotTravel.REACH_Y, "map " + c[0] + " ended at " + p);
        }
    }

    @Test
    void platformLabelsMatchGeometry() {
        BotNav nav = BotNav.of(BotMaps.real(HENESYS));
        BotNav.Edge e = ropesUp(nav).get(0);
        BotNav.Plat low = nav.plats.get(e.from());
        Point me = low.centre();
        List<BotNav.Plat> near = nav.near(low.id(), me, 30);
        assertEquals(low, near.get(0), "P1 is the platform he stands on");
        for (BotNav.Plat p : near.subList(1, near.size())) {
            assertEquals(p.y() < me.y - 50, BotNav.relative(p, me).startsWith("above"), p + " vs " + BotNav.relative(p, me));
        }
        BotNav.Plat up = BotNav.toward(near.subList(1, near.size()), me, "up");
        assertNotNull(up);
        assertTrue(up.y() < me.y - 50);
        assertTrue(BotNav.relative(up, me).startsWith("above"));
    }
}
