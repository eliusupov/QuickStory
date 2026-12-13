package server.bot.move;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The packed floorGap cache answers what a fresh foothold lookup answers, on repeats, slot collisions, no-floor points and out-of-range coordinates. */
@Tag("sim")
class BotFloorGapCacheTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void cachedAnswerEqualsFreshLookup() throws Exception {
        try (BotSim s = new BotSim(false, 100000000, new Point(0, 0), new Point(0, 0), client.Job.FIGHTER, 40)) {
            BotNav nav = BotNav.of(s.map);
            Random r = new Random(5);
            int[][] pts = new int[20_000][];
            for (int i = 0; i < pts.length; i++) {
                pts[i] = new int[]{r.nextInt(6000) - 3000, r.nextInt(3000) - 1500};
            }
            for (int round = 0; round < 3; round++) {
                for (int[] p : pts) {
                    assertEquals(nav.floorGapAt(p[0], p[1]), nav.floorGap(p[0], p[1]), p[0] + "," + p[1]);
                }
            }
            int[][] far = {{5_000_000, 0}, {0, 5_000_000}, {-5_000_000, -5_000_000}, {Integer.MAX_VALUE, 0}, {0, Integer.MIN_VALUE}};
            for (int[] p : far) {
                assertEquals(nav.floorGapAt(p[0], p[1]), nav.floorGap(p[0], p[1]));
            }
        }
    }
}
