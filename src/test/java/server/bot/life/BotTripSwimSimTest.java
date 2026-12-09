package server.bot.life;

import net.server.Server;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A trip that starts on a map the bot cannot walk (swim / fly: no BotNav) warps him on and does not fail the tick. */
@Tag("sim")
class BotTripSwimSimTest {
    private static final int MAP = 230000000, DEST = 230020000;

    @Test
    void aTripFromAMapWithoutANavDoesNotThrow() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, MAP, new Point(0, 0), new Point(0, 0)).live(7)) {
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
            s.kit(4000, 1500, 100, 100);
            s.bot.setMapTransitionComplete();
            BotTravelMap.route(MAP, DEST, false);
            s.self.travel.to(DEST);
            s.run(20_000, () -> s.bot.getMapId() != MAP);
            assertEquals(DEST, s.bot.getMapId());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
