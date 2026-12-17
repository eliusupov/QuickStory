package server.bot.life;

import constants.game.GameConstants;
import org.junit.jupiter.api.Test;
import provider.Data;
import provider.DataProviderFactory;
import provider.wz.WZFiles;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotBuildTest {
    private static final int STR = 64;
    private static final int DEX = 128;
    private static final int INT = 256;
    private static final int LUK = 512;

    private static void rows(BotBuild.Branch b, java.util.function.Consumer<int[]> each) {
        for (var stages : new int[][][][][]{b.sp(), b.spAlt() == null ? new int[0][][][] : b.spAlt()}) {
            for (var variants : stages) {
                for (var rows : variants) {
                    for (int[] row : rows) {
                        each.accept(row);
                    }
                }
            }
        }
    }

    @Test
    void newFamiliesKeyTheirOwnLines() {
        assertEquals(111, BotBuild.lineKey(1100));
        assertEquals(111, BotBuild.lineKey(1112));
        assertEquals(121, BotBuild.lineKey(1210));
        assertEquals(131, BotBuild.lineKey(1300));
        assertEquals(141, BotBuild.lineKey(1411));
        assertEquals(151, BotBuild.lineKey(1512));
        assertEquals(211, BotBuild.lineKey(2100));
        assertEquals(211, BotBuild.lineKey(2112));
        assertEquals(221, BotBuild.lineKey(2200));
        assertEquals(221, BotBuild.lineKey(2218));
        assertEquals(11, BotBuild.key(110));
        assertEquals(111, BotBuild.key(1100));
        assertEquals(151, BotBuild.key(1511));
        for (client.Job j : client.Job.values()) {
            int id = j.getId();
            if (id >= 2200) {
                for (int weapon : new int[]{0, 130, 142, 144, 145, 147, 148, 149}) {
                    assertSame(BotBuild.LINES.get(221), BotBuild.branch(id, weapon), j.name() + " builds the Evan table");
                }
            }
        }
        for (int line : new int[]{111, 121, 131, 141, 151}) {
            int first = line / 10 * 100;
            for (int job : new int[]{first, first + 10, first + 11, first + 12}) {
                assertSame(BotBuild.LINES.get(line), BotBuild.branch(job, 0), "job " + job);
            }
        }
        assertNull(BotBuild.branch(1000, 0));
        assertNull(BotBuild.branch(2001, 0));
        assertSame(BotBuild.LINES.get(11), BotBuild.branch(110, 0), "Explorers are as before");
        assertSame(BotBuild.LINES.get(52), BotBuild.branch(500, 149));
        assertSame(BotBuild.LINES.get(12), BotBuild.branch(100, 142));
    }

    /** Cygnus SP: the points a Noblesse has at each advance level (resetStats at the 1st job; each level 3 SP from 11; 1 SP at each advance) never block the advance. */
    @Test
    void cygnusStageTablesSpendAtLeastTheSpTheJobAdvanceNeeds() {
        int[] need = {61, 121, 151}; // a Blaze Wizard has 6 more at 1st job: resetStats counts from level 8
        for (int line : new int[]{111, 121, 131, 141, 151}) {
            var b = BotBuild.LINES.get(line);
            for (int st = 0; st < 3; st++) {
                for (int[][] rows : b.sp()[st]) {
                    int[] best = new int[1];
                    java.util.Map<Integer, Integer> level = new java.util.HashMap<>();
                    for (int[] r : rows) {
                        level.put(r[0], r[1]);
                    }
                    int sum = level.values().stream().mapToInt(Integer::intValue).sum();
                    assertTrue(sum >= need[st] + (st == 0 && line == 121 ? 6 : 0), "line " + line + " stage " + st + " spends " + sum + " < " + need[st]);
                }
            }
        }
    }

    @Test
    void cygnusRowsThatTheGuidesSaveForWaitForTheirLevel() {
        int brandish = 11111004, adv = 11110005;
        var rows = BotBuild.LINES.get(111).sp()[2][0];
        java.util.Map<Integer, Integer> lv = new java.util.HashMap<>();
        for (int[] r : rows) {
            if (r[0] == brandish || r[0] == adv) {
                continue;
            }
            lv.put(r[0], r[1]);
        }
        lv.put(11111003, 20);
        lv.put(11111002, 11);
        assertEquals(0, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 1111, rows, s -> false, 99), "saves for Brandish");
        assertEquals(brandish, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 1111, rows, s -> false, 100));
        lv.put(brandish, 30);
        assertEquals(0, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 1111, rows, s -> false, 109), "saves for Advanced Combo");
        assertEquals(adv, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 1111, rows, s -> false, 110));
        assertEquals(brandish, BotBuild.nextSkill(s -> 0, 1111, new int[][]{{brandish, 30}}, s -> false), "rows without a level never wait");
    }

    @Test
    void apFollowsAyumiLovesRuleOfEachClass() {
        var fighter = BotBuild.branch(110, 0);
        assertEquals(STR, BotBuild.nextAp(fighter, 35, 4, 30, 100));
        assertEquals(DEX, BotBuild.nextAp(fighter, 38, 4, 30, 100));
        assertEquals(STR, BotBuild.nextAp(fighter, 400, 100, 100, 100), "normal build stops DEX at 100");
        assertEquals(STR, BotBuild.nextAp(fighter, 400, 50, 100, 50), "low-DEX build stops at 50");
        assertEquals(DEX, BotBuild.nextAp(fighter, 400, 60, 100, 100));
        var mage = BotBuild.branch(212, 0);
        assertEquals(LUK, BotBuild.nextAp(mage, 100, 32, 30, 0), "LUK = level + 3");
        assertEquals(INT, BotBuild.nextAp(mage, 100, 33, 30, 0));
        assertEquals(STR, BotBuild.nextAp(BotBuild.branch(312, 0), 100, 34, 30, 0), "Hunter STR = level + 5");
        assertEquals(DEX, BotBuild.nextAp(BotBuild.branch(312, 0), 100, 35, 30, 0));
        assertEquals(STR, BotBuild.nextAp(BotBuild.branch(322, 0), 100, 29, 30, 0), "Crossbowman STR = level");
        assertEquals(DEX, BotBuild.nextAp(BotBuild.branch(322, 0), 100, 30, 30, 0));
        assertEquals(DEX, BotBuild.nextAp(BotBuild.branch(511, 0), 100, 34, 30, 0), "Infighter DEX = level + 5");
        assertEquals(STR, BotBuild.nextAp(BotBuild.branch(511, 0), 100, 35, 30, 0));
        assertEquals(STR, BotBuild.nextAp(BotBuild.branch(521, 0), 100, 29, 30, 0), "Gunslinger STR = level");
        assertEquals(DEX, BotBuild.nextAp(BotBuild.branch(521, 0), 100, 30, 30, 0));
        assertEquals(DEX, BotBuild.nextAp(BotBuild.branch(422, 0), 300, 40, 70, 70));
        assertEquals(LUK, BotBuild.nextAp(BotBuild.branch(422, 0), 300, 70, 70, 70), "thief DEX stops at 70");
    }

    @Test
    void everyBuildVariationIsFollowedAndValidAndTheRecommendedOneIsTheMostCommon() {
        BotBuild.LINES.forEach((line, b) -> {
            for (var stages : new int[][][][][]{b.sp(), b.spAlt() == null ? new int[0][][][] : b.spAlt()}) {
                for (int st = 0; st < stages.length; st++) {
                    int n = stages[st].length;
                    int[] seen = new int[n];
                    for (int id = 1; id <= 1000; id++) {
                        seen[BotBuild.variant(id, st, n)]++;
                    }
                    for (int v = 1; v < n; v++) {
                        assertTrue(seen[v] > 0 && seen[0] > seen[v], "line " + line + " stage " + st + " variant " + v + " " + java.util.Arrays.toString(seen));
                    }
                }
            }
            for (int id = 1; id <= 50; id++) {
                assertTrue(BotBuild.table(b, 0, id).length > 15, "line " + line + " id " + id);
            }
        });
        int str = 35;
        int dex = 4;
        var fighter = BotBuild.branch(110, 0);
        for (int ap = 0; ap < 100; ap++) {
            if (BotBuild.nextAp(fighter, str, dex, 40, 100) == DEX) {
                dex++;
            } else {
                str++;
            }
        }
        assertTrue(Math.abs((dex - 4) - 40) <= 1 && Math.abs((str - 35) - 60) <= 1, "3 STR : 2 DEX, got " + (str - 35) + " : " + (dex - 4));
    }

    @Test
    void sixtyPercentOfFightersAndPagesTakeATwoHandedWeapon() {
        int two = 0;
        for (int id = 1; id <= 1000; id++) {
            boolean t = BotBuild.handFits(id, 110, 140);
            assertEquals(t, BotBuild.handFits(id, 120, 142));
            assertEquals(!t, BotBuild.handFits(id, 110, 130));
            two += t ? 1 : 0;
            assertTrue(BotBuild.handFits(id, 130, 143) && BotBuild.handFits(id, 410, 133));
        }
        assertTrue(two > 560 && two < 640, "two-handed " + two);
    }

    @Test
    void branchByJobAndFirstJobByWeapon() {
        assertSame(BotBuild.LINES.get(11), BotBuild.branch(112, 0));
        assertSame(BotBuild.LINES.get(12), BotBuild.branch(100, 142));
        assertSame(BotBuild.LINES.get(13), BotBuild.branch(100, 144));
        assertSame(BotBuild.LINES.get(42), BotBuild.branch(400, 133));
        assertSame(BotBuild.LINES.get(41), BotBuild.branch(400, 147));
        assertSame(BotBuild.LINES.get(52), BotBuild.branch(500, 149));
        assertSame(BotBuild.LINES.get(32), BotBuild.branch(300, 146));
        assertNull(BotBuild.branch(0, 0));
        assertSame(BotBuild.LINES.get(211), BotBuild.branch(2100, 0));
        assertNotSame(BotBuild.table(BotBuild.branch(110, 0), 130, 1), BotBuild.table(BotBuild.branch(110, 0), 131, 1));
        assertNotSame(BotBuild.table(BotBuild.branch(120, 0), 130, 1), BotBuild.table(BotBuild.branch(120, 0), 132, 1));
        assertNotSame(BotBuild.table(BotBuild.branch(130, 0), 143, 1), BotBuild.table(BotBuild.branch(130, 0), 144, 1));
    }

    @Test
    void fighterSkillOrderRespectsJobAndTargets() {
        Map<Integer, Integer> lv = new HashMap<>();
        var sword = BotBuild.table(BotBuild.branch(110, 0), 130, 1);
        var axe = BotBuild.table(BotBuild.branch(110, 0), 131, 1);
        assertEquals(1000000, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 100, sword, s -> false));
        lv.put(1000000, 5);
        assertEquals(1000001, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 100, sword, s -> false));
        lv.put(1000001, 10);
        assertEquals(1001004, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 100, sword, s -> false));
        lv.put(1001004, 13);
        assertEquals(1001005, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 100, sword, s -> false));
        lv.put(1000000, 11);
        lv.put(1001004, 20);
        lv.put(1001005, 20);
        assertEquals(0, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 100, sword, s -> false));
        assertEquals(1100000, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 110, sword, s -> false));
        assertEquals(1100001, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 110, axe, s -> false));
    }

    @Test
    void secondJobThiefStartsAtTheFirstRowThenTheJobsOwnSkills() {
        var claw = BotBuild.table(BotBuild.branch(410, 147), 147, 1);
        Map<Integer, Integer> lv = new HashMap<>();
        assertEquals(4001344, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 410, claw, s -> false)); // Lucky Seven
        for (int[] row : claw) {
            if (row[0] / 10000 == 400) {
                lv.put(row[0], row[1]);
            }
        }
        assertEquals(4100000, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 410, claw, s -> false)); // Claw Mastery
        assertEquals(4001334, BotBuild.nextSkill(s -> 0, 420, BotBuild.table(BotBuild.branch(420, 133), 133, 1), s -> false)); // Bandit: Double Stab
    }

    @Test
    void spInASiblingBranchsSkillIsMisspentOthersAreNot() {
        assertTrue(BotBuild.misspent(41, 4001334), "Double Stab on the Assassin plan");
        assertTrue(BotBuild.misspent(42, 4001344), "Lucky Seven on the Bandit plan");
        assertTrue(BotBuild.misspent(52, 5001001), "Flash Fist for a Gunslinger");
        assertFalse(BotBuild.misspent(41, 4001344));
        assertFalse(BotBuild.misspent(42, 4001334));
        assertFalse(BotBuild.misspent(51, 5001001));
        assertFalse(BotBuild.misspent(12, 1001003), "warriors keep shared 1st-job picks");
        assertFalse(BotBuild.misspent(11, 1000000));
        assertFalse(BotBuild.misspent(41, 1002), "beginner skills are never refunded");
        assertFalse(BotBuild.misspent(31, 4001334), "another class's skill is not a sibling's");
        for (int line : BotBuild.LINES.keySet()) {
            rows(BotBuild.LINES.get(line), row -> assertFalse(BotBuild.misspent(line, row[0]), "own row " + row[0]));
        }
    }

    @Test
    void spendEndsWhenNothingIsAssignable() {
        var table = BotBuild.table(BotBuild.branch(412, 147), 147, 1);
        assertEquals(0, BotBuild.nextSkill(s -> 99, 412, table, s -> false), "every row at its target");
        assertEquals(0, BotBuild.nextSkill(s -> 0, 412, table, s -> true), "every row skipped (no book, no points): spend adds a failed skill to the skip set and moves on");
        int first = BotBuild.nextSkill(s -> 0, 412, table, s -> false);
        assertTrue(BotBuild.nextSkill(s -> 0, 412, table, s -> s == first) != first);
    }

    @Test
    void everyTableRowIsAV84SkillOfItsLineWithinItsMaxLevel() {
        var skills = DataProviderFactory.getDataProvider(WZFiles.SKILL);
        BotBuild.LINES.forEach((line, b) -> {
            rows(b, row -> {
                Data job = skills.getData(String.format("%03d.img", row[0] / 10000));
                Data level = job == null ? null : job.getChildByPath("skill/" + row[0] + "/level");
                assertNotNull(level, "line " + line + " skill " + row[0] + " is not in Skill.wz");
                assertTrue(row[1] > 0 && row[1] <= level.getChildren().size(), "line " + line + " skill " + row[0] + " target " + row[1]);
                assertTrue(GameConstants.isInJobTree(row[0], line == 221 ? 2218 : line * 10 + 2), "line " + line + " skill " + row[0] + " is outside the job tree");
            });
        });
    }

    @Test
    void everyBranchHasGearWhoseStandardWeaponPicksThatBranchAtFirstJob() {
        BotBuild.LINES.forEach((line, b) -> {
            BotBuild.Gear g = BotBuild.GEAR.get(line);
            assertNotNull(g, "gear for line " + line);
            if (line >= 100) {
                assertSame(b, BotBuild.branch(line / 10 * 100, g.weapons()[0]), "line " + line);
            } else if (line / 10 != 2) { // a 1st-job Magician has one table; the branch comes with the 2nd job
                assertSame(b, BotBuild.branch(line / 10 * 100, g.weapons()[0]), "line " + line);
            }
        });
        assertTrue(BotBuild.shield(133) && !BotBuild.shield(147));
    }
}
