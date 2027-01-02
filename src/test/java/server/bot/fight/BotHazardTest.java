package server.bot.fight;

import server.bot.BotPackets;
import server.bot.physics.BotPhysics;

import net.packet.InPacket;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotHazardTest {
    private static BotHazard.Obstacle trap(int damage, int forceHp, int skill, int level, int dir) {
        int[] f = BotHazard.force(dir, false);
        return new BotHazard.Obstacle(List.of(new BotHazard.Frame(0, 100, null), new BotHazard.Frame(100, 200, new int[]{0, -60, 40, 0})),
                200, damage, forceHp, skill, level, f[0], f[1]);
    }

    @Test
    void thresholdIsSixHundredPixelsOfTerminalFall() {
        assertEquals(29, BotHazard.FREE_FALL_TICKS);
        assertNull(BotHazard.fall(29 * 30, true));
        assertEquals(36 - 336 / 12, BotHazard.fall(30 * 30, true).damage());
        assertEquals(36 - 336 / 42, BotHazard.fall(60 * 30, true).damage());
    }

    @Test
    void fallKnockbackFollowsFacingAndPacketIsMinusThree() {
        BotHazard.Hit h = BotHazard.fall(40 * 30, false);
        assertEquals(-270, h.vx());
        assertEquals(-270, h.vy());
        assertEquals(0, h.data());
        InPacket p = BotPackets.in(BotHazard.packet(7, h.damage(), h.data()));
        assertEquals(7, p.readInt());
        assertEquals(-3, p.readByte());
        assertEquals(0, p.readByte());
        assertEquals(h.damage(), p.readInt());
        assertEquals(0, p.readShort());
        assertEquals(0, p.readByte());
        assertEquals(0, p.available());
    }

    @Test
    void aLongDropOnTheRealPhysicsHurtsAndAShortOneDoesNot() {
        BotPhysics.Field flat = BotPhysics.Field.of(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}, {2, -1000, -2000, 1000, -2000, 0, 0}}, new int[][]{}, false, 1.0, null);
        for (int[] c : new int[][]{{-1500, 1}, {-100, 0}}) {
            BotPhysics b = new BotPhysics(flat);
            b.place(0, c[0]);
            for (int i = 0; i < 1000; i++) {
                b.step(BotPhysics.TICK_MS, 0);
            }
            assertTrue(b.onGround());
            assertEquals(c[1] == 1, BotHazard.fall(b.takeFallMs(), true) != null);
            assertEquals(0, b.takeFallMs());
        }
    }

    @Test
    void trapRollsTenPercentAroundTheBaseAndCarriesTheMobSkill() {
        BotHazard.Obstacle o = trap(440, -1, 123, 25, 9);
        Random rnd = new Random(1);
        assertNull(BotHazard.trap(List.of(o), 20, 0, 20, 0, 500, 0, rnd), "unarmed frame");
        assertNull(BotHazard.trap(List.of(o), 100, 0, 100, 0, 500, 100, rnd), "outside the box");
        for (int i = 0; i < 200; i++) {
            BotHazard.Hit h = BotHazard.trap(List.of(o), 20, 0, 20, 0, 500, 100, rnd);
            assertTrue(h.damage() >= 396 && h.damage() <= 484);
            assertEquals((123 << 8) | 25, h.data());
            assertEquals(-239, h.vx(), 1e-9);
            assertEquals(-320, h.vy(), 1e-9);
        }
        BotHazard.Hit small = BotHazard.trap(List.of(trap(5, -1, 0, 0, 0)), 10, 0, 10, 0, 500, 100, rnd);
        assertEquals(5, small.damage());
        assertEquals(0, small.data());
    }

    @Test
    void forceHpDropsHimToThatHpOrKillsHimAtOrBelowIt() {
        assertEquals(400, BotHazard.trap(List.of(trap(50000, 100, 0, 0, 9)), 10, 0, 10, 0, 500, 100, new Random()).damage());
        assertEquals(80, BotHazard.trap(List.of(trap(50000, 100, 0, 0, 9)), 10, 0, 10, 0, 80, 100, new Random()).damage());
    }

    @Test
    void forceIsTheAngleNinetyMinusThirtyDirAsRadians() {
        assertArrayEquals(new int[]{400, 0}, BotHazard.force(3, false));
        assertArrayEquals(new int[]{-179, 357}, BotHazard.force(6, false));
        assertArrayEquals(new int[]{-239, -320}, BotHazard.force(9, false));
        assertArrayEquals(new int[]{393, -70}, BotHazard.force(12, false));
        assertArrayEquals(new int[]{-400, 0}, BotHazard.force(3, true));
        assertArrayEquals(new int[]{0, 0}, BotHazard.force(0, true));
    }

    @Test
    void trapWithoutDirectionPushesAlongTheLastMoveAndUpUnlessFalling() {
        List<BotHazard.Obstacle> o = List.of(trap(5, -1, 0, 0, 0));
        BotHazard.Hit left = BotHazard.trap(o, 5, 0, 9, 0, 500, 100, new Random());
        BotHazard.Hit right = BotHazard.trap(o, 35, 0, 31, 0, 500, 100, new Random());
        BotHazard.Hit still = BotHazard.trap(o, 20, 0, 20, 0, 500, 100, new Random());
        BotHazard.Hit falling = BotHazard.trap(o, 20, 0, 20, -4, 500, 100, new Random());
        assertEquals(-270, left.vx());
        assertEquals(270, right.vx());
        assertEquals(0, still.vx());
        assertEquals(-270, still.vy());
        assertEquals(0, falling.vy());
    }

    @Test
    void theBodyRectIsStrictAndTheLastOverlappingObstacleDecides() {
        BotHazard.Obstacle hurts = trap(5, -1, 0, 0, 0), harmless = trap(0, -1, 0, 0, 0);
        assertNull(BotHazard.trap(List.of(hurts), 62, 0, 62, 0, 500, 100, new Random()), "x + 22 reaches the box edge only");
        assertNull(BotHazard.trap(List.of(hurts), 20, 65, 20, 65, 500, 100, new Random()), "head touches the box bottom only");
        assertEquals(5, BotHazard.trap(List.of(hurts), 61, 0, 61, 0, 500, 100, new Random()).damage());
        assertNull(BotHazard.trap(List.of(hurts, harmless), 20, 0, 20, 0, 500, 100, new Random()));
    }

    @Test
    void realMapObstaclesLoadAndMapsWithoutAnyAreEmpty() {
        assertFalse(BotHazard.obstacles(101000103).isEmpty());
        assertTrue(BotHazard.obstacles(100000000).isEmpty());
    }

    @Test
    void damageCheckFreeMapsAreFallFree() {
        assertTrue(BotHazard.fallFree(970020001));
        assertFalse(BotHazard.fallFree(100000000));
    }

    @Test
    void darknessLetsALineHitOnlyTwentyPercent() {
        assertEquals(0.2, BotEngage.lineChance(true, 0.99));
        assertEquals(0.99, BotEngage.lineChance(false, 0.99));
    }

    /** Orbis PQ's music room (Map.wz 920010400, Obj.wz trap/moving/artificiality/3): the spikes on the step at -2521,-270 are up 1330 ms and down 1000. */
    @Test
    void timedTrapsHaveAGap() {
        assertTrue(BotHazard.timed(920010400));
        assertTrue(BotHazard.trapped(920010400, -2521, -270, 2330L * 1000 + 600), "up");
        org.junit.jupiter.api.Assertions.assertFalse(BotHazard.trapped(920010400, -2521, -270, 2330L * 1000 + 1800), "down");
        org.junit.jupiter.api.Assertions.assertFalse(BotHazard.timed(920010000), "no trap in the clouds");
    }
}
