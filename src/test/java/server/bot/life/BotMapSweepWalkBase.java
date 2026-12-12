package server.bot.life;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The sweep of BotMapSweepTest, with BotNav built for the maps of one slice only: the slices run as classes in parallel forks. */
@Tag("sim")
abstract class BotMapSweepWalkBase {
    static final int SLICES = 12;

    abstract int slice();

    @Test
    void everyReachablePopularMapIsDrawnAtSomeLevelAndWalkable() {
        List<BotMapSweepTest.Row> rows = BotMapSweepTest.sweep(slice(), SLICES);
        List<String> flagged = new ArrayList<>();
        for (BotMapSweepTest.Row r : rows) {
            boolean popular = BotMapSweepTest.POPULAR.matcher(r.name()).find();
            boolean bad = !r.reachable() || !r.walkable() || r.drawnLevels() == 0;
            System.out.println("SWEEP " + r.map() + " " + r.name() + " levels " + r.lo() + "-" + r.hi() + " reachable=" + r.reachable() + " walkable=" + r.walkable()
                    + " drawnAt=" + r.drawnLevels() + (r.drawnLevels() > 0 ? " (" + r.firstDrawn() + "-" + r.lastDrawn() + ")" : "") + (popular ? " POPULAR" : "") + (popular && bad ? " FLAG" : ""));
            if (popular && bad) {
                flagged.add(r.map() + " " + r.name());
            }
        }
        assertTrue(flagged.isEmpty(), "popular maps no bot can pick, reach or walk: " + flagged);
        for (BotMapSweepTest.Row r : rows) {
            assertTrue(r.walkable(), "map " + r.map() + " " + r.name() + " is a candidate but BotNav does not build it (nor is it swum)");
        }
    }
}
