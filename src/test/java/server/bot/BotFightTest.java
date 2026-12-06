package server.bot;

import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotFightTest {
    @Test
    void hitChanceFollowsAccuracyVsAvoid() {
        assertEquals(1, BotFight.hitChance(5, 0, 0));
        assertEquals(0, BotFight.hitChance(10, 10, 0));
        assertEquals(1, BotFight.hitChance(100, 10, 0));
        assertTrue(BotFight.hitChance(30, 10, 5) < BotFight.hitChance(30, 10, 0));
    }

    @Test
    void knownDamageValues() {
        assertEquals(0.1, BotFight.mastery(0), 1e-9);
        assertEquals(0.6, BotFight.mastery(10), 1e-9);
        assertEquals(0.15, BotFight.mastery(1), 1e-9);
        // (460*0.9*0.6 + 20) / (460 + 20) * 1000 = 559.2
        assertEquals(559, BotFight.minDamage(1000, 4.6, 100, 20, 0.6));
        assertEquals(1000 - 50 * 0.5, BotFight.afterDefense(1000, 0, 50, 0.5), 1e-9);
        assertEquals(900 * 0.9 - 20 * 0.6, BotFight.afterDefense(900, 10, 20, 0.6), 1e-9);
        assertEquals(1000 * 0.97 - 10, BotFight.afterDefense(1000, 3, 20, 0.5), 1e-9);
        assertEquals(1000 - 10, BotFight.afterDefense(1000, -5, 20, 0.5), 1e-9);
        assertEquals(1, BotFight.afterDefense(5, 0, 500, 0.6));
        assertEquals(60 / (1.84 * 20) - 1, BotFight.hitChance(60, 20, 0), 1e-9);
        assertEquals(60 / ((1.84 + 0.07 * 10) * 20) - 1, BotFight.hitChance(60, 20, 10), 1e-9);
    }

    @Test
    void pickTakesDamagePerSecondThenCheapestWithinTheRollNoise() {
        var fast = new BotFight.Cand(100, 1000, 5, 0.1);
        var slow = new BotFight.Cand(150, 2000, 0, 0.1);
        var close = new BotFight.Cand(95, 1000, 0, 0.1);
        var none = new BotFight.Cand(0, 1000, 0, 0.1);
        assertEquals(1, BotFight.pick(java.util.List.of(none, fast, slow), 0, new java.util.Random(1)));
        assertEquals(2, BotFight.pick(java.util.List.of(none, fast, close), 0, new java.util.Random(1)), "5% apart is inside the 10% noise: the free one wins");
        assertEquals(-1, BotFight.pick(java.util.List.of(none), 0, new java.util.Random(1)));
    }

    @Test
    void minDamageAndReachBox() {
        assertTrue(BotFight.minDamage(1000, 4.0, 50, 10, 0.1) < 1000);
        assertTrue(BotFight.minDamage(1000, 4.0, 50, 10, 0.1) > 0);
        Point lt = new Point(-88, -62);
        Point rb = new Point(-18, -6);
        assertTrue(BotFight.box(new Point(500, 100), true, lt, rb).contains(450, 100));
        assertFalse(BotFight.box(new Point(500, 100), true, lt, rb).contains(550, 100));
        assertTrue(BotFight.box(new Point(500, 100), false, lt, rb).contains(550, 100));
    }

    @Test
    void readsWeaponAndMobDataWhenWzIsPresent() {
        int[] w = BotFight.weapon(0);
        assertEquals(6, w[0]);
        assertEquals(4, BotFight.weapon(1302000)[0]);
        assertEquals(-88, BotFight.weapon(1302000)[1]);
        assertEquals(0, BotFight.mob(100100)[0]);
    }
}
