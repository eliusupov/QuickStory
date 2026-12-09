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

    @Test
    void apKeepsTheSecondaryAtQuarterOfTheMainUntilItsCap() {
        var fighter = BotBuild.branch(110, 0);
        assertEquals(DEX, BotBuild.nextAp(fighter, 40, 4));
        assertEquals(STR, BotBuild.nextAp(fighter, 40, 10));
        assertEquals(DEX, BotBuild.nextAp(fighter, 400, 80), "the fighter has no cap");
        assertEquals(LUK, BotBuild.nextAp(BotBuild.branch(212, 0), 100, 10));
        assertEquals(INT, BotBuild.nextAp(BotBuild.branch(212, 0), 100, 25));
        assertEquals(STR, BotBuild.nextAp(BotBuild.branch(312, 0), 100, 10));
        assertEquals(DEX, BotBuild.nextAp(BotBuild.branch(422, 0), 300, 40));
        assertEquals(LUK, BotBuild.nextAp(BotBuild.branch(422, 0), 300, 70), "thief DEX stops at 70");
        assertEquals(STR, BotBuild.nextAp(BotBuild.branch(511, 0), 100, 70));
        assertEquals(DEX, BotBuild.nextAp(BotBuild.branch(521, 0), 100, 70));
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
        assertNull(BotBuild.branch(1100, 0));
        assertNotSame(BotBuild.table(BotBuild.branch(110, 0), 130), BotBuild.table(BotBuild.branch(110, 0), 131));
        assertNotSame(BotBuild.table(BotBuild.branch(120, 0), 130), BotBuild.table(BotBuild.branch(120, 0), 132));
        assertNotSame(BotBuild.table(BotBuild.branch(130, 0), 143), BotBuild.table(BotBuild.branch(130, 0), 144));
    }

    @Test
    void fighterSkillOrderRespectsJobAndTargets() {
        Map<Integer, Integer> lv = new HashMap<>();
        var sword = BotBuild.table(BotBuild.branch(110, 0), 130);
        var axe = BotBuild.table(BotBuild.branch(110, 0), 131);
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
        var claw = BotBuild.table(BotBuild.branch(410, 147), 147);
        Map<Integer, Integer> lv = new HashMap<>();
        assertEquals(4001344, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 410, claw, s -> false)); // Lucky Seven
        for (int[] row : claw) {
            if (row[0] / 10000 == 400) {
                lv.put(row[0], row[1]);
            }
        }
        assertEquals(4100000, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 410, claw, s -> false)); // Claw Mastery
        assertEquals(4001334, BotBuild.nextSkill(s -> 0, 420, BotBuild.table(BotBuild.branch(420, 133), 133), s -> false)); // Bandit: Double Stab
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
            for (int[] row : BotBuild.LINES.get(line).sp()) {
                assertFalse(BotBuild.misspent(line, row[0]), "own row " + row[0]);
            }
        }
    }

    @Test
    void spendEndsWhenNothingIsAssignable() {
        var table = BotBuild.table(BotBuild.branch(412, 147), 147);
        assertEquals(0, BotBuild.nextSkill(s -> 99, 412, table, s -> false), "every row at its target");
        assertEquals(0, BotBuild.nextSkill(s -> 0, 412, table, s -> true), "every row skipped (no book, no points): spend adds a failed skill to the skip set and moves on");
        int first = BotBuild.nextSkill(s -> 0, 412, table, s -> false);
        assertTrue(BotBuild.nextSkill(s -> 0, 412, table, s -> s == first) != first);
    }

    @Test
    void everyTableRowIsAV84SkillOfItsLineWithinItsMaxLevel() {
        var skills = DataProviderFactory.getDataProvider(WZFiles.SKILL);
        BotBuild.LINES.forEach((line, b) -> {
            for (int[][] table : b.spAlt() == null ? new int[][][]{b.sp()} : new int[][][]{b.sp(), b.spAlt()}) {
                for (int[] row : table) {
                    Data job = skills.getData(String.format("%03d.img", row[0] / 10000));
                    Data level = job == null ? null : job.getChildByPath("skill/" + row[0] + "/level");
                    assertNotNull(level, "line " + line + " skill " + row[0] + " is not in Skill.wz");
                    assertTrue(row[1] > 0 && row[1] <= level.getChildren().size(), "line " + line + " skill " + row[0] + " target " + row[1]);
                    assertTrue(GameConstants.isInJobTree(row[0], line * 10 + 2), "line " + line + " skill " + row[0] + " is outside the job tree");
                }
            }
        });
    }

    @Test
    void everyBranchHasGearWhoseStandardWeaponPicksThatBranchAtFirstJob() {
        BotBuild.LINES.forEach((line, b) -> {
            BotBuild.Gear g = BotBuild.GEAR.get(line);
            assertNotNull(g, "gear for line " + line);
            if (line / 10 != 2) { // a 1st-job Magician has one table; the branch comes with the 2nd job
                assertSame(b, BotBuild.branch(line / 10 * 100, g.weapons()[0]), "line " + line);
            }
        });
        assertTrue(BotBuild.shield(133) && !BotBuild.shield(147));
    }
}
