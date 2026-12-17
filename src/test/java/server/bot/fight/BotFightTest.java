package server.bot.fight;

import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
    void pickTakesDamagePerSecondThenCheapestOnlyOnATie() {
        var fast = new BotFight.Cand(100, 1000, 5, 0.1);
        var slow = new BotFight.Cand(150, 2000, 0, 0.1);
        var close = new BotFight.Cand(98, 1000, 0, 0.1);
        var farBelow = new BotFight.Cand(85, 1000, 0, 0.3);
        var none = new BotFight.Cand(0, 1000, 0, 0.1);
        assertEquals(1, BotFight.pick(java.util.List.of(none, fast, slow), 0, new java.util.Random(1)));
        assertEquals(2, BotFight.pick(java.util.List.of(none, fast, close), 0, new java.util.Random(1)), "2% apart is a tie: the free one wins");
        assertEquals(1, BotFight.pick(java.util.List.of(none, fast, farBelow), 0, new java.util.Random(1)), "15% apart is no tie, however wide the roll noise");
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
    void cygnusAndAranMasteriesAndNoAutoBuffs() {
        assertTrue(java.util.stream.IntStream.of(BotFight.masterySkillIds(1302000)).anyMatch(i -> i == 11100000), "Dawn Warrior Sword Mastery, 1h sword");
        assertTrue(java.util.stream.IntStream.of(BotFight.masterySkillIds(1402000)).anyMatch(i -> i == 11100000), "2h sword");
        assertEquals(13110003, BotFight.masterySkillIds(1452000)[2], "Bow Expert before Bow Mastery");
        assertEquals(13100000, BotFight.masterySkillIds(1452000)[3]);
        assertEquals(14100000, BotFight.masterySkillIds(1472000)[1]);
        assertEquals(15100001, BotFight.masterySkillIds(1482000)[1]);
        assertEquals(21120001, BotFight.masterySkillIds(1442000)[1], "High Mastery before Polearm Mastery");
        assertEquals(21100000, BotFight.masterySkillIds(1442000)[2]);
        for (int id : new int[]{14001003, 15001003, 15111002}) {
            assertTrue(BotFight.NOT_AUTO_BUFF.contains(id), "" + id);
        }
    }

    @Test
    void explorersAndCygnusLogInUntilTheOtherFamiliesAreDone() {
        for (int job : new int[]{0, 100, 112, 232, 322, 412, 522, 1000, 1100, 1512}) {
            assertTrue(BotAttack.playable(job), "" + job);
        }
        for (int job : new int[]{-1, 600, 800, 900, 2000, 2001, 2112, 2200, 2218}) {
            assertFalse(BotAttack.playable(job), "" + job);
        }
    }

    @Test
    void beginnerSkillsOfEveryBlockStayOffButNimbleFeetIsEveryones() {
        client.Character noblesse = org.mockito.Mockito.mock(client.Character.class);
        client.Character evan = org.mockito.Mockito.mock(client.Character.class);
        client.Character evan2 = org.mockito.Mockito.mock(client.Character.class);
        client.Character hero = org.mockito.Mockito.mock(client.Character.class);
        org.mockito.Mockito.when(noblesse.getJob()).thenReturn(client.Job.NOBLESSE);
        org.mockito.Mockito.when(evan.getJob()).thenReturn(client.Job.EVAN);
        org.mockito.Mockito.when(evan2.getJob()).thenReturn(client.Job.EVAN2);
        org.mockito.Mockito.when(hero.getJob()).thenReturn(client.Job.HERO);
        BotStyle s = BotStyle.of(hero);
        assertFalse(s.excludes(hero, 1002), "Nimble Feet");
        assertFalse(s.excludes(hero, 10001002));
        assertFalse(s.excludes(hero, 20011002), "Evan's Nimble Feet");
        assertTrue(s.excludes(hero, 1000) && s.excludes(hero, 1001) && s.excludes(hero, 10001000) && s.excludes(hero, 20001001));
        assertTrue(s.excludes(evan2, 20011000) && s.excludes(evan2, 20011001), "Evan's Three Snails and Recovery");
        assertFalse(s.excludes(hero, 1001004), "Power Strike");
        assertFalse(s.excludes(evan2, 22111011), "his own job skills");
        assertFalse(s.excludes(noblesse, 10001000), "a Noblesse casts his own");
        assertFalse(s.excludes(evan, 20011000), "so does Evan's first stage");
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
        assertEquals(-73, BotFight.weapon(1302000)[1]); // the sword reaches -88 in swingO1 but -73 in swingO2: he swings where any stance the client rolls reaches
        assertEquals(0, BotFight.mob(100100)[0]);
    }

    @Test
    void magicLineEqualsTheClientFunction() {
        // rows from the emulated client MDamage 0x7b5da8 with the same rolls
        assertEquals(361, BotFightMagic.magicLine(new BotFightMagic.Caster(144, 340, 43, 255, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2001005, 44, 4, 0, 0, 0, 0), new BotFightMagic.MagicMob(85, 209, 8, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 0, new int[]{7589669, 9391422, 7812311, 7580488, 8520162}), "generic");
        assertEquals(76, BotFightMagic.magicLine(new BotFightMagic.Caster(97, 472, 98, 258, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2001005, 14, 4, 0, 0, 0, 0), new BotFightMagic.MagicMob(129, 169, 16, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 0, new int[]{3098086, 8588401, 7981982, 3123476, 1579129}), "level gap");
        assertEquals(1, BotFightMagic.magicLine(new BotFightMagic.Caster(50, 50, 20, 30, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2001005, 11, 1, 0, 0, 0, 0), new BotFightMagic.MagicMob(50, 900, 0, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 0, new int[]{2378927, 1521199, 9037777, 702635, 9989766}), "min clamp");
        assertEquals(0, BotFightMagic.magicLine(new BotFightMagic.Caster(70, 200, 60, 220, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2001005, 30, 5, 0, 0, 0, 0), new BotFightMagic.MagicMob(95, 40, 15, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 0, new int[]{2642312, 251670, 8864766, 1059731, 999101}), "miss");
        assertEquals(1, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 320, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2101004, 40, 4, 0, 0, 2, 0), new BotFightMagic.MagicMob(100, 50, 0, new int[]{0, 0, 1, 0, 0, 0, 0, 0}), 1, 0, new int[]{4059130, 504702, 7783528, 5474294, 7390885}), "immune");
        assertEquals(202, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 320, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2101004, 40, 4, 0, 0, 2, 0), new BotFightMagic.MagicMob(100, 50, 0, new int[]{0, 0, 2, 0, 0, 0, 0, 0}), 1, 0, new int[]{8709457, 3919923, 4935044, 8384802, 77070}), "strong");
        assertEquals(869, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 320, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2101004, 40, 4, 0, 0, 2, 0), new BotFightMagic.MagicMob(100, 50, 0, new int[]{0, 0, 3, 0, 0, 0, 0, 0}), 1, 0, new int[]{4666799, 6824614, 9248737, 1395922, 4261324}), "weak");
        assertEquals(432, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 320, 0, 140, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2001005, 40, 4, 0, 0, 0, 0), new BotFightMagic.MagicMob(100, 50, 0, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 0, new int[]{8604776, 4849285, 499154, 1178154, 9447959}), "amplification");
        assertEquals(607, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 320, 0, 100, 0, new int[]{100, 125, 100, 100, 100}), new BotFightMagic.MagicSkill(2201004, 40, 4, 0, 0, 1, 0), new BotFightMagic.MagicMob(100, 50, 0, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 0, new int[]{1808635, 4880540, 6484621, 1121162, 283375}), "wand ice 125");
        assertEquals(593, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 320, 0, 100, 3980, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2001005, 40, 4, 0, 0, 0, 0), new BotFightMagic.MagicMob(100, 50, 0, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 0, new int[]{9499960, 3330111, 4526083, 5652123, 1462037}), "sharp eyes crit");
        assertEquals(150, BotFightMagic.magicLine(new BotFightMagic.Caster(120, 300, 66, 347, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2301002, 0, 0, 100, 0, 0, 0), new BotFightMagic.MagicMob(107, 59, 0, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 5, 0, new int[]{254166, 6879512, 1979571, 2258154, 4133703}), "heal 5 targets");
        assertEquals(777, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 170, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2001005, 0, 0, 0, 777, 0, 0), new BotFightMagic.MagicMob(100, 100, 0, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 0, new int[]{1004844, 7800396, 8167539, 2980944, 9383415}), "fixed damage");
        assertEquals(540, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 320, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2111006, 60, 4, 0, 0, 0, 0), new BotFightMagic.MagicMob(100, 50, 0, new int[]{0, 0, 3, 0, 2, 0, 0, 0}), 1, 0, new int[]{8537345, 3199153, 2197263, 7033520, 6438286}), "composition");
        assertEquals(361, BotFightMagic.magicLine(new BotFightMagic.Caster(100, 300, 80, 320, 0, 100, 0, new int[]{100, 100, 100, 100, 100}), new BotFightMagic.MagicSkill(2121001, 60, 4, 0, 0, 2, 0), new BotFightMagic.MagicMob(100, 50, 0, new int[]{0, 0, 0, 0, 0, 0, 0, 0}), 1, 800, new int[]{7059107, 3571293, 7900, 4526408, 9944537}), "charge");
        assertEquals(0.88187, BotFightMagic.magicHitChance(200, 60, 25, 15), 1e-4);
        assertEquals(1, BotFightMagic.magicHitChance(200, 60, 0, 0));
        assertEquals(0, BotFightMagic.magicHitChance(10, 10, 0, 999));
    }

    private static BotFightPhys.Striker striker(int weaponId, int job, int step, int bullet, int watk) {
        return new BotFightPhys.Striker(job, 100, 300, 200, 100, 150, watk, step, 999, weaponId, bullet);
    }

    private static BotFightPhys.PhysMob mob(int level, int pdd, int... elem) {
        return new BotFightPhys.PhysMob(level, pdd, 0, java.util.Arrays.copyOf(elem, 8));
    }

    private static int[] ring(int rs, int rp, int rc) {
        return new int[]{0, 0, rs, rp, rc, 0, 0};
    }

    /** Lines of one attack with the client's roll ring of 7 values cycling over the draws. */
    private static BotFightPhys.Hit[] hits(BotFightPhys.Striker s, BotFightPhys.Move m, BotFightPhys.PhysMob mob, BotFightPhys.Charge c, BotFightPhys.Crit k, int lines, int[] ring) {
        int[] at = {0};
        BotFightPhys.Hit[] out = new BotFightPhys.Hit[lines];
        for (int l = 0; l < lines; l++) {
            out[l] = BotFightPhys.physLine(s, m, mob, c, k, l, () -> ring[at[0]++ % ring.length]);
        }
        return out;
    }

    private static void checkRows(int[][] rows) {
        for (int[] r : rows) {
            var move = new BotFightPhys.Move(r[8], r[2], r[2] == 0x16, r[9], 100, 0, 0);
            var h = hits(striker(r[0], r[1], r[3], r[10], 100), move, mob(r[7], r[6]), null, null, 1, ring(r[4], r[5], 0));
            assertEquals(r[11], h[0].damage(), java.util.Arrays.toString(r));
        }
    }

    /** Rows {weaponId, job, action, step, rStat, rPdd, pdd, mobLevel, skill, pct, bullet, damage}: STR 300 DEX 200 INT 100 LUK 150, attack 100, level 100, from the real PDamage 0x7b2a06. */
    @Test
    void meleeLineEqualsTheClientFunction() {
        checkRows(new int[][]{
                {1302000, 110, 0, 0, 5000000, 0, 0, 1, 0, 0, 0, 854},
                {1302000, 110, 0, 10, 9999999, 0, 0, 1, 0, 0, 0, 1400},
                {1312000, 110, 5, 3, 5000000, 0, 0, 1, 0, 0, 0, 1008},
                {1312000, 110, 16, 3, 5000000, 0, 0, 1, 0, 0, 0, 788},
                {1402000, 120, 0, 3, 2500000, 0, 0, 1, 0, 0, 0, 777},
                {1412000, 110, 5, 0, 5000000, 0, 0, 1, 0, 0, 0, 984},
                {1412000, 110, 16, 0, 5000000, 0, 0, 1, 0, 0, 0, 755},
                {1432000, 130, 5, 3, 5000000, 0, 0, 1, 0, 0, 0, 751},
                {1432000, 130, 16, 3, 5000000, 0, 0, 1, 0, 0, 0, 1118},
                {1442000, 130, 5, 3, 5000000, 0, 0, 1, 0, 0, 0, 1118},
                {1442000, 130, 16, 3, 5000000, 0, 0, 1, 0, 0, 0, 751},
                {1482000, 512, 5, 3, 5000000, 0, 0, 1, 0, 0, 0, 1082},
                {1332000, 420, 5, 3, 5000000, 0, 0, 1, 0, 0, 0, 830},
                {1332000, 110, 5, 3, 5000000, 0, 0, 1, 0, 0, 0, 935},
                {1302000, 110, 32, 0, 5000000, 0, 0, 1, 0, 0, 0, 181},
                {1302000, 110, 0, 3, 5000000, 5000000, 300, 1, 0, 0, 0, 770},
                {1302000, 110, 0, 3, 5000000, 0, 0, 120, 0, 0, 0, 748},
                {1302000, 110, 0, 3, 5000000, 5000000, 300, 1, 1001004, 260, 0, 2002},
                {1432000, 130, 5, 3, 5000000, 9999999, 300, 1, 1311005, 400, 0, 3005},
                {1432000, 130, 5, 0, 5000000, 0, 0, 1, 1311006, 300, 0, 2562},
        });
    }

    @Test
    void rangedLineEqualsTheClientFunction() {
        checkRows(new int[][]{
                {1452000, 310, 22, 3, 5000000, 0, 0, 1, 0, 0, 0, 716},
                {1462000, 320, 22, 3, 5000000, 0, 0, 1, 0, 0, 0, 741},
                {1472000, 410, 22, 3, 5000000, 0, 0, 1, 0, 0, 0, 830},
                {1492000, 520, 22, 3, 5000000, 0, 0, 1, 0, 0, 0, 741},
                {1452000, 310, 5, 0, 5000000, 0, 0, 1, 0, 0, 0, 447},
                {1472000, 410, 5, 0, 5000000, 0, 0, 1, 0, 0, 0, 387},
                {1492000, 520, 5, 0, 5000000, 0, 0, 1, 0, 0, 0, 204},
                {1492000, 520, 79, 0, 5000000, 0, 0, 1, 0, 0, 0, 496},
                {1472000, 410, 22, 0, 5000000, 0, 0, 1, 4001334, 100, 0, 794},
                {1472000, 410, 22, 0, 0, 0, 0, 1, 4001344, 150, 0, 562},
                {1472000, 410, 22, 0, 5000000, 0, 0, 1, 4001344, 150, 0, 843},
                {1472000, 410, 22, 0, 9999999, 0, 0, 1, 4001344, 150, 0, 1125},
                {1472000, 412, 22, 0, 5000000, 0, 0, 1, 4121007, 260, 0, 1462},
                {1472000, 410, 5, 0, 5000000, 0, 0, 1, 4121008, 200, 0, 1097},
                {1492000, 520, 22, 0, 5000000, 0, 0, 1, 5211004, 200, 2330000, 692},
                {1492000, 520, 22, 0, 5000000, 0, 0, 1, 5211004, 200, 2331000, 1384},
                {1452000, 310, 22, 3, 5000000, 5000000, 300, 1, 3001004, 100, 0, 551},
        });
        var barrage = hits(striker(1482000, 512, 0, 0, 100), new BotFightPhys.Move(5121007, 5, false, 100, 100, 0, 0), mob(1, 0), null, null, 6, ring(5000000, 0, 0));
        assertArrayEquals(new int[]{984, 329, 329, 329, 659, 1318}, java.util.Arrays.stream(barrage).mapToInt(BotFightPhys.Hit::damage).toArray(), "Barrage: lines 5 and 6 doubled and x4");
        var snipe = new BotFightPhys.Move(3221007, 0x16, true, 100, 100, 0, 0);
        for (int[] r : new int[][]{{0, 199999}, {5000000, 194998}, {9999999, 189999}}) {
            assertEquals(r[1], hits(striker(1462000, 322, 0, 0, 100), snipe, mob(1, 0), null, null, 1, new int[]{0, r[0], 0, 0, 0, 0, 0})[0].damage(), "Snipe " + r[0]);
        }
    }

    /** Rows {base attack, bullet attack, watk %, damage}: a bow shot with W = rangedWatk. */
    @Test
    void rangedAttackIsTheClientsWatkGetter() {
        for (int[] r : new int[][]{{100, 0, 0, 670}, {100, 7, 0, 717}, {105, 7, 0, 751}, {100, 24, 0, 831}, {100, 24, 10, 912}, {110, 10, 20, 965}, {1990, 30, 0, 13405}, {0, 5, 0, 33}, {250, 0, 15, 1924}}) {
            int w = BotFightPhys.rangedWatk(r[0], r[1], r[2]);
            assertEquals(r[3], hits(striker(1452000, 310, 0, 0, w), new BotFightPhys.Move(0, 0x16, true, 0, 100, 0, 0), mob(1, 0), null, null, 1, ring(5000000, 0, 0))[0].damage(), java.util.Arrays.toString(r));
        }
        assertEquals(1999, BotFightPhys.rangedWatk(1990, 30, 0));
        assertEquals(0, BotFightPhys.rangedWatk(-5, 0, 10));
    }

    /** Rows {weaponId, job, ranged, weapon crit skill rate, its damage %, Sharp Eyes word, rCrit, damage, crit}: stat roll 5000000, no skill. */
    @Test
    void critLineEqualsTheClientFunction() {
        for (int[] r : new int[][]{
                {1452000, 310, 1, 40, 150, 0, 1000000, 1005, 1},
                {1452000, 310, 1, 40, 150, 0, 5000000, 670, 0},
                {1462000, 320, 1, 50, 130, 7720, 2000000, 1176, 1},
                {1472000, 410, 1, 20, 150, 0, 1500000, 1191, 1},
                {1472000, 410, 1, 20, 150, 7720, 4000000, 1508, 1},
                {1452000, 310, 1, 0, 0, 3900, 1000000, 1072, 1},
                {1482000, 510, 0, 30, 140, 0, 2999999, 1378, 1},
                {1482000, 510, 0, 30, 140, 0, 3000000, 984, 0},
                {1302000, 110, 0, 0, 0, 3880, 1000000, 1195, 1},
        }) {
            var crit = new BotFightPhys.Crit(r[3] > 0 ? 10 : 0, r[3], r[4], r[5], false, 0, 0);
            var h = hits(striker(r[0], r[1], 0, 0, 100), new BotFightPhys.Move(0, r[2] == 1 ? 0x16 : 5, r[2] == 1, 0, 100, 0, 0), mob(1, 0), null, crit, 1, new int[]{0, 0, 5000000, 0, r[6], 0, 0})[0];
            assertEquals(r[7], h.damage(), java.util.Arrays.toString(r));
            assertEquals(r[8] == 1, h.crit(), java.util.Arrays.toString(r));
        }
        assertEquals(3000001, BotFightPhys.weaponCritSkill(45, true));
        assertEquals(0, BotFightPhys.weaponCritSkill(30, false));
    }

    /** Skill rows {client element index, mob state, skill %, damage}: bow skill 3001004; charge rows {charge skill, mob state, charge damage %, z, damage}: sword. */
    @Test
    void elementLineEqualsTheClientFunction() {
        for (int[] r : new int[][]{
                {1, 0, 100, 670},
                {1, 1, 100, 1},
                {1, 2, 100, 335},
                {1, 3, 100, 1005},
                {2, 3, 150, 1508},
                {3, 1, 100, 1},
                {0, 3, 100, 1005},
        }) {
            int[] elem = new int[8];
            elem[r[0]] = r[1];
            var h = hits(striker(1452000, 310, 0, 0, 100), new BotFightPhys.Move(3001004, 0x16, true, r[2], 100, r[0], 0), mob(1, 0, elem), null, null, 1, ring(5000000, 0, 0));
            assertEquals(r[3], h[0].damage(), java.util.Arrays.toString(r));
        }
        for (int[] r : new int[][]{
                {1211003, 0, 150, 0, 1281},
                {1211003, 1, 150, 50, 640},
                {1211003, 2, 150, 50, 960},
                {1211003, 3, 150, 50, 1601},
                {1211005, 3, 120, 25, 1152},
                {1221003, 3, 140, 100, 1793},
                {1211007, 2, 190, 75, 1014},
        }) {
            int[] elem = new int[8];
            elem[BotFightPhys.chargeElement(r[0])] = r[1];
            var h = hits(striker(1302000, 110, 0, 0, 100), new BotFightPhys.Move(0, 0, false, 0, 100, 0, 0), mob(1, 0, elem), new BotFightPhys.Charge(r[0], r[2], r[3]), null, 1, ring(5000000, 0, 0));
            assertEquals(r[4], h[0].damage(), java.util.Arrays.toString(r));
        }
        int[] elem = new int[8];
        elem[2] = 2;
        assertEquals(469, hits(striker(1452000, 310, 0, 0, 100), new BotFightPhys.Move(3111003, 0x16, true, 100, 100, 2, 60), mob(1, 0, elem), null, null, 1, ring(5000000, 0, 0))[0].damage(), "Inferno x");
    }

    @Test
    void explicitAttackerEqualsTheCharacterPath() {
        client.Character c = org.mockito.Mockito.mock(client.Character.class);
        org.mockito.Mockito.when(c.getJob()).thenReturn(client.Job.ASSASSIN);
        org.mockito.Mockito.when(c.getTotalStr()).thenReturn(30);
        org.mockito.Mockito.when(c.getTotalDex()).thenReturn(80);
        org.mockito.Mockito.when(c.getTotalInt()).thenReturn(4);
        org.mockito.Mockito.when(c.getTotalLuk()).thenReturn(120);
        org.mockito.Mockito.when(c.getTotalWatk()).thenReturn(60);
        org.mockito.Mockito.when(c.getLevel()).thenReturn(70);
        var inv = org.mockito.Mockito.mock(client.inventory.Inventory.class);
        org.mockito.Mockito.when(inv.iterator()).thenReturn(java.util.Collections.emptyIterator());
        org.mockito.Mockito.when(c.getInventory(client.inventory.InventoryType.EQUIPPED)).thenReturn(inv);
        int acc = BotFight.baseAccuracy(410, 80, 120);
        assertEquals(BotFight.attacker(410, 1472000, 30, 80, 4, 120, 60, 0, acc, 70, 3, 1.5, 2.5), BotFight.attacker(c, 1472000, 3, 1.5, 2.5));
    }

    @Test
    void aMobOnTopOfHimIsInTheBoxEitherWayAndHitWhileLeaving() {
        Point lt = new Point(-60, -40), rb = new Point(-10, 0);
        for (int dx = -5; dx <= 5; dx++) {
            Point mob = new Point(500 + dx, 98);
            assertTrue(BotFight.box(new Point(500, 100), true, lt, rb).contains(mob) && BotFight.box(new Point(500, 100), false, lt, rb).contains(mob), "dx " + dx);
            assertTrue(BotEngage.onTop(new Point(500, 100), mob), "dx " + dx);
        }
        assertFalse(BotEngage.onTop(new Point(500, 100), new Point(520, 100)));
    }
}
