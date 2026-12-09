package server.bot.physics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static server.bot.physics.BotPhysics.*;

class BotPhysicsTest {
    private static final int[][] NO_LADDERS = {};

    private static BotPhysics.Field field(int[][] fhs, int[][] ladders, boolean swim, double slip) {
        return BotPhysics.Field.of(fhs, ladders, swim, slip, null);
    }

    private static BotPhysics.Field flat() {
        return field(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, false, 1.0);
    }

    private static BotPhysics bot(BotPhysics.Field fl, double x, double y) {
        BotPhysics b = new BotPhysics(fl);
        b.place(x, y);
        return b;
    }

    private static void run(BotPhysics b, int ms, int keys) {
        for (int t = 0; t < ms; t += TICK_MS) {
            b.step(TICK_MS, keys);
        }
    }

    @Test
    void maxJumpHeightIsAboutSeventySevenPixels() {
        BotPhysics b = bot(flat(), 0, 0);
        double top = 0;
        b.step(TICK_MS, JUMP);
        for (int i = 0; i < 200; i++) {
            b.step(TICK_MS, 0);
            top = Math.min(top, b.y());
        }
        assertEquals(77, -top, 4); // jumpSpeed^2 / (2 * gravityAcc)
        assertTrue(b.onGround());
        assertEquals(0.0, b.y());
    }

    @Test
    void jumpAndWalkStatsScale() {
        BotPhysics b = bot(flat(), 0, 0);
        b.setStats(140, 123);
        run(b, 2000, RIGHT);
        assertEquals(125 * 1.4, b.hspeedPxPerSec(), 3);
        BotPhysics j = bot(flat(), 0, 0);
        j.setStats(100, 123);
        j.step(TICK_MS, JUMP);
        double top = 0;
        for (int i = 0; i < 200; i++) {
            j.step(TICK_MS, 0);
            top = Math.min(top, j.y());
        }
        assertEquals(77 * 1.23 * 1.23, -top, 6);
    }

    @Test
    void walkSpeedOnFlatGroundIs125() {
        BotPhysics b = bot(flat(), -500, 0);
        run(b, 1500, RIGHT);
        double x0 = b.x();
        run(b, 990, RIGHT);
        assertEquals(125 * 0.99, b.x() - x0, 1);
        assertEquals(WALK, b.state());
    }

    @Test
    void walkingOffAnEdgeFallsAndLandsExactlyOnTheLowerFoothold() {
        BotPhysics.Field fl = field(new int[][]{{1, -100, 0, 100, 0, 0, 0}, {2, -1000, 300, 1000, 300, 0, 0}}, NO_LADDERS, false, 1.0);
        BotPhysics b = bot(fl, 0, 0);
        run(b, 1000, RIGHT);
        assertTrue(b.x() > 100);
        assertTrue(b.y() > 0 || b.state() == FALL);
        double maxFall = 0;
        for (int i = 0; i < 300; i++) {
            b.step(TICK_MS, 0);
            maxFall = Math.max(maxFall, b.vspeedPxPerSec());
        }
        assertEquals(300.0, b.y());
        assertEquals(2, b.foothold());
        assertTrue(b.onGround());
        assertTrue(maxFall <= 670.5 && maxFall > 600);
    }

    @Test
    void aWallStopsHim() {
        BotPhysics.Field fl = field(new int[][]{{1, -500, 0, 100, 0, 0, 2}, {2, 100, 0, 100, -200, 1, 0}, {3, 300, 0, 600, 0, 0, 0}}, NO_LADDERS, false, 1.0);
        BotPhysics b = bot(fl, 0, 0);
        run(b, 3000, RIGHT);
        assertEquals(100.0, b.x());
        assertEquals(0.0, b.hspeedPxPerSec());
        assertEquals(STAND, b.state() == WALK ? STAND : b.state());
    }

    @Test
    void mapWallStopsHimAndFallingOutIsReported() {
        BotPhysics.Field fl = field(new int[][]{{1, -100, 0, 100, 0, 0, 0}}, NO_LADDERS, false, 1.0);
        BotPhysics b = bot(fl, 0, 0);
        run(b, 4000, RIGHT);
        assertEquals(70.0, b.x()); // right-most foothold end minus 30
        assertTrue(b.onGround());
        BotPhysics c = bot(field(new int[][]{{1, -100, 0, 100, 0, 0, 0}, {2, 250, 0, 400, 0, 0, 0}}, NO_LADDERS, false, 1.0), 150, -50);
        run(c, 3000, 0);
        assertTrue(c.fellOut());
    }

    @Test
    void ladderClimbSpeedAndExitAtTheTop() {
        BotPhysics.Field fl = field(new int[][]{{1, -500, 0, 500, 0, 0, 0}, {2, -500, -300, 500, -300, 0, 0}},
                new int[][]{{0, -298, 0, 1}}, false, 1.0);
        BotPhysics b = bot(fl, 0, 0);
        b.step(TICK_MS, UP);
        assertTrue(b.climbing());
        double y0 = b.y();
        run(b, 990, UP);
        assertEquals(130 * 0.99, y0 - b.y(), 2); // 3 x LadderSpeed 1.3 px per 30 ms tick
        run(b, 2000, UP);
        assertFalse(b.climbing());
        run(b, 500, 0);
        assertEquals(-300.0, b.y());
        assertTrue(b.onGround());
    }

    @Test
    void jumpOffALadderSideways() {
        BotPhysics.Field fl = field(new int[][]{{1, -500, 0, 500, 0, 0, 0}}, new int[][]{{0, -300, 0, 0}}, false, 1.0);
        BotPhysics b = bot(fl, 0, 0);
        run(b, 600, UP);
        assertTrue(b.climbing());
        b.step(TICK_MS, JUMP | RIGHT);
        assertFalse(b.climbing());
        run(b, 100, RIGHT);
        run(b, 100, 0);
        assertTrue(b.x() > 5);
        run(b, 40, UP); // cooldown keeps him from re-grabbing at once
        assertFalse(b.climbing());
    }

    @Test
    void downJumpDropsThroughToTheFoothold() {
        BotPhysics.Field fl = field(new int[][]{{1, -500, 0, 500, 0, 0, 0}, {2, -500, 150, 500, 150, 0, 0}}, NO_LADDERS, false, 1.0);
        BotPhysics b = bot(fl, 0, 0);
        run(b, 100, DOWN);
        assertEquals(PRONE, b.state());
        b.step(TICK_MS, DOWN | JUMP);
        run(b, 1000, 0);
        assertEquals(150.0, b.y());
        assertEquals(2, b.foothold());
    }

    @Test
    void iceSlidesFartherThanNormalGround() {
        BotPhysics.Field ice = field(new int[][]{{1, -3000, 0, 3000, 0, 0, 0}}, NO_LADDERS, false, 0.2);
        BotPhysics a = bot(ice, 0, 0);
        BotPhysics n = bot(flat(), 0, 0);
        run(a, 800, RIGHT);
        run(n, 800, RIGHT);
        double ax = a.x(), nx = n.x();
        run(a, 800, 0);
        run(n, 800, 0);
        assertTrue(a.x() - ax > 4 * (n.x() - nx) + 1);
    }

    @Test
    void slopeIsWalkedAlong() {
        BotPhysics.Field fl = field(new int[][]{{1, -500, 0, 0, 0, 0, 2}, {2, 0, 0, 200, 100, 1, 3}, {3, 200, 100, 700, 100, 2, 0}}, NO_LADDERS, false, 1.0);
        BotPhysics b = bot(fl, -100, 0);
        run(b, 4000, RIGHT);
        assertTrue(b.x() > 300);
        assertEquals(100.0, b.y());
        assertTrue(b.onGround());
    }

    @Test
    void frozenIgnoresInputKnockbackPushesBackAndUp() {
        BotPhysics b = bot(flat(), 0, 0);
        b.setImmobile(true);
        run(b, 500, RIGHT | JUMP);
        assertEquals(0.0, b.x());
        b.setImmobile(false);
        b.knockback(-270, -270);
        b.step(TICK_MS, 0);
        assertTrue(b.hurt() && b.x() < 0 && b.y() < 0);
        run(b, 1000, 0);
        assertTrue(b.onGround() && !b.hurt());
        assertNotEquals(0.0, b.x());
    }

    @Test
    void swimMapFallsSlowlyAndSwimsUp() {
        BotPhysics.Field fl = field(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, true, 1.0);
        BotPhysics b = bot(fl, 0, -100);
        run(b, 200, 0);
        assertEquals(SWIM, b.state());
        run(b, 200, UP);
        double y = b.y();
        run(b, 200, UP);
        assertTrue(b.y() < y);
        assertTrue(b.vspeedPxPerSec() > -145);
    }

    @Test
    void aPortalAFewPixelsUnderTheFloorStandsOnIt() {
        BotPhysics b = bot(flat(), 0, 3);
        run(b, 500, 0);
        assertTrue(b.onGround() && !b.fellOut());
        assertEquals(0.0, b.y());
    }

    @Test
    void stoppingOnASlopeKeepsHimOnIt() {
        BotPhysics.Field fl = field(new int[][]{{1, -500, 0, 0, 0, 0, 2}, {2, 0, 0, 400, -200, 1, 3}, {3, 400, -200, 900, -200, 2, 0}}, NO_LADDERS, false, 1.0);
        for (int walk = 1500; walk < 2600; walk += 37) {
            BotPhysics b = bot(fl, -100, 0);
            run(b, walk, RIGHT);
            run(b, 1500, 0);
            assertTrue(b.onGround() && !b.fellOut(), "walked " + walk + " ms, now " + b.x() + "," + b.y());
            assertEquals(Math.min(0.0, -0.5 * b.x()) < -200 ? -200 : Math.min(0.0, -0.5 * b.x()), b.y(), 1e-6);
        }
    }

    @Test
    void steppingDownTheFootOfALadderLandsOnTheFloor() {
        BotPhysics.Field fl = field(new int[][]{{1, -500, 0, 500, 0, 0, 0}}, new int[][]{{0, -300, -5, 1}}, false, 1.0);
        BotPhysics b = bot(fl, 0, 0);
        run(b, 50, UP);
        assertTrue(b.climbing());
        run(b, 600, DOWN);
        run(b, 500, 0);
        assertTrue(b.onGround() && !b.fellOut());
        assertEquals(0.0, b.y());
    }

    @Test
    void fallingFastAcrossAJointOfSteepFootholdsStillLands() {
        BotPhysics.Field fl = field(new int[][]{{1, 845, 1081, 866, 1092, 0, 2}, {2, 866, 1092, 876, 1111, 1, 3}, {3, 876, 1111, 900, 1130, 2, 0}}, NO_LADDERS, false, 1.0);
        for (int y0 = 300; y0 < 1075; y0 += 7) {
            for (int vx : new int[]{-60, -150, -270, -400, 150, 270}) {
                BotPhysics b = bot(fl, vx < 0 ? 890 : 850, y0);
                b.knockback(vx, 0);
                run(b, 3000, 0);
                assertTrue(b.onGround() && !b.fellOut(), "from y " + y0 + " pushed " + vx + ", now " + b.x() + "," + b.y());
            }
        }
    }

    @Test
    void placedPastTheMapEdgeHeDoesNotWalkFartherOut() {
        BotPhysics.Field fl = field(new int[][]{{1, -100, 0, 100, 0, 0, 0}}, NO_LADDERS, false, 1.0);
        BotPhysics b = bot(fl, 90, 0);
        run(b, 2000, RIGHT);
        assertEquals(70.0, b.x()); // put inside the map edge, no farther out
    }

    @Test
    void realMapsLoad() {
        assertEquals(1.0, BotPhysics.load(100000000).slip);
        assertEquals(0.2, BotPhysics.load(211000000).slip, 1e-6);
        assertEquals(null, BotPhysics.load(100000000).swim ? "swim" : null);
    }
}
