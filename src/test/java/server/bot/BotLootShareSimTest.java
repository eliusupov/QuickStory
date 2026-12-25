package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import server.maps.MapItem;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kill and loot: a solo bot on a busy map takes nearly every drop of his kills before anyone else may (15 s), and still hunts. */
@Tag("sim")
class BotLootShareSimTest {
    private static final long RUN_MS = 120_000, OWNED_MS = 15_000;
    private static final int SEEDS = 10; // two runs swing by 10% on their own

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @ParameterizedTest
    @CsvSource({"FIGHTER,40,100020000,0", "FIGHTER,40,105040302,0", "HUNTER,40,101010100,0", "HUNTER,40,105040302,0", "ASSASSIN,40,103000101,0",
            "ASSASSIN,40,105040302,0", "IL_WIZARD,40,102010000,0", "IL_WIZARD,40,105040302,0", "ASSASSIN,40,103000101,1", "IL_WIZARD,40,102010000,1"})
    void takesTheDropsOfHisKills(Job job, int level, int map, int leaves) throws Exception {
        int due = 0, taken = 0, kills = 0;
        long litter = 0, steps = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            try (BotSim s = BotEval.hunt(new BotEval.Case("loot share", new BotEval.Spec(job, level, map), map, seed))) {
                s.self.lead(null);
                BotSim.setField(s.self.solo, "off", leaves == 0);
                Map<MapItem, Long> open = new HashMap<>();
                Map<MapItem, Long> got = new HashMap<>();
                long[] sum = new long[2];
                long end = BotClock.now() + RUN_MS;
                s.run(RUN_MS, () -> {
                    s.map.getMapObjectsInRange(new Point(), Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM)).forEach(o -> {
                        if (open.putIfAbsent((MapItem) o, BotClock.now()) == null) {
                            ((MapItem) o).setDropTime(BotClock.now()); // the sim's mocked server stamps 0
                        }
                    });
                    for (MapItem it : open.keySet()) {
                        if (it.isPickedUp()) {
                            got.putIfAbsent(it, BotClock.now());
                        } else if (it.age() > 5000) {
                            sum[0]++;
                        }
                    }
                    sum[1]++;
                    return false;
                });
                for (Map.Entry<MapItem, Long> e : open.entrySet()) {
                    if (e.getValue() < end - OWNED_MS) {
                        due++;
                        taken += got.getOrDefault(e.getKey(), Long.MAX_VALUE) - e.getValue() <= OWNED_MS ? 1 : 0;
                    }
                }
                litter += sum[0];
                steps += sum[1];
                kills += s.live.kills;
                assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw " + s.tickErrors);
            }
        }
        System.out.printf("[loot] %s %d leaves %d: kills/min %.1f, taken in 15 s %d/%d = %.0f%%, lying > 5 s %.1f%n", job, map, leaves, kills * 60_000.0 / (SEEDS * RUN_MS), taken, due, 100.0 * taken / Math.max(1, due), (double) litter / steps);
        assertTrue(due == 0 || taken >= 0.85 * due, "BUG: he left loot on the ground: took " + taken + " of " + due);
    }
}
