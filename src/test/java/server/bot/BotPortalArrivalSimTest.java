package server.bot;

import server.bot.life.BotTravelMap;

import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Taking a portal is one step: he arrives where the portal puts him and stays on the new map (no walk-back from a stale body of the old map). */
@Tag("sim")
class BotPortalArrivalSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void kerningToTheTicketBoothStaysInTheBooth() throws Exception {
        for (int dx = 0; dx < 3; dx++) { // a few arrival offsets: the old body moved a pixel in the warping tick in some of them
            try (BotSim s = new BotSim(true, 103000000, new Point(652 - 60 + dx * 25, 425), new Point(0, 0), Job.FIGHTER, 50)) {
                Server srv = Server.getInstance();
                net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
                org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
                s.self.leader = null;
                s.bot.setMapTransitionComplete();
                BotTravelMap.route(103000000, 103000100, false);
                s.self.travel.to(103000100);
                assertTrue(s.run(60_000, () -> s.bot.getMapId() == 103000100), "never reached the booth, at " + s.bot.getPosition());
                Point arrived = new Point(s.bot.getPosition());
                s.run(3_000, () -> s.bot.getMapId() != 103000100);
                assertEquals(103000100, s.bot.getMapId(), "sent back to Kerning from " + arrived);
                assertTrue(s.bot.getPosition().y < 200, "stale position " + s.bot.getPosition());
                assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            }
        }
    }
}
