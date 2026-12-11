package server.bot.life;

import server.bot.BotTrainingSpreadTest;
import server.bot.fight.BotFight;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotBuildVariantTest {
    private static final int STR = 64, DEX = 128, INT = 256, LUK = 512;

    private static BotBuild.Variant named(int line, String name) {
        for (BotBuild.Variant v : BotBuild.VARIANTS.get(line)) {
            if (v.name().equals(name)) {
                return v;
            }
        }
        throw new AssertionError(name);
    }

    /** Spends `ap` points per level from level 11 to `to` the way BotBuild.spend does; returns {STR, DEX, INT, LUK}. */
    private static int[] run(int line, String variant, int[] start, int to) {
        BotBuild.Branch b = BotBuild.LINES.get(line);
        int cap = named(line, variant).cap() >= 0 ? named(line, variant).cap() : b.cap();
        int[] s = start.clone();
        for (int level = 11; level <= to; level++) {
            for (int ap = 0; ap < 5; ap++) {
                int main = b.main(), sec = b.sec();
                int pick = BotBuild.nextAp(b, s[idx(main)], s[idx(sec)], level, cap);
                s[idx(pick)]++;
            }
        }
        return s;
    }

    private static int idx(int code) {
        return code == STR ? 0 : code == DEX ? 1 : code == INT ? 2 : 3;
    }

    @Test
    void apFollowsEachVariantsRule() {
        int[] thief = {4, 25, 4, 4};
        assertEquals(25, run(41, "dexless", thief, 70)[1], "dexless sin keeps the 25 DEX of his advance");
        assertTrue(run(41, "standard", thief, 70)[1] > 60, "normal sin takes DEX 1 in 5 (cap 70)");
        assertEquals(25, run(42, "dexless", thief, 70)[1]);

    }

    @Test
    void otherLinesKeepTheirCaps() {
        int[] mage = run(22, "lukless", new int[]{4, 4, 20, 4}, 70);
        assertEquals(10, mage[3], "lukless mage stops LUK at 10");
        assertEquals(20 + 5 * 60 - 6, mage[2], "the rest is INT");
        assertEquals(73, run(22, "standard", new int[]{4, 4, 20, 4}, 70)[3], "normal mage LUK = level + 3");
        assertEquals(25, run(31, "pure", new int[]{4, 4, 4, 4}, 70)[0], "pure DEX archer keeps 25 STR for his bow");
        assertEquals(75, run(31, "standard", new int[]{4, 4, 4, 4}, 70)[0], "normal Hunter STR = level + 5");
        assertEquals(25, run(11, "dexless", new int[]{35, 4, 4, 4}, 70)[1], "dexless warrior keeps the 25 DEX of his gear and puts the rest in STR");
        assertEquals(50, run(11, "lowdex", new int[]{35, 4, 4, 4}, 90)[1], "low-DEX warrior stops at 50");
        assertEquals(25, run(51, "pure", new int[]{4, 4, 4, 4}, 70)[1], "pure STR brawler keeps 25 DEX");
    }

    @Test
    void dexlessThiefSpendsNimbleBodyFirst() {
        int[][] table = BotBuild.table(BotBuild.LINES.get(41), 0, 1, named(41, "dexless"));
        assertEquals(4000000, table[0][0]);
        assertEquals(20, table[0][1]);
        assertEquals(BotBuild.table(BotBuild.LINES.get(41), 0, 1).length + 1, table.length);
    }

    @Test
    void sharesMatchTheDocAndAreFixedPerBot() {
        int n = 20_000;
        for (var e : BotBuild.VARIANTS.entrySet()) {
            Map<String, Integer> seen = new HashMap<>();
            int sum = 0;
            for (var v : e.getValue()) {
                sum += v.percent();
            }
            assertEquals(100, sum, "line " + e.getKey());
            for (int id = 1; id <= n; id++) {
                BotBuild.Variant v = BotBuild.variantOf(id, e.getKey());
                assertSame(v, BotBuild.variantOf(id, e.getKey()));
                seen.merge(v.name(), 1, Integer::sum);
            }
            for (var v : e.getValue()) {
                double got = 100.0 * seen.getOrDefault(v.name(), 0) / n;
                assertEquals(v.percent(), got, 1.5, "line " + e.getKey() + " " + v.name());
            }
        }
    }

    private static BotTravel.Fighter sin(int level, int dex) {
        int luk = 4 + 5 * (level - 10);
        BotTravel.Fighter base = BotTrainingSpreadTest.fighter(level);
        int acc = BotFight.baseAccuracy(410, dex, luk) + 20; // Nimble Body 20
        BotFight.Attacker a = new BotFight.Attacker(luk, dex + 4, 3.6, base.att().watk(), 3, acc, level, 1472000, 6, 0, 0);
        return new BotTravel.Fighter(a, base.maxHp(), base.wdef(), base.mdef(), base.standardPdd(), base.body());
    }

    private static double pickedScore(BotTravel.Fighter f, int level) {
        int m = BotSolo.choose(100000000, level, f, true, Set.of(), Set.of(), Set.of(), new HashMap<>(), 1L);
        assertTrue(m >= 0, "no map at level " + level);
        return BotTravelMap.score(BotTravelMap.node(m), f, BotTravelMap::mob);
    }

    /** A dexless sin (DEX 25, LUK 5 a level) picks maps whose mobs he hits wherever a normal sin (DEX 70) does, on real Map.wz / Mob.wz. */
    @Test
    void dexlessSinStillPicksMapsHeCanHit() {
        for (int level : new int[]{15, 25, 35, 50, 70}) {
            assertTrue(pickedScore(sin(level, 25), level) > 0, "dexless sin at level " + level + " picked a map he cannot hit");
            assertTrue(pickedScore(sin(level, 70), level) > 0, "normal sin at level " + level);
        }
        for (int level : new int[]{100}) {
            if (pickedScore(sin(level, 70), level) > 0) {
                assertTrue(pickedScore(sin(level, 25), level) > 0, "level " + level);
            }
        }
    }

    @Test
    void residentPlansAndTheirVariantsAreTheSameEveryTime() {
        for (int i = 0; i < BotCreate.RESIDENTS; i++) {
            BotCreate.Plan p = BotCreate.plan(i);
            assertEquals(p.level(), BotCreate.plan(i).level());
            org.junit.jupiter.api.Assertions.assertArrayEquals(p.path(), BotCreate.plan(i).path());
            assertSame(BotBuild.variantOf(i + 1, p.path()[1] / 10), BotBuild.variantOf(i + 1, p.path()[1] / 10));
            assertTrue(BotBuild.VARIANTS.containsKey(p.path()[1] / 10), "line " + p.path()[1]);
        }
    }
}
