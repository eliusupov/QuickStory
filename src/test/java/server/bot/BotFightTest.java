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
    void hitChanceIsTheClientsUniformRoll() {
        // p = 100 acc / (255 + 10 gap), x ~ U(0.7p, 1.3p), miss iff x < avoid
        assertEquals(1 / 24.0, BotFight.hitChance(100, 50, 0), 1e-9);
        assertEquals(0.6875, BotFight.hitChance(200, 50, 10), 1e-9);
        assertEquals(BotFight.hitChance(200, 50, 0), BotFight.hitChance(200, 50, -7), 1e-12);
        assertEquals(0, BotFight.hitChance(0, 5, 0));
        assertEquals(1, BotFight.hitChance(0, 0, 0));
        assertEquals(BotFight.hitChance(999, 300, 0), BotFight.hitChance(2000, 300, 0), 1e-12);
    }

    @Test
    void accuracyAndAvoidPerClass() {
        assertEquals(40 + 25, BotFight.baseAccuracy(110, 50, 50)); // warrior 0.8 / 0.5
        assertEquals(40 + 25, BotFight.baseAccuracy(210, 50, 50)); // mage
        assertEquals(30 + 15, BotFight.baseAccuracy(310, 50, 50)); // bowman 0.6 / 0.3
        assertEquals(30 + 15, BotFight.baseAccuracy(410, 50, 50)); // thief
        assertEquals(30 + 15, BotFight.baseAccuracy(500, 50, 50)); // pirate
        assertEquals(45 + 15, BotFight.baseAccuracy(510, 50, 50)); // Brawler 0.9 / 0.3
        assertEquals(25 + 12, BotFight.baseAvoid(110, 50, 50)); // LUK/2 + DEX/4
        assertEquals(25 + 75, BotFight.baseAvoid(512, 50, 50)); // Brawler DEX x 1.5
        assertEquals(25 + 6, BotFight.baseAvoid(520, 50, 50)); // Gunslinger DEX/8
    }

    @Test
    void knownDamageValues() {
        assertEquals(0.09, BotFight.mastery(0), 1e-9);
        assertEquals(0.54, BotFight.mastery(10), 1e-9);
        assertEquals(0.135, BotFight.mastery(1), 1e-9);
        // (460 * 0.54 + 20) / (460 + 20) * 1000 = 559.2
        assertEquals(559, BotFight.minDamage(1000, 4.6, 100, 20, BotFight.mastery(10)));
        assertEquals(4.4, BotFight.mult(1312000, 5, 9), 0);
        assertEquals(3.2, BotFight.mult(1312000, 16, 9), 0);
        assertEquals(5.0, BotFight.mult(1432000, 16, 9), 0);
        assertEquals(4.6, BotFight.mult(1402000, 16, 4.6), 0);
    }

    /** Rows {str, dex, mult, watk, step, gap, pdd, pct, rs, rp, damage} are the v84 client's own PDamage 0x7b2a06 output, run in Unicorn. */
    @Test
    void lineDamageEqualsTheClientFunction() {
        double[][] rows = {
                {130, 23, 4.6, 59, 1, -5, 0, 130, 7149204, 9419893, 363},
                {88, 35, 4.6, 93, 5, -5, 150, 100, 1725347, 9265501, 106},
                {153, 57, 4.6, 47, 10, 12, 0, 100, 7093963, 1981485, 275},
                {153, 39, 4.4, 55, 0, 0, 0, 260, 6899909, 9435267, 746},
                {87, 59, 3.2, 112, 0, 0, 150, 260, 8172184, 9251823, 616},
                {118, 35, 5.0, 86, 0, 0, 20, 100, 5701793, 6508550, 327},
                {157, 24, 3.0, 76, 0, -5, 150, 100, 2768597, 8365026, 53},
                {153, 40, 5.0, 111, 0, 3, 60, 260, 2624989, 9386986, 723},
                {169, 24, 4.8, 100, 0, -5, 60, 260, 5891379, 140069, 1304},
                {82, 49, 3.4, 84, 0, 3, 20, 260, 3207296, 7195259, 299},
                {130, 51, 4.6, 90, 3, -5, 20, 130, 3309983, 4104665, 382},
                {170, 46, 4.6, 75, 7, 3, 150, 100, 6849392, 9821629, 405},
        };
        for (double[] r : rows) {
            var a = new BotFight.Attacker((int) r[0], (int) r[1], r[2], (int) r[3], (int) r[4], 0, 0, 0, 0, 0, 0);
            assertEquals((int) r[10], BotFight.damage(a, r[2], (int) r[5], (int) r[6], (int) r[7], (int) r[8], (int) r[9]), java.util.Arrays.toString(r));
        }
        var a = new BotFight.Attacker(100, 20, 4.6, 50, 0, 0, 0, 0, 0, 0, 0);
        assertEquals(1, BotFight.damage(a, 4.6, 0, 1999, 100, 0, 0), "never below 1");
        assertEquals(199999, BotFight.damage(new BotFight.Attacker(60000, 20, 4.6, 999, 0, 0, 0, 0, 0, 0, 0), 4.6, 0, 0, 100, 0, 0), "display cap");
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
    void basicAttackOnlyWhenNoSkillDoesDamage() {
        var skill = new BotFight.Cand(100, 1000, 0, 0.1);
        var basic = new BotFight.Cand(300, 1000, 0, 0.1, true);
        var noDamage = new BotFight.Cand(0, 1000, 0, 0.1);
        for (int seed = 0; seed < 20; seed++) {
            assertEquals(0, BotFight.pick(java.util.List.of(skill, basic), 0.5, new java.util.Random(seed)), "the basic never beats a skill, not even by the human roll");
        }
        assertEquals(0, BotFight.pick(java.util.List.of(basic, noDamage), 0, new java.util.Random(1)));
        assertEquals(1, BotFight.pick(java.util.List.of(noDamage, basic), 1, new java.util.Random(1)));
    }

    @Test
    void masteryPerWeaponAndFinalAttackIsNotMelee() {
        assertEquals(1, BotFight.masterySkillIds(1332000).length);
        assertEquals(4200000, BotFight.masterySkillIds(1332000)[0]);
        assertEquals(4100000, BotFight.masterySkillIds(1472000)[0]);
        assertEquals(3120005, BotFight.masterySkillIds(1452000)[0]);
        assertEquals(3220004, BotFight.masterySkillIds(1462000)[0]);
        assertEquals(5100001, BotFight.masterySkillIds(1482000)[0]);
        assertEquals(5200000, BotFight.masterySkillIds(1492000)[0]);
        assertEquals(0, BotFight.masterySkillIds(1372000).length, "mage spell mastery lives on the Skill.wz attack skills");
        assertFalse(BotFight.melee(1100002), "Final Attack: Sword");
        assertTrue(BotFight.melee(1001004), "Power Strike");
        assertTrue(BotFight.NOT_AUTO_BUFF.contains(4001003));
    }

    @Test
    void minDamageAndReachBox() {
        assertTrue(BotFight.minDamage(1000, 4.0, 50, 10, 0.09) < 1000);
        assertTrue(BotFight.minDamage(1000, 4.0, 50, 10, 0.09) > 0);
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
