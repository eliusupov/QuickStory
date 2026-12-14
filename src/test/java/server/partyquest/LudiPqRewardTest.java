package server.partyquest;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LudiPqRewardTest {
    private static final int[] SCROLLS_60 = {2043001, 2043101, 2043201, 2043301, 2043701, 2043801, 2044001, 2044101, 2044201, 2044301, 2044401, 2044501, 2044601, 2044701, 2044801, 2044901};

    @Test
    void aRollIsFourPartsThatSumToOneHundredPercent() {
        assertEquals(10000, LudiPqReward.WEAPON_60 + LudiPqReward.WEAPON_10 + LudiPqReward.ARMOR_60 + LudiPqReward.JACKPOT);
        assertEquals(4500, LudiPqReward.WEAPON_60);
        assertEquals(900, LudiPqReward.WEAPON_10);
        assertEquals(100, LudiPqReward.JACKPOT);
    }

    @Test
    void theWeaponScrollIdsAreTheShopsAndTheTenPercentOneFollows() {
        int[] cats = {30, 31, 32, 33, 37, 38, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49};
        for (int i = 0; i < cats.length; i++) {
            assertEquals(SCROLLS_60[i], LudiPqReward.scroll(cats[i]), "category " + cats[i]);
        }
    }

    @Test
    void rollsByThePoolTheAltairOnceAndTwoRollsThirtyPercent() {
        Random rnd = new Random(1);
        int n = 400_000, two = 0, weapon60 = 0, weapon10 = 0, armor = 0, altair = 0;
        Set<Integer> armors = new HashSet<>();
        for (int[] a : LudiPqReward.ARMOR) {
            for (int id : a) {
                armors.add(id);
            }
        }
        for (int i = 0; i < n; i++) {
            List<Integer> got = LudiPqReward.roll(rnd, 411, 1472000); // a Hermit with a claw
            assertTrue(got.size() == 1 || got.size() == 2);
            assertTrue(got.stream().filter(id -> id == LudiPqReward.ALTAIR).count() <= 1, "altair twice");
            two += got.size() == 2 ? 1 : 0;
            int first = got.get(0);
            weapon60 += first == 2044701 ? 1 : 0;
            weapon10 += first == 2044702 ? 1 : 0;
            armor += armors.contains(first) ? 1 : 0;
            altair += first == LudiPqReward.ALTAIR ? 1 : 0;
            assertTrue(first == 2044701 || first == 2044702 || first == LudiPqReward.ALTAIR || LudiPqReward.ARMOR[LudiPqReward.LUK].length > 0 && contains(LudiPqReward.ARMOR[LudiPqReward.LUK], first), "item " + first);
        }
        assertEquals(0.30, two / (double) n, 0.005);
        assertEquals(0.45, weapon60 / (double) n, 0.005);
        assertEquals(0.09, weapon10 / (double) n, 0.003);
        assertEquals(0.45, armor / (double) n, 0.005);
        assertEquals(0.01, altair / (double) n, 0.001);
    }

    private static boolean contains(int[] a, int v) {
        for (int x : a) {
            if (x == v) {
                return true;
            }
        }
        return false;
    }

    @Test
    void theScrollFollowsTheWeaponHeWieldsElseOneOfHisJobsTypes() {
        Random rnd = new Random(2);
        assertEquals(2044501, firstWeapon(rnd, 311, 1452000)); // a Ranger with a bow
        assertEquals(2044601, firstWeapon(rnd, 321, 1462000)); // a Sniper with a crossbow
        assertEquals(2043301, firstWeapon(rnd, 421, 1332000)); // a Bandit with a dagger
        assertEquals(2043801, firstWeapon(rnd, 212, 1382000)); // a Mage with a staff
        for (int i = 0; i < 2000; i++) { // a Hunter with a mace in hand (not his): a bow scroll
            assertEquals(2044501, firstWeapon(rnd, 310, 1322000));
            assertTrue(Set.of(2044501, 2044601).contains(firstWeapon(rnd, 300, 0)));
            assertTrue(Set.of(2044701, 2043301).contains(firstWeapon(rnd, 400, 0)));
            assertTrue(Set.of(2044801).contains(firstWeapon(rnd, 1510, 0)));
            assertTrue(Set.of(2043701, 2043801).contains(firstWeapon(rnd, 1211, 0)));
            assertEquals(2044901, firstWeapon(rnd, 521, 0));
            assertEquals(2044401, firstWeapon(rnd, 2112, 1442000)); // an Aran with a polearm
            assertEquals(2044401, firstWeapon(rnd, 2100, 1302000)); // an Aran holding a sword: still polearm
            assertTrue(Set.of(2043001, 2044001).contains(firstWeapon(rnd, 1111, 1312000))); // a Dawn Warrior with an axe: swords
            assertEquals(2044501, firstWeapon(rnd, 1311, 0));
            assertEquals(2044701, firstWeapon(rnd, 1411, 0));
        }
    }

    private static int firstWeapon(Random rnd, int job, int weapon) {
        for (int i = 0; i < 10_000; i++) {
            for (int id : LudiPqReward.roll(rnd, job, weapon)) {
                if (id / 100 >= 20430 && id / 100 <= 20449 && id % 100 == 1) {
                    return id;
                }
            }
        }
        throw new AssertionError("no weapon scroll rolled");
    }

    @Test
    void theMainStatOfEveryBranch() {
        int[][] expect = {{100, 0}, {112, 0}, {1111, 0}, {2112, 0}, {200, 2}, {212, 2}, {1211, 2}, {2218, 2}, {300, 1}, {322, 1}, {1311, 1}, {400, 3}, {412, 3}, {1411, 3},
                {510, 0}, {512, 0}, {1511, 0}, {520, 1}, {522, 1}, {0, 0}, {1000, 0}};
        for (int[] e : expect) {
            assertEquals(e[1], LudiPqReward.mainStat(e[0], 0), "job " + e[0]);
        }
        assertEquals(LudiPqReward.STR, LudiPqReward.mainStat(500, 1482000));  // knuckle
        assertEquals(LudiPqReward.DEX, LudiPqReward.mainStat(500, 1492000));  // gun
        assertEquals(LudiPqReward.STR, LudiPqReward.mainStat(500, 0));
    }

    @Test
    void theArmorScrollIsHisMainStatsOnly() {
        Random rnd = new Random(3);
        for (int i = 0; i < 20_000; i++) {
            for (int id : LudiPqReward.roll(rnd, 232, 1372000)) { // an Arch Mage with a wand
                assertTrue(id == 2043701 || id == 2043702 || id == LudiPqReward.ALTAIR || contains(LudiPqReward.ARMOR[LudiPqReward.INT], id), "item " + id);
            }
        }
    }

    @Test
    void armorScrollsAreTheOwnersLists() {
        assertEquals(List.of(2040418, 2040532, 2040931), ints(LudiPqReward.ARMOR[LudiPqReward.STR]));
        assertEquals(List.of(2040029, 2040317, 2040501, 2040625, 2040801), ints(LudiPqReward.ARMOR[LudiPqReward.DEX]));
        assertEquals(List.of(2040025, 2040206, 2040301, 2040513, 2040817, 2040919), ints(LudiPqReward.ARMOR[LudiPqReward.INT]));
        assertEquals(List.of(2040321, 2040425, 2040516, 2040924), ints(LudiPqReward.ARMOR[LudiPqReward.LUK]));
    }

    private static List<Integer> ints(int[] a) {
        List<Integer> l = new ArrayList<>();
        for (int x : a) {
            l.add(x);
        }
        return l;
    }

    @Test
    void arturoGivesThisPrizeShowsTheCountAndLudiHasSixLobbiesFrom35() throws Exception {
        String arturo = Files.readString(Path.of("scripts", "npc", "2040035.js"));
        assertTrue(arturo.contains("Java.type('server.partyquest.LudiPqReward').give(cm.getPlayer())"));
        assertTrue(arturo.contains("LudiPqReward.progress(cm.getPlayer())"));
        assertFalse(arturo.contains("giveEventReward"));
        String pq = Files.readString(Path.of("scripts", "event", "LudiPQ.js"));
        assertTrue(pq.contains("const maxLobbies = 6;"));
        assertTrue(pq.contains("var minLevel = 35, maxLevel = 200;"));
        assertEquals(10, LudiPqReward.GLASSES_EVERY);
    }
}
