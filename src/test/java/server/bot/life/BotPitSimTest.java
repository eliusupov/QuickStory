package server.bot.life;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** A bot in the pit under New Leaf City (a floor with no way off) leaves by the touch portal over it, as a player does, long before the trip's 60 s rescue. */
@Tag("sim")
class BotPitSimTest {
    @Test
    void thePitsTouchPortalTakesHimOut() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 600010600, new Point(675, -445), new Point(675, -445)).live(7)) {
            s.bot.setMapTransitionComplete();
            s.self.travel.to(600000000);
            s.run(20_000, () -> s.bot.getMapId() != 600010600);
            assertNotEquals(600010600, s.bot.getMapId(), "still in the pit at " + s.bot.getPosition());
        }
    }
}
