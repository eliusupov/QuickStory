package server.partyquest;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KerningPqRewardTest {
    @Test
    void thePoolIsTheOwnersAndSumsToOneHundredPercent() {
        assertEquals(10000, Arrays.stream(KerningPqReward.POOL).mapToInt(e -> e[1]).sum());
        Map<Integer, Integer> pool = new HashMap<>();
        for (int[] e : KerningPqReward.POOL) {
            pool.put(e[0], e[1]);
        }
        assertEquals(Map.ofEntries(Map.entry(1102082, 300), Map.entry(1102053, 2000),
                Map.entry(1102079, 1000), Map.entry(1102080, 1000), Map.entry(1102081, 1000), Map.entry(1102083, 1000),
                Map.entry(2041012, 600), Map.entry(2041015, 600), Map.entry(2041018, 600), Map.entry(2041021, 600),
                Map.entry(2041013, 325), Map.entry(2041016, 325), Map.entry(2041019, 325), Map.entry(2041022, 325)), pool);
    }

    @Test
    void oneOrTwoPrizesAndTheBlackCapeAtMostOnce() {
        Random rnd = new Random(1);
        int n = 400_000, two = 0, firstBlack = 0, firstOld = 0;
        Map<Integer, Integer> first = new HashMap<>();
        for (int i = 0; i < n; i++) {
            List<Integer> got = KerningPqReward.roll(rnd);
            assertTrue(got.size() == 1 || got.size() == 2);
            assertTrue(got.stream().filter(id -> id == KerningPqReward.BLACK_CAPE).count() <= 1, "black cape twice");
            two += got.size() == 2 ? 1 : 0;
            firstBlack += got.get(0) == KerningPqReward.BLACK_CAPE ? 1 : 0;
            first.merge(got.get(0), 1, Integer::sum);
            firstOld += got.get(0) == 1102053 ? 1 : 0;
        }
        assertEquals(0.30, two / (double) n, 0.005);
        assertEquals(0.03, firstBlack / (double) n, 0.002);
        assertEquals(0.20, firstOld / (double) n, 0.004);
        for (int stat = 0; stat < 4; stat++) {
            assertEquals(0.06, first.get(2041012 + 3 * stat) / (double) n, 0.002);
            assertEquals(0.0325, first.get(2041013 + 3 * stat) / (double) n, 0.002);
        }
    }

    @Test
    void clotoGivesThePrizeAndKerningHasSixLobbies() throws Exception {
        assertTrue(Files.readString(Path.of("scripts", "npc", "9020001.js")).contains("Java.type('server.partyquest.KerningPqReward').give(cm.getPlayer())"));
        assertTrue(Files.readString(Path.of("scripts", "event", "KerningPQ.js")).contains("const maxLobbies = 6;"));
    }
}
