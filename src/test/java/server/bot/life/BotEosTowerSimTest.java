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

    /** A map no player is on steps slowly: the run-up to a rope and a walk to a spot still follow the body each physics step. He rocked before the rope of this floor for good. */
    @Test
    void theRopeJumpIsTakenAtTheSlowBeat() throws Exception {
        BotSim.initOnce();
        int floor = 221023900;
        Point start = server.bot.BotMaps.portal(floor, "st01");
        try (BotSim s = new BotSim(true, floor, start, start).live(floor)) {
            s.stepMs = server.bot.BotRoster.SLOW_MS;
            s.bot.setMapTransitionComplete();
            s.self.travel.to(221024000);
            s.run(55_000, () -> s.bot.getMapId() != floor);
            assertTrue(s.bot.getMapId() == 221024000, "still on " + floor + " at " + s.bot.getPosition());
        }
    }

    /** The 5th floor's only way up is a jump onto the foot of a steep ramp; a miss drops him to the floor below and he tries again. Live, no bot got past it: they warped to Ludibrium. */
    @Test
    void theFifthFloorsRampIsJumped() throws Exception {
        BotSim.initOnce();
        for (client.Job job : new client.Job[]{client.Job.PRIEST, client.Job.HERMIT, client.Job.CRUSADER}) {
            Point start = server.bot.BotMaps.portal(221020500, "under00");
            try (BotSim s = new BotSim(true, 221020500, start, start, job, 100).live(3)) {
                s.self.lead(null);
                s.bot.setMapTransitionComplete();
                s.self.travel.to(221020600);
                s.run(240_000, () -> s.bot.getMapId() != 221020500);
                assertTrue(s.bot.getMapId() == 221020600 && s.self.via == server.bot.BotEvents.Via.PORTAL.ordinal(), job + " on " + s.bot.getMapId() + " at " + s.bot.getPosition() + " via " + s.self.via);
            }
        }
    }
}
