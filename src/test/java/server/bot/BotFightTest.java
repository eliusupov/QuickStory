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
    void areaSkillBeatsSingleOnlyWithEnoughMobsAndMpCostWeighsIn() {
        assertTrue(BotFight.score(130, 1, 5, 12) > BotFight.score(260, 1, 1, 12));
        assertTrue(BotFight.score(130, 1, 1, 12) < BotFight.score(260, 1, 1, 12));
        assertTrue(BotFight.score(260, 1, 1, 60) < BotFight.score(100, 1, 1, 0) * 2);
    }

    @Test
    void speedMinDamageAndReachBox() {
        assertTrue(BotFight.interval(4, 0.5) < BotFight.interval(7, 0.5));
        assertTrue(BotFight.minDamage(1000, 4.0, 50, 10) < 1000);
        assertTrue(BotFight.minDamage(1000, 4.0, 50, 10) > 0);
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
