package server.bot.physics;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotMaps;
import server.bot.move.BotBody;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sim")
class BotSteepStepTest {
    /** Lith Harbor's box at x 2830 starts with a 2 px wide, 21 px high foothold no walker gets up: bots walking right stood against it for good; he jumps it. */
    @Test
    void aWalkerGetsOverLithHarborsSteepStep() {
        BotBody b = new BotBody(BotPhysics.forMap(BotMaps.real(104000000)), 2800, 440, 0);
        for (int t = 50; t < 10_000 && b.phys.x() < 2960; t += 50) {
            b.advance(t, BotPhysics.RIGHT);
        }
        assertTrue(b.phys.x() >= 2960, "stuck at " + b.phys.x() + "," + b.phys.y() + " fh " + b.phys.foothold());
    }
}
