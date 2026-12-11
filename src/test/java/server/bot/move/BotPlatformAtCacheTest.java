package server.bot.move;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The packed cache answers what a fresh lookup answers, for points it sees many times and for ones that collide in a slot. */
@Tag("sim")
class BotPlatformAtCacheTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void cachedAnswerEqualsFreshLookup() throws Exception {
        try (BotSim s = new BotSim(false, 100000000, new Point(0, 0), new Point(0, 0), client.Job.FIGHTER, 40)) {
            BotNav nav = BotNav.of(s.map);
            Random r = new Random(3);
            Point[] pts = new Point[20_000];
            for (int i = 0; i < pts.length; i++) {
                pts[i] = new Point(r.nextInt(6000) - 3000, r.nextInt(3000) - 1500);
            }
            for (int round = 0; round < 3; round++) {
                for (Point p : pts) {
                    assertEquals(nav.lookupPlatform(p), nav.platformAt(p), p.toString());
                }
            }
            assertEquals(nav.lookupPlatform(new Point(5_000_000, 0)), nav.platformAt(new Point(5_000_000, 0)));
        }
    }
}
