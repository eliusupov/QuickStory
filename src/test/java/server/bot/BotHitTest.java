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

    private static Random fixed(double v) {
        return new Random() {
            @Override
            public double nextDouble() {
                return v;
            }
        };
    }

    @Test
    void touchKnockbackSide() {
        BotHit.Hit h = touch(100100, true, 12, 490, 100);
        assertEquals(0, h.direction());
        assertEquals(1, touch(100100, true, 12, 510, 100).direction());
        assertEquals(-1, h.attack());
        assertEquals(12, h.pad());
    }

    @Test
    void damageIsPadSquaredMinusHalfDefenseAndStandardTerm() {
        BotHit.Hit h = new BotHit.Hit(0, 100, false, 0);
        assertEquals(80, h.damage(0, 0, fixed(0)));
        assertEquals(85, h.damage(0, 0, fixed(1)));
        assertEquals(320, new BotHit.Hit(0, 200, false, 0).damage(0, 0, fixed(0)));
        assertEquals(80 - 25, h.damage(50, 0, fixed(0)));
        assertEquals(1, h.damage(1000, 0, fixed(1)));
        assertEquals(BotHit.MAX_DAMAGE, new BotHit.Hit(0, 3500, false, 0).damage(0, 0, fixed(1)));
        // table term: warrior lv30 StandardPDD 154, def 100: 80 - (50 - 0.22 * 154)
        assertEquals((int) (80 - (50 - 0.22 * 154)), h.damage(100, 154, fixed(0)));
        assertEquals((int) (85 - (50 - 0.22 * 154)), h.damage(100, 154, fixed(1)));
        // magic rolls 0.75..0.80 and has no table term
        assertEquals(75, new BotHit.Hit(0, 100, true, 0).damage(0, 154, fixed(0)));
    }

    @Test
    void standardPddTable() {
        assertEquals(154, BotHit.standardPdd(110, 30));
        assertEquals(494, BotHit.standardPdd(112, 100));
        assertEquals(494, BotHit.standardPdd(100, 150));
        assertEquals(7, BotHit.standardPdd(0, 1));
        assertEquals(0, BotHit.standardPdd(100, 5));
    }

    @Test
    void mobAttackRangeFromData() {
        BotHit.Hit h = atk(2230108, true, 0, 420);
        assertNotNull(h);
        assertEquals(0, h.attack());
        assertEquals(100, h.pad());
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

    @Test
    void missPercentClampsAndLevelGap() {
        // mob 2230108: acc 55, level 22
        assertEquals(100 * 20 / (4.5 * 55), BotHit.missPercent(55, 20, 22, 30, 110), 1e-9);
        assertEquals(100 * 14 / (4.5 * 55), BotHit.missPercent(55, 20, 22, 10, 110), 1e-9);
        assertEquals(2, BotHit.missPercent(55, 0, 22, 30, 110));
        assertEquals(80, BotHit.missPercent(55, 999, 22, 30, 110));
        assertEquals(5, BotHit.missPercent(55, 0, 22, 30, 420));
        assertEquals(95, BotHit.missPercent(55, 999, 22, 30, 420));
        assertEquals(100 * 100 / (4.5 * 100), BotHit.missPercent(100, 100, 5, 5, 110), 1e-9);
    }

    @Test
    void dodgeRolls() {
        assertTrue(BotHit.dodged(2230108, 999, 22, 30, 110, false, fixed(0.5)));
        assertFalse(BotHit.dodged(2230108, 999, 22, 30, 110, false, fixed(0.85)));
        assertFalse(BotHit.dodged(2230108, 0, 22, 30, 110, false, fixed(0.03)));
        assertTrue(BotHit.dodged(2230108, 0, 22, 30, 420, false, fixed(0.04)));
        // magic: no miss while avoid <= acc, miss when the roll in 0.1A..A passes acc
        assertFalse(BotHit.dodged(2230108, 55, 22, 30, 110, true, fixed(1)));
        assertTrue(BotHit.dodged(2230108, 110, 22, 30, 110, true, fixed(1)));
        assertFalse(BotHit.dodged(2230108, 110, 22, 30, 110, true, fixed(0)));
    }
}
