package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.JobFamily;
import server.bot.JobFamily.Family;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotCygnusTest {
    @Test
    void newCharactersFollowTheOwnersClassMix() {
        Random r = new Random(11);
        Map<Family, Integer> n = new EnumMap<>(Family.class);
        for (int i = 0; i < 200_000; i++) {
            n.merge(BotCreate.family(r, Set.of(Family.EXPLORER, Family.CYGNUS, Family.ARAN, Family.EVAN)), 1, Integer::sum);
        }
        assertEquals(82.0, n.get(Family.EXPLORER) / 2000.0, 0.5);
        assertEquals(9.0, n.get(Family.CYGNUS) / 2000.0, 0.4);
        assertEquals(4.5, n.get(Family.ARAN) / 2000.0, 0.3);
        assertEquals(4.5, n.get(Family.EVAN) / 2000.0, 0.3);
    }

    @Test
    void aFamilyNotLiveFallsBackToExplorer() {
        Random r = new Random(12);
        int cygnus = 0;
        for (int i = 0; i < 20_000; i++) {
            Family f = BotCreate.family(r, Set.of(Family.EXPLORER, Family.CYGNUS));
            assertTrue(f == Family.EXPLORER || f == Family.CYGNUS);
            cygnus += f == Family.CYGNUS ? 1 : 0;
        }
        assertEquals(9.0, cygnus / 200.0, 1.0);
        for (int i = 0; i < 1000; i++) {
            assertEquals(Family.EXPLORER, BotCreate.family(r, Set.of(Family.EXPLORER)));
        }
    }

    @Test
    void everyCygnusLineIsPickedEquallyWithItsFourJobsAndAnAltAvoidsTheMainsLine() {
        Random r = new Random(13);
        Map<Integer, Integer> lines = new java.util.TreeMap<>();
        for (int i = 0; i < 50_000; i++) {
            int[] p = BotCreate.path(r, Family.CYGNUS, 0);
            assertEquals(p[0] + 10, p[1]);
            assertEquals(p[1] + 1, p[2]);
            assertEquals(p[1] + 2, p[3]);
            assertEquals(Family.CYGNUS, JobFamily.of(p[3]));
            lines.merge(p[0], 1, Integer::sum);
            assertTrue(BotCreate.path(r, Family.CYGNUS, 12)[0] != 1200);
            assertTrue(BotCreate.path(r, Family.EXPLORER, 1)[0] != 100);
        }
        assertEquals(5, lines.size());
        lines.values().forEach(v -> assertEquals(10_000, v, 600));
        for (int first : lines.keySet()) {
            assertNotNull(BotBuild.LINES.get(BotBuild.lineKey(first)), "a table for " + first);
        }
    }

    @Test
    void aNoblesseStartIsInTheTutorialMapsAndEreveIsNot() {
        assertTrue(BotCygnus.tutorial(130030000) && BotCygnus.tutorial(130030005));
        assertTrue(!BotCygnus.tutorial(130000000) && !BotCygnus.tutorial(100000000));
        assertEquals(130000000, BotCygnus.EREVE);
    }
}
