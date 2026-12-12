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
    @CsvSource({"104030000,-1654,-325,104020000", "104040000,958,-1103,104040001", "102050000,53,-114,103000103", "104040000,958,-750,106010101", "104040000,958,-750,104040001", "910000001,790,34,100000000", "910000000,1012,-266,100000000", "910000000,853,-266,100000000", "910000000,837,-266,102000000", "910000000,517,4,100000000", "910000000,813,4,101000000", "910000000,-538,34,103000000", "910000000,850,-266,910000009", "910000000,1031,4,910000004", "910000000,-550,34,910000001", "910000000,-550,34,910000009", "910000000,-550,34,910000013", "910000000,-550,34,910000022", "910000000,840,-266,910000010", "910000000,1331,-266,910000013", "910000000,1331,-266,910000007", "910000000,1031,4,910000005", "910000000,1031,4,910000009"})
    void heLeavesTheSpot(int map, int x, int y, int dest) throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, map, new Point(x, y), new Point(x, y)).live(10)) {
            s.kit(4000, 1500, 100, 100);
            s.bot.setMapTransitionComplete();
            s.self.travel.to(dest);
            long t0 = server.bot.BotClock.now();
            s.run(90_000, () -> s.bot.getMapId() != map);
            assertNotEquals(map, s.bot.getMapId(), "still on " + map + " at " + s.bot.getPosition() + ": " + s.self.mode());
            org.junit.jupiter.api.Assertions.assertTrue(server.bot.BotClock.now() - t0 < BotTrip.STILL_MS, "stood " + (server.bot.BotClock.now() - t0) + " ms before the stall warp");
        }
    }

    /** Whatever holds him (live: a rope in 104040000, a Free Market room, keys 0 for 5+ min): a trip that leaves him still for a minute warps him to its map. */
    @org.junit.jupiter.api.Test
    void aTripThatHoldsHimStillWarpsHimThere() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 100020000, new Point(-60, 215), new Point(-60, 215)).live(10)) {
            s.kit(4000, 1500, 100, 100);
            s.bot.setMapTransitionComplete();
            s.self.travel.to(100000000);
            Point at = new Point(s.bot.getPosition());
            org.junit.jupiter.api.Assertions.assertFalse(s.self.trip.watch(s.map, at, 0));
            s.self.steps++;
            org.junit.jupiter.api.Assertions.assertFalse(s.self.trip.watch(s.map, new Point(at.x + 10, at.y), BotTrip.STILL_MS - 1), "a minute not yet");
            s.self.steps++;
            org.junit.jupiter.api.Assertions.assertTrue(s.self.trip.watch(s.map, new Point(at.x + 10, at.y), BotTrip.STILL_MS + 1));
            org.junit.jupiter.api.Assertions.assertEquals(100000000, s.bot.getMapId());
        }
    }

    /** Live (2026-12): bots that did other things for a minute in the Free Market entrance (a deal, a look at a shop) were logged STUCK, and warped, the moment their next walk began: the clock must count only steps the trip itself had. */
    @org.junit.jupiter.api.Test
    void aWalkThatBeginsAfterBusyTicksIsNotStill() throws Exception {
        BotSim.initOnce();
        java.util.List<server.bot.BotEvents.Row> rows = new java.util.ArrayList<>();
        server.bot.BotEvents.capture(rows::addAll);
        try (BotSim s = new BotSim(true, 910000000, new Point(1331, -266), new Point(1331, -266)).live(10)) {
            s.kit(4000, 1500, 100, 100);
            s.self.leader = null;
            s.bot.setMapTransitionComplete();
            s.self.travel.to(910000013);
            s.run(100, () -> false);
            s.self.stay = true;
            s.run(90_000, () -> false);
            s.self.stay = false;
            s.run(500, () -> false);
            server.bot.BotEvents.flush();
            org.junit.jupiter.api.Assertions.assertEquals(910000000, s.bot.getMapId(), "warped away at once");
            org.junit.jupiter.api.Assertions.assertEquals(0, rows.stream().filter(e -> e.kind() == server.bot.BotEvents.Kind.STUCK.ordinal()).count(), rows.toString());
        } finally {
            server.bot.BotEvents.capture(null);
        }
    }
}
