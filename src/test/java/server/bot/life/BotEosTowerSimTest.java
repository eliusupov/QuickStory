package server.bot.life;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;
import server.maps.Portal;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Eos Tower floors leave by a touch portal at a ladder's top, some ladders hanging off a ledge's end: from the floor's bottom a trip climbs out on foot, before the 60 s rescue warp. */
@Tag("sim")
class BotEosTowerSimTest {
    private static final int[] FLOORS = {221020100, 221020200, 221020300, 221020800, 221021800, 221021900, 221022000, 221022100, 221023000,
            221023800, 221023900, 221024000, 221024100, 221024200, 221024300};

    @Test
    void everyFloorIsClimbedOut() throws Exception {
        BotSim.initOnce();
        List<String> stuck = new ArrayList<>();
        for (int floor : FLOORS) {
            Point start;
            int next;
            try (BotSim probe = new BotSim(true, floor, new Point(0, 0), new Point(0, 0))) {
                start = probe.map.getPortal("st01").getPosition();
                Portal top = probe.map.getPortal("top00");
                next = top.getTargetMapId();
            }
            try (BotSim s = new BotSim(true, floor, start, start).live(floor)) {
                s.bot.setMapTransitionComplete();
                s.self.travel.to(next);
                s.run(55_000, () -> s.bot.getMapId() != floor);
                if (s.bot.getMapId() != next) {
                    stuck.add(floor + " at " + s.bot.getPosition().x + "," + s.bot.getPosition().y);
                }
            }
        }
        assertTrue(stuck.isEmpty(), "still on " + stuck);
    }
}
