package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A shooter beside a mob at a platform end past the map's side wall: the step back could never finish, so he took hits and never swung (live: Henesys 104030001, 14 minutes, no STUCK row). */
@Tag("sim")
class BotFrozenSwingSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aStepBackIntoTheSideWallDoesNotKeepHimFromSwinging() throws Exception {
        try (BotSim s = new BotSim(true, 104030001, new Point(0, 0), new Point(0, 0), Job.THIEF, 11)) {
            s.self.leader = null;
            s.self.solo.off = true;
            s.warp(s.bot, s.map, new Point(1465, 995));
            s.mob(1210102, 1432, 994);
            s.run(5_000, () -> false);
            long before = s.self.stats.dealt;
            s.run(45_000, () -> false);
            assertTrue(s.self.stats.dealt > before, "he stood at the mob and dealt nothing, dealt " + before + " then " + s.self.stats.dealt);
            assertEquals(0, s.tickErrors.size());
        }
    }
}
