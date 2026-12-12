package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A flyer hanging over a void, far above the floor he stands on, is no target: the live STUCK events were bots on Kerning subway line 1 floors standing 440 px under the Stirges that chase another bot. */
@Tag("sim")
class BotAloftMobSimTest {
    private static final int SUBWAY = 103000102;
    private static final int STIRGE = 2300100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void heDoesNotStandUnderAFlyerFarAboveHisFloor() throws Exception {
        List<BotEvents.Row> rows = new ArrayList<>();
        BotEvents.capture(rows::addAll);
        try (BotSim s = new BotSim(true, SUBWAY, new Point(176, 793), new Point(0, 0), Job.WARRIOR, 20)) {
            s.self.leader = null;
            s.self.solo.off = true;
            Monster m = s.mob(STIRGE, 173, 800);
            s.map.moveMonster(m, new Point(173, 356));
            s.run(30_000, () -> false);
            BotEvents.flush();
            assertEquals(List.of(), s.tickErrors);
            long stuck = rows.stream().filter(r -> r.kind() == BotEvents.Kind.STUCK.ordinal()).count();
            assertEquals(0, stuck, "BUG: he stood under a flyer 437 px above his floor until the stuck timer dropped it, " + stuck + " times");
        } finally {
            BotEvents.capture(null);
        }
    }

    /** The Subway Drone hovers 54 px over the arrival floor, out of a standing sword's box: one STUCK teaches him the type, and its six brothers are no targets (he used to stand under each for 5 s and then leave the map). */
    @Test
    void oneStuckUnderAHoveringFlyerDropsItsWholeType() throws Exception {
        List<BotEvents.Row> rows = new ArrayList<>();
        BotEvents.capture(rows::addAll);
        try (BotSim s = new BotSim(true, 600020200, new Point(-1200, -1404), new Point(0, 0), Job.WARRIOR, 17)) {
            s.self.leader = null;
            s.self.solo.off = true;
            for (int x : new int[]{-1250, -1150, -1050, -950, -850}) {
                Monster m = s.mob(9400540, x, -1400);
                s.map.moveMonster(m, new Point(x, -1437));
            }
            s.run(40_000, () -> false);
            BotEvents.flush();
            long stuck = rows.stream().filter(r -> r.kind() == BotEvents.Kind.STUCK.ordinal()).count();
            assertEquals(1, stuck, "BUG: a STUCK per flyer of one type: " + stuck);
        } finally {
            BotEvents.capture(null);
        }
    }
}
