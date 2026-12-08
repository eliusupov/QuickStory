package server.bot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotLifeTest {
    @Test
    void typeSplitIsRoughlyThirtyFortyFiveTwentyFive() {
        int[] n = new int[3];
        for (int id = 1; id <= 1000; id++) {
            n[BotLife.type(id).ordinal()]++;
        }
        assertEquals(300, n[0], 60);
        assertEquals(450, n[1], 60);
        assertEquals(250, n[2], 60);
        assertEquals(BotLife.type(77), BotLife.type(77));
    }

    @Test
    void nextFollowsPriorityOrder() {
        Random r = new Random(1);
        BotLife.Type t = BotLife.Type.CAREFUL;
        assertEquals(BotLife.Activity.OFFLINE, BotLife.next(t, new BotLife.State(0, 3, true, true, true), r));
        assertEquals(BotLife.Activity.SHOP, BotLife.next(t, new BotLife.State(0, 0, true, true, true), r));
        assertEquals(BotLife.Activity.SELL, BotLife.next(t, new BotLife.State(0, 0, false, true, true), r));
        assertEquals(BotLife.Activity.TRAIN, BotLife.next(t, new BotLife.State(0.1, 0, false, false, true), r));
        for (int i = 0; i < 500; i++) {
            BotLife.Activity a = BotLife.next(t, new BotLife.State(0.9, 0, false, false, false), r);
            assertNotEquals(BotLife.Activity.TRAIN, a);
            assertNotEquals(BotLife.Activity.FMSHOP, a);
        }
    }

    @Test
    void paceLifeFileRoundTrips(@TempDir Path dir) throws IOException {
        BotLife.Pace p = new BotLife.Pace();
        p.online(1.5, LocalDate.of(2026, 12, 8));
        p.ownerH = 0.3;
        p.parties.put(59, 3);
        p.parties.put(53, 1);
        Path f = dir.resolve("bots").resolve("Ann.life");
        p.save(f);
        BotLife.Pace q = BotLife.Pace.load(f);
        assertEquals(1.5, q.onlineH);
        assertEquals(0.3, q.ownerH);
        assertEquals(LocalDate.of(2026, 12, 8), q.day);
        assertEquals(1.5, q.todayH);
        assertEquals(Map.of(59, 3, 53, 1), q.parties);
        assertEquals(0, BotLife.Pace.load(dir.resolve("none.life")).ratio());
        q.online(0.5, LocalDate.of(2026, 12, 9));
        assertEquals(0.5, q.todayH);
        assertEquals(2.0, q.onlineH);
    }

    @Test
    void pickTrainingSkipsPlayerMapsAndPrefersFewerLegs() {
        List<Integer> c = List.of(10, 20, 30, 40);
        Map<Integer, Integer> legs = Map.of(20, 3, 30, 1);
        assertEquals(30, BotLife.pickTraining(c, legs, Set.of(10), Set.of()));
        assertEquals(30, BotLife.pickTraining(c, legs, Set.of(30), Set.of(30)));
        assertEquals(20, BotLife.pickTraining(c, legs, Set.of(30), Set.of()));
        assertEquals(10, BotLife.pickTraining(c, Map.of(), Set.of(), Set.of()));
        assertEquals(-1, BotLife.pickTraining(List.of(10), legs, Set.of(10), Set.of()));
    }

    @Test
    void favouriteOnlineIsAboutEightyPercent() {
        Random r = new Random(5);
        int yes = 0;
        for (int i = 0; i < 1000; i++) {
            if (BotLife.favouriteOnline(r)) {
                yes++;
            }
        }
        assertEquals(800, yes, 50);
        assertTrue(BotLife.favourite(false, 3) && BotLife.favourite(true, 0) && !BotLife.favourite(false, 2));
    }
}
