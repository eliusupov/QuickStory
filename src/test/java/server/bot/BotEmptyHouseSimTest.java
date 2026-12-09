package server.bot;

import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.life.BotTravelMap;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Henesys' portal to An Empty House stands a pixel under its ledge, above another floor: he arrives from the up-portal on the ledge and presses up, he does not fall back. */
@Tag("sim")
class BotEmptyHouseSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void henesysToTheEmptyHouse() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(290, 64), new Point(0, 0), Job.FIGHTER, 30)) {
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
            s.self.leader = null;
            s.bot.setMapTransitionComplete();
            BotTravelMap.route(100000000, 100000002, false);
            s.self.travel.to(100000002);
            assertTrue(s.run(90_000, () -> s.bot.getMapId() == 100000002), "never got in, at " + s.bot.getMapId() + " " + s.bot.getPosition());
        }
    }
}
