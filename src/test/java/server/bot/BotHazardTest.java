package server.bot;

import net.packet.InPacket;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotHazardTest {
    private static BotHazard.Obstacle trap(int damage, int forceHp, int skill, int level, int dir) {
        return new BotHazard.Obstacle(List.of(new BotHazard.Frame(0, 100, null), new BotHazard.Frame(100, 200, new int[]{0, -60, 40, 0})),
                200, damage, forceHp, skill, level, dir);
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
        assertNull(BotHazard.trap(List.of(o), 20, 0, 500, 0, rnd), "unarmed frame");
        assertNull(BotHazard.trap(List.of(o), 100, 0, 500, 100, rnd), "outside the box");
        for (int i = 0; i < 200; i++) {
            BotHazard.Hit h = BotHazard.trap(List.of(o), 20, 0, 500, 100, rnd);
            assertTrue(h.damage() >= 396 && h.damage() <= 484);
            assertEquals((123 << 8) | 25, h.data());
            assertEquals(-400, h.vx(), 1e-9);
            assertEquals(0, h.vy(), 1e-9);
        }
        BotHazard.Hit small = BotHazard.trap(List.of(trap(5, -1, 0, 0, -1)), 10, 0, 500, 100, rnd);
        assertEquals(5, small.damage());
        assertEquals(0, small.data());
    }

    @Test
    void forceHpDropsHimToThatHp() {
        assertEquals(400, BotHazard.trap(List.of(trap(50000, 100, 0, 0, 9)), 10, 0, 500, 100, new Random()).damage());
    }

    @Test
    void trapWithoutDirectionPushesAwayFromTheCentre() {
        BotHazard.Hit left = BotHazard.trap(List.of(trap(5, -1, 0, 0, -1)), 5, 0, 500, 100, new Random());
        BotHazard.Hit right = BotHazard.trap(List.of(trap(5, -1, 0, 0, -1)), 35, 0, 500, 100, new Random());
        assertEquals(-270, left.vx());
        assertEquals(270, right.vx());
        assertEquals(-270, left.vy());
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
        assertEquals(0.2, Bot.lineChance(true, 0.99));
        assertEquals(0.99, Bot.lineChance(false, 0.99));
    }
}
