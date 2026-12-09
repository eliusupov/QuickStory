package server.bot.fight;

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
        assertEquals(1, h.direction(), "mob on his right: knocked left, byte 1");
        assertEquals(0, touch(100100, true, 12, 510, 100).direction());
        assertEquals(-1, h.attack());
        assertEquals(12, h.pad());
    }

    private static final BotHit.Body BEGINNER = new BotHit.Body(1, 0, 4, 4, 4, 4);
    private static final BotHit.Body WARRIOR50 = new BotHit.Body(50, 110, 100, 4, 4, 4);

    @Test
    void damageBelowTheStandardDefenseAddsDamage() {
        // emulated v84 results at roll 0: lvl-1 beginner vs snail (lvl 1, PAD 12), StandardPDD[0][1] = 7
        BotHit.Hit snail = new BotHit.Hit(-1, 12, false, 0);
        assertEquals(3, snail.damage(0, BotHit.standardPdd(0, 1), 1, BEGINNER, fixed(0)));
        assertEquals(1, snail.damage(5, BotHit.standardPdd(0, 1), 1, BEGINNER, fixed(0)));
        // lvl-50 warrior STR 100 vs lvl-22 mob PAD 90, StandardPDD[1][50] = 261
        BotHit.Hit mob = new BotHit.Hit(0, 90, false, 0);
        assertEquals(261, BotHit.standardPdd(110, 50));
        assertEquals(98, mob.damage(0, 261, 22, WARRIOR50, fixed(0)));
        assertEquals(53, mob.damage(100, 261, 22, WARRIOR50, fixed(0)));
        assertEquals(8, mob.damage(200, 261, 22, WARRIOR50, fixed(0)));
        assertEquals(1, mob.damage(400, 261, 22, WARRIOR50, fixed(0)));
    }

    @Test
    void damageRollPadCapAndLevelGapBranch() {
        BotHit.Hit h = new BotHit.Hit(0, 100, false, 0);
        // def 0, table 0: roll 0.8 / 0.85 x PAD x PAD / 100
        assertEquals(80, h.damage(0, 0, 1, BEGINNER, fixed(0)));
        assertEquals(85, h.damage(0, 0, 1, BEGINNER, fixed(1)));
        assertEquals(new BotHit.Hit(0, 1999, false, 0).damage(0, 0, 1, BEGINNER, fixed(1)), new BotHit.Hit(0, 5000, false, 0).damage(0, 0, 1, BEGINNER, fixed(1)));
        // below the table with the player under the mob's level: factor 1.3 instead of 13 / (13 + gap); S = 4, k = 0.285
        double c = 1 / 550.0 + 0.285;
        assertEquals((int) (80 - (c * -10 * 1.3 + 0.285 * 10)), h.damage(10, 20, 30, BEGINNER, fixed(0)));
        assertEquals((int) (80 - (c * -10 * 13 / 13 + 0.285 * 10)), h.damage(10, 20, 1, BEGINNER, fixed(0)));
    }

    @Test
    void magicDamageUsesMadAndStatTerm() {
        BotHit.Hit m = new BotHit.Hit(0, 100, true, 0);
        // 0.75 x 100 x 100 / 100 = 75 minus (0.2 x 20 + 14 / 7 + 12 / 6 + 10) x k = 18 k
        BotHit.Body mage = new BotHit.Body(30, 200, 14, 12, 4, 20);
        BotHit.Body warrior = new BotHit.Body(30, 110, 14, 12, 4, 20);
        assertEquals(69, m.damage(10, 999, 30, mage, fixed(0)));
        assertEquals(70, m.damage(10, 999, 30, warrior, fixed(0)));
        assertEquals(1, m.damage(1999, 0, 30, mage, fixed(0)));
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
        assertEquals(1, h.direction(), "a mob facing left knocks him left");
        assertEquals(0, atk(2230108, false, 0, 395).direction());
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
        assertTrue(BotHurt.vulnerable(10_000, 0));
        assertFalse(BotHurt.vulnerable(10_000 + 1999, until));
        assertTrue(BotHurt.vulnerable(until, until));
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
