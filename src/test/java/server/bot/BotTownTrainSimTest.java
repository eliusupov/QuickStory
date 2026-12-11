package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.life.BotSolo;
import server.bot.life.BotZones;
import server.bot.life.BotTravelMap;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sim")
class BotTownTrainSimTest {
    private static final int[][] TOWNS = {{104000000, 9}, {100000000, 9}, {101000000, 9}, {102000000, 9}, {103000000, 9}, {105040300, 25}, {200000000, 40}, {220000000, 40}};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aTrainingBotInATownPicksAFieldAndLeaves() throws Exception {
        for (int[] t : TOWNS) {
            try (BotSim s = new BotSim(true, t[0], new Point(0, 0), new Point(0, 0), Job.BEGINNER, t[1])) {
                s.stepMs = 50;
                s.self.leader = null;
                s.self.solo.off = false;
                long t0 = BotClock.now();
                while (BotClock.now() - t0 < 120_000 && s.bot.getMapId() == t[0]) {
                    s.run(1000, () -> false);
                    BotSolo.awaitChoices();
                }
                int pick = s.self.solo.map();
                assertTrue(s.bot.getMapId() != t[0] || pick >= 0, "town " + t[0] + ": no map picked, mode " + s.self.mode());
                assertTrue(pick < 0 || BotZones.trainable(pick, BotTravelMap.node(pick).mobs()) && !BotTravelMap.node(pick).mobs().isEmpty(), "town " + t[0] + ": picked " + pick);
                assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            }
        }
    }
}
