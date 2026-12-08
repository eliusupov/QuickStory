package server.bot;

import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real Map.wz / Mob.wz: a resident on the lowest map that still fits his level, at the first level where it is worth under STAY_SHARE of the best fitting one. */
class BotSoloProgressTest {
    private static final int HOME = 100000000;
    private static int LEVEL = 14;
    private static BotTravel.Fighter F;

    private static double worth(int map) {
        return BotTravel.score(BotTravel.node(map), F, BotTravel::mob) / BotTravel.node(map).mobs().size();
    }

    private static double best() {
        return BotTravel.reach(HOME, true, true).keySet().stream().filter(m -> !BotTravel.node(m).mobs().isEmpty()
                && BotZones.trainable(m, BotTravel.node(m).mobs()) && BotZones.fits(LEVEL, m)).mapToDouble(BotSoloProgressTest::worth).max().orElse(0);
    }

    @org.junit.jupiter.api.BeforeAll
    static void outleveledLevel() {
        for (LEVEL = 14; LEVEL < 60; LEVEL++) {
            F = BotTrainingSpreadTest.fighter(LEVEL);
            if (worth(lowest()) < BotSolo.STAY_SHARE * best()) {
                return;
            }
        }
        throw new AssertionError("no level where the lowest fitting map is outleveled");
    }

    private static double mean(int map) {
        return BotTravel.node(map).mobs().stream().mapToInt(id -> BotTravel.mob(id).level()).average().orElse(1000);
    }

    private static int lowest() {
        return BotTravel.reach(HOME, true, true).keySet().stream()
                .filter(m -> !BotTravel.node(m).mobs().isEmpty() && BotZones.trainable(m, BotTravel.node(m).mobs()) && BotZones.fits(LEVEL, m) && worth(m) > 0)
                .min(Comparator.comparingDouble(BotSoloProgressTest::mean)).orElseThrow();
    }

    @Test
    void aResidentWhoOutlevelsHisMapMovesOnToAFittingOne() {
        int low = lowest();
        double best = best();
        for (int i = 0; i < 40; i++) {
            int stay = BotSolo.choose(HOME, LEVEL, F, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, low);
            int fresh = BotSolo.choose(HOME, LEVEL, F, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, -1);
            for (int m : new int[]{stay, fresh}) {
                assertNotEquals(low, m);
                assertTrue(BotZones.fits(LEVEL, m) && worth(m) >= BotSolo.STAY_SHARE * best, "map " + m + " does not fit his level");
            }
        }
    }

    @Test
    void theMonsterBookKeepsHimOnAnOutleveledMapUntilItsCardsAreFullThenMovesOn() {
        int low = lowest(), other = BotTravel.reach(HOME, true, true).keySet().stream().filter(m -> m != low && !BotTravel.node(m).mobs().isEmpty()
                && BotZones.trainable(m, BotTravel.node(m).mobs()) && BotZones.fits(LEVEL, m) && worth(m) >= BotSolo.STAY_SHARE * best()).findFirst().orElseThrow();
        int[] card = {2380000};
        java.util.function.IntFunction<int[]> cardsOf = m -> m == low || m == other ? card : new int[0];
        boolean[] out = new boolean[1];
        BotBook.Goal missing = new BotBook.Goal(Map.of(2380000, BotBook.FULL - 1), cardsOf, out);
        assertEquals(low, BotSolo.choose(HOME, LEVEL, F, true, Set.of(), Set.of(), Set.of(), Map.of(), 1, low, missing));
        assertTrue(out[0], "outleveled, but kept for its cards");
        BotBook.Goal full = new BotBook.Goal(Map.of(2380000, BotBook.FULL), cardsOf, out);
        assertNotEquals(low, BotSolo.choose(HOME, LEVEL, F, true, Set.of(), Set.of(), Set.of(), Map.of(), 1, low, full));
        for (int i = 0; i < 20; i++) { // a fresh pick goes to a fitting map that still misses cards
            List<Integer> picks = List.of(BotSolo.choose(HOME, LEVEL, F, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, -1, missing));
            assertEquals(other, picks.get(0));
        }
    }
}
