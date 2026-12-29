package server.bot.move;

import server.bot.BotMaps;

import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotNavTest {
    @Test
    void routesOverShortestHopsAndReportsUnreachable() {
        BotNav.Edge ab = new BotNav.Edge(1, 2, BotNav.Kind.JUMP, 0, 50, 0);
        BotNav.Edge bc = new BotNav.Edge(2, 3, BotNav.Kind.LADDER, 0, 0, 0);
        BotNav.Edge ac = new BotNav.Edge(1, 3, BotNav.Kind.DROP, 0, 0, 0);
        BotNav.Edge cd = new BotNav.Edge(3, 4, BotNav.Kind.DROP, 0, 0, 0);
        Map<Integer, List<BotNav.Edge>> g = Map.of(1, List.of(ab, ac), 2, List.of(bc), 3, List.of(cd));
        assertEquals(List.of(ac, cd), BotNav.path(BotNav.bfs(g, 1), 1, 4));
        assertEquals(List.of(), BotNav.path(BotNav.bfs(g, 1), 1, 1));
        assertNull(BotNav.path(BotNav.bfs(g, 4), 4, 1));
        assertTrue(BotNav.airtime(70) < BotNav.airtime(10));
    }

    /** The stats a jump is checked at: no buff, Nimble Feet 3 (Skill.wz 0001002 level 3 speed 20), the client's caps. */
    @Test
    void jumpsAreCheckedAtTheStatsABotRunsAt() {
        assertArrayEquals(new int[][]{{100, 100}, {120, 100}, {140, 123}}, BotNavGraph.LEVELS);
    }

    @Test
    void westRockyMountainIsOneWalkableMap() {
        BotNav nav = BotNav.of(BotMaps.real(102020000));
        for (int[] pair : new int[][]{{111, 204}, {204, 111}, {139, 111}, {139, 204}}) { // east door, portal to the next map on the top ledge, the ground
            assertTrue(BotNav.path(BotNav.bfs(nav.graph, pair[0]), pair[0], pair[1]) != null, pair[0] + " -> " + pair[1]);
        }
    }

    /** Kerning's potion shop: the NPC stands on a closed box nobody can reach (platform 1); the spot is the floor under him. */
    @Test
    void aNpcOnAnIslandGetsTheReachableFloorNextToIt() {
        BotNav nav = BotNav.of(BotMaps.real(103000002));
        int door = nav.platformAt(BotMaps.portal(103000002, "out00"));
        Point npc = new Point(-297, -79);
        assertEquals(1, nav.platformAt(npc));
        Point spot = nav.reachable(door, npc);
        assertTrue(nav.platformAt(spot) != 1 && nav.platformAt(spot) != door, "spot " + spot);
        assertTrue(BotNav.path(BotNav.bfs(nav.graph, door), door, nav.platformAt(spot)) != null, "spot " + spot);
        assertTrue(Math.abs(spot.x - npc.x) <= 60, "spot " + spot);
        Point own = new Point(200, -67);
        assertEquals(own, nav.reachable(door, own));
    }

    /** New Leaf City's Free Market portal stands high over the street, up a chain of short run-ups; from the roof at (849, -989) no way leads to it. */
    @Test
    void aPortalOnALedgeIsReachedFromTheStreetAndNotFromAClosedRoof() {
        BotNav nav = BotNav.of(BotMaps.real(600000000));
        Point market = new Point(2021, 18);
        assertTrue(nav.reaches(nav.platformAt(new Point(4617, 501)), market));
        assertFalse(nav.reaches(nav.platformAt(new Point(849, -989)), market));
        assertTrue(nav.reaches(nav.platformAt(market), market));
        assertTrue(nav.reaches(-1, market));
    }

    private static boolean reaches(int map, int from, int to) {
        BotNav nav = BotNav.of(BotMaps.real(map));
        return BotNav.path(BotNav.bfs(nav.graph, from), from, to) != null;
    }

    /** A full jump rises 77 px: the 76 px floor over the stair step is reachable, and he drops from it onto the step. */
    @Test
    void fullHeightJumpReachesTheFloorAbove() {
        assertTrue(reaches(101000001, 18, 17));
    }

    /** Free Market and Kerning stairs are portals whose target is on the same map: a platform 270 px up is reached by walking into one. */
    @Test
    void sameMapPortalLinksPlatforms() {
        assertTrue(reaches(910000000, 49, 28));
        assertTrue(reaches(103000000, 161, 162));
    }

    /** Platform 1107 of map 101020000 floats beside the middle of a rope (x -98, y -3659..-2267) that only its foot platform 963 and a platform at its top reach: a player hops off sideways at its height. */
    @Test
    void ropeHopOffReachesAFloorBesideTheMiddleOfTheRope() {
        BotNav nav = BotNav.of(BotMaps.real(101020000));
        Map<Integer, List<BotNav.Edge>> classic = new java.util.HashMap<>();
        nav.graph.forEach((k, es) -> classic.put(k, es.stream().filter(e -> e.hop() == 0).toList()));
        assertNull(BotNav.path(BotNav.bfs(classic, 963), 963, 1107));
        List<BotNav.Edge> path = BotNav.path(BotNav.bfs(nav.graph, 963), 963, 1107);
        assertEquals(1, path.size());
        assertEquals(BotNav.Kind.ROPE, path.get(0).kind());
        assertEquals(1, path.get(0).hop());
    }

    /** Live NAV_FAIL gaps: a ladder whose foot stands 1 px off its floor, a step onto a ledge from stacked floors, a rope jumped to from a ledge beside it (and a catch chain from there), a step onto the rim of a floor. */
    @Test
    void liveNavGapsAreWalkable() {
        for (int[] c : new int[][]{{105050200, 24, 425}, {103030000, 185, 87}, {107000500, 5, 154}, {120010000, 24, 27}, {200000000, 393, 279}}) {
            assertTrue(reaches(c[0], c[1], c[2]), c[0] + ": " + c[1] + " -> " + c[2]);
        }
    }

    @Test
    void aLadderBeyondTheLedgeIsCaughtByARunningJump() {
        BotNav nav = BotNav.of(BotMaps.real(200000000));
        assertTrue(nav.graph.get(70).stream().anyMatch(e -> e.to() == 314 && e.grabX() == 2739 && e.kind() == BotNav.Kind.LADDER));
    }

    @Test
    void describesAndPicksPlatformsRelativeToTheBot() {
        BotNav.Plat up = new BotNav.Plat(2, 0, 300, 150, 100);
        BotNav.Plat downLeft = new BotNav.Plat(3, -500, -200, -350, 400);
        BotNav.Plat right = new BotNav.Plat(4, 600, 900, 750, 270);
        Point me = new Point(100, 220);
        assertEquals("above, 120px up", BotNav.relative(up, me));
        assertEquals("below-left, 180px down", BotNav.relative(downLeft, me));
        assertEquals("nearby", BotNav.relative(new BotNav.Plat(5, 0, 300, 150, 250), me));
        assertEquals(up, BotNav.toward(List.of(up, downLeft, right), me, "up"));
        assertEquals(downLeft, BotNav.toward(List.of(up, downLeft, right), me, "down"));
        assertEquals(right, BotNav.toward(List.of(up, downLeft, right), me, "right"));
        assertNull(BotNav.toward(List.of(up, right), me, "left"));
    }
}
