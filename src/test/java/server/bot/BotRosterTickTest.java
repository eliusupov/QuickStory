package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pooled tick runs every bot once per beat, whatever order the maps are submitted in, and the beat timer sees each beat end. */
@Tag("sim")
class BotRosterTickTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void everyBotStepsOncePerBeatAndBeatsAreTimed() throws Exception {
        int[] maps = {100000000, 101000000, 102000000};
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int i = 1; i < 9; i++) {
                bots.add(s.addBot(3000 + i, "R" + i, new Point(0, 0), Job.CLERIC, 40));
            }
            for (int i = 0; i < bots.size(); i++) {
                MapleMap m = s.mapOf(maps[i % 3]);
                bots.get(i).lead(null);
                s.warp(bots.get(i).bot, m, new Point(m.getRandomPlayerSpawnpoint().getPosition()));
            }
            int[] before = bots.stream().mapToInt(b -> b.steps).toArray();
            int rounds = 5;
            long beats = BotRoster.TICKS.sorted().length;
            for (int t = 0; t < rounds; t++) {
                BotRoster.tickAll();
            }
            for (int i = 0; i < bots.size(); i++) {
                assertEquals(before[i] + rounds, bots.get(i).steps, "bot " + i);
            }
            long end = System.nanoTime() + 5_000_000_000L;
            while (BotRoster.TICKS.sorted().length < beats + rounds && System.nanoTime() < end) {
                Thread.sleep(10);
            }
            long[] seen = BotRoster.TICKS.sorted();
            assertTrue(seen.length >= beats + rounds, "every beat is timed: " + seen.length);
            assertTrue(seen[seen.length - 1] > 0);
            assertEquals(3, BotRoster.MAP_NS.keySet().stream().filter(k -> k == maps[0] || k == maps[1] || k == maps[2]).count(), "the dearest-first order has a cost per map");
        }
    }

    @Test
    void aMapWithNoPlayerStepsEverySixthBeat() throws Exception {
        int[] maps = {100000000, 101000000, 102000000};
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) { // the sim's owner stands on the first map
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int i = 1; i < 9; i++) {
                bots.add(s.addBot(3000 + i, "R" + i, new Point(0, 0), Job.CLERIC, 40));
            }
            for (int i = 0; i < bots.size(); i++) {
                MapleMap m = i == 4 ? server.maps.MapFactory.loadMapFromWz(maps[1], 0, 2, null) : s.mapOf(maps[i % 3]); // bot 4: the same map on another channel
                bots.get(i).lead(null);
                s.warp(bots.get(i).bot, m, new Point(m.getRandomPlayerSpawnpoint().getPosition()));
            }
            int[] before = bots.stream().mapToInt(b -> b.steps).toArray();
            int rounds = 3 * BotRoster.SLOW_BEATS;
            for (int t = 0; t < rounds; t++) {
                BotRoster.tickAll(false);
                Thread.sleep(40); // the live beat does not wait for the map jobs
            }
            Thread.sleep(300);
            for (int i = 0; i < bots.size(); i++) {
                int stepped = bots.get(i).steps - before[i];
                if (i % 3 == 0) {
                    assertTrue(stepped >= 2 * BotRoster.SLOW_BEATS, "under a player's eyes every beat: bot " + i + " stepped " + stepped);
                } else {
                    assertEquals(3, stepped, "unwatched bot " + i);
                }
            }
        }
    }
}
