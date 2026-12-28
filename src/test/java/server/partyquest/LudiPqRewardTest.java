package server.partyquest;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
        int[] cats = LudiPqReward.WEAPONS;
        assertEquals(SCROLLS_60.length, cats.length);
        for (int i = 0; i < cats.length; i++) {
            assertEquals(SCROLLS_60[i], LudiPqReward.scroll(cats[i]), "category " + cats[i]);
        }
    }

    @Test
    void rollsByThePoolTheAltairOnceAndTwoRollsThirtyPercent() {
        Random rnd = new Random(1);
        int n = 400_000, two = 0;
        Map<Integer, Integer> first = new HashMap<>();
        for (int i = 0; i < n; i++) {
            List<Integer> got = LudiPqReward.roll(rnd);
            assertTrue(got.size() == 1 || got.size() == 2);
            assertTrue(got.stream().filter(id -> id == LudiPqReward.ALTAIR).count() <= 1, "altair twice");
            two += got.size() == 2 ? 1 : 0;
            first.merge(got.get(0), 1, Integer::sum);
        }
        assertEquals(0.30, two / (double) n, 0.005);
        assertEquals(0.01, first.remove(LudiPqReward.ALTAIR) / (double) n, 0.001);
        for (int id : SCROLLS_60) {
            assertEquals(0.45 / 16, first.remove(id) / (double) n, 0.002, "weapon 60% " + id);
            assertEquals(0.09 / 16, first.remove(id + 1) / (double) n, 0.001, "weapon 10% " + id);
        }
        for (int id : LudiPqReward.ARMOR) {
            assertEquals(0.45 / 18, first.remove(id) / (double) n, 0.002, "armor " + id);
        }
        assertTrue(first.isEmpty(), "not in the pool: " + first);
    }

    @Test
    void armorScrollsAreTheOwnersLists() {
        assertArrayEquals(new int[]{2040418, 2040532, 2040931, // STR
                2040029, 2040317, 2040501, 2040625, 2040801, // DEX
                2040025, 2040206, 2040301, 2040513, 2040817, 2040919, // INT
                2040321, 2040425, 2040516, 2040924}, LudiPqReward.ARMOR); // LUK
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
