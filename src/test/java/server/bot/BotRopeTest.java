package server.bot;

import org.junit.jupiter.api.Test;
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
                if ((e.kind() == BotNav.Kind.ROPE || e.kind() == BotNav.Kind.LADDER) && e.toY() < nav.plats.get(e.from()).y()) {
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
            } else if (Bot.awayFromSpot(nav, p, spot)) {
                keys = Math.max(0, route.toward(nav, body, nav.platformAt(p), nav.platformAt(spot), p.x));
            } else if (nav.platformAt(p) == nav.platformAt(spot)) {
                return true;
            }
            body.advance(t + 50, keys);
        }
        return false;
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

    @Test
    void goPlatformUpARopeOnlyPathArrivesAndStopsBeingAway() {
        MapleMap map = BotMaps.real(HENESYS);
        BotNav nav = BotNav.of(map);
        BotNav.Edge e = ropesUp(nav).get(0);
        BotBody body = startBeside(map, nav, e);
        Point spot = nav.plats.get(e.to()).centre();
        Point start = new Point(body.phys.xi(), body.phys.yi());
        assertTrue(Bot.awayFromSpot(nav, start, spot), "reachable and elsewhere: he travels before fighting");
        assertTrue(BotNav.path(nav.bfs(e.from()), e.from(), e.to()).stream().anyMatch(h -> h.kind() == BotNav.Kind.ROPE || h.kind() == BotNav.Kind.LADDER));
        assertTrue(walkTo(nav, body, spot, 30));
        assertFalse(Bot.awayFromSpot(nav, new Point(body.phys.xi(), body.phys.yi()), spot), "arrived: farming the spot's platform, no travel");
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
