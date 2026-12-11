package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.move.BotNav;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ludibrium 221024300 (White Bunnies): the exit portal top00 hangs above the top of the central rope; a bot on that rope's top must get off it and fight, and a trip out must end in the portal. */
@Tag("sim")
class BotPillarSimTest {
    private static final int MAP = 221024300, ROPE_X = 3, ROPE_TOP = 435;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static BotSim bunnies() throws Exception {
        BotSim s = new BotSim(true, MAP, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 31).live(7);
        for (int[] m : s.natives) {
            s.mob(m[0], m[1], m[2]);
        }
        s.self.leader = null;
        BotNav nav = BotNav.of(s.map);
        s.bot.setPosition(BotEval.stand(s, nav.plats.get(nav.platformAt(new Point(ROPE_X, 760))), ROPE_X));
        return s;
    }

    @Test
    void aTripOutEndsInThePortalAboveTheRopeTop() throws Exception {
        try (BotSim s = bunnies()) {
            s.self.travel.to(221024400);
            assertTrue(s.run(60_000, () -> s.bot.getMapId() != MAP), "still on the map, at " + s.bot.getPosition() + " mode " + s.self.mode());
        }
    }

    @Test
    void aBotLeftOnTheRopeTopComesDownAndFights() throws Exception {
        try (BotSim s = bunnies()) {
            s.self.travel.to(221024400);
            assertTrue(s.run(60_000, () -> s.self.body.phys.climbing() && s.bot.getPosition().y < ROPE_TOP + 40), "never reached the rope top, at " + s.bot.getPosition());
            s.self.travel.cancel();
            s.run(60_000, () -> s.live.kills > 0);
            assertTrue(s.live.kills > 0, "no kill in 60 s, at " + s.bot.getPosition() + " climbing " + s.self.body.phys.climbing() + " mode " + s.self.mode());
        }
    }
}
