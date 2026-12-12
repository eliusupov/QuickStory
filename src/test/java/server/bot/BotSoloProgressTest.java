package server.bot;

import server.bot.life.BotBook;
import server.bot.life.BotSolo;
import server.bot.life.BotTravel;
import server.bot.life.BotTravelMap;
import server.bot.life.BotZones;

import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real Map.wz / Mob.wz: a resident on the lowest map that still fits his level, at the first level where it is worth under STAY_SHARE of the best fitting one. */
@org.junit.jupiter.api.Tag("sim")
class BotSoloProgressTest {
    private static final int HOME = 100000000;
    private static int LEVEL = 14;
    private static BotTravel.Fighter F;

    private static double worth(int map) {
        return BotTravelMap.score(BotTravelMap.node(map), F, BotTravelMap::mob) / BotTravelMap.node(map).mobs().size();
    }

    private static double best() {
        return BotTravelMap.reach(HOME, true, true).keySet().stream().filter(m -> !BotTravelMap.node(m).mobs().isEmpty()
                && BotZones.trainable(m, BotTravelMap.node(m).mobs()) && BotZones.fits(LEVEL, m)).mapToDouble(BotSoloProgressTest::worth).max().orElse(0);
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
        return BotTravelMap.node(map).mobs().stream().mapToInt(id -> BotTravelMap.mob(id).level()).average().orElse(1000);
    }

    private static int lowest() {
        return BotTravelMap.reach(HOME, true, true).keySet().stream()
                .filter(m -> !BotTravelMap.node(m).mobs().isEmpty() && BotZones.trainable(m, BotTravelMap.node(m).mobs()) && BotZones.fits(LEVEL, m) && worth(m) > 0)
                .min(Comparator.comparingDouble(BotSoloProgressTest::mean)).orElseThrow();
    }

    @Test
    void aResidentWhoOutlevelsHisMapMovesOnToAFittingOne() {
        int low = lowest();
        double best = best();
        int paying = 0;
        for (int i = 0; i < 200; i++) {
            int stay = BotSolo.choose(HOME, LEVEL, F, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, low);
            int fresh = BotSolo.choose(HOME, LEVEL, F, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, -1);
            assertNotEquals(low, stay);
            for (int m : new int[]{stay, fresh}) {
                assertTrue(BotZones.notTooEasy(LEVEL, m, 0), "map " + m + " is too easy for his level"); // above his band is his too when he kills its mobs (owner)
                paying += worth(m) >= BotSolo.STAY_SHARE * best ? 1 : 0;
            }
        }
        assertTrue(paying >= 0.15 * 400, "only " + paying + " of 400 picks on a map worth the floor");
    }

    @Test
    void theMonsterBookKeepsHimOnAnOutleveledMapUntilItsCardsAreFullThenMovesOn() {
        int low = lowest(), other = BotTravelMap.reach(HOME, true, true).keySet().stream().filter(m -> m != low && !BotTravelMap.node(m).mobs().isEmpty()
                && BotZones.trainable(m, BotTravelMap.node(m).mobs()) && BotZones.fits(LEVEL, m) && worth(m) >= BotSolo.STAY_SHARE * best()).findFirst().orElseThrow();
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
