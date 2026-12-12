package server.bot.life;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** Spots where live bots stood frozen on a trip (2026-12 monitor): he gets off them. */
@Tag("sim")
class BotTripStuckSimTest {
    @ParameterizedTest(name = "{0} ({1},{2}) to {3}")
    @CsvSource({"104030000,-1654,-325,104020000", "104040000,958,-1103,104040001", "102050000,53,-114,103000103"})
    void heLeavesTheSpot(int map, int x, int y, int dest) throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, map, new Point(x, y), new Point(x, y)).live(10)) {
            s.kit(4000, 1500, 100, 100);
            s.bot.setMapTransitionComplete();
            s.self.travel.to(dest);
            s.run(90_000, () -> s.bot.getMapId() != map);
            assertNotEquals(map, s.bot.getMapId(), "still on " + map + " at " + s.bot.getPosition() + ": " + s.self.mode());
        }
    }
}
