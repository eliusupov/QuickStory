package server.bot;

import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotHitTest {
    private static BotHit.Hit touch(int id, boolean left, int pa, int botX, int botY) {
        return BotHit.touching(id, new Point(500, 100), left, pa, botX, botY);
    }

    private static BotHit.Hit atk(int id, boolean left, int idx, int botX) {
        return BotHit.attacking(id, new Point(500, 100), left, 50, idx, botX, 100);
    }

    @Test
    void snailTouchOverlapAndFacingFlip() {
        assertNotNull(touch(100100, true, 12, 485, 100));
        assertNull(touch(100100, true, 12, 560, 100));
        assertNull(touch(100100, true, 12, 500, 160));
        assertNull(touch(100100, true, 12, 521, 100));
        assertNotNull(touch(100100, false, 12, 516, 100));
        assertNull(touch(100100, false, 12, 520, 100));
    }

    @Test
    void touchDamageAndKnockbackSide() {
        BotHit.Hit h = touch(100100, true, 12, 490, 100);
        assertEquals(0, h.direction());
        assertEquals(1, touch(100100, true, 12, 510, 100).direction());
        assertEquals(-1, h.attack());
        assertEquals(9, h.min());
        assertEquals(12, h.max());
        Random r = new Random(1);
        for (int i = 0; i < 100; i++) {
            int d = h.damage(0, r);
            assertTrue(d >= 9 && d <= 12);
            assertTrue(h.damage(20, r) <= 12);
        }
    }

    @Test
    void mobAttackRangeFromData() {
        BotHit.Hit h = atk(2230108, true, 0, 420);
        assertNotNull(h);
        assertEquals(0, h.attack());
        assertEquals(100, h.max());
        assertNull(atk(2230108, true, 0, 800));
        assertNull(atk(2230108, true, 5, 420));
        assertNotNull(atk(2230108, true, 0, 605));
        assertNull(atk(2230108, true, 0, 395));
        assertNull(atk(2230108, false, 0, 605));
        assertNotNull(atk(2230108, false, 0, 395));
    }

    @Test
    void oneHitPerInvincibilityWindow() {
        long until = 10_000 + 2000;
        assertTrue(Bot.vulnerable(10_000, 0));
        assertFalse(Bot.vulnerable(10_000 + 1999, until));
        assertTrue(Bot.vulnerable(until, until));
    }
}
