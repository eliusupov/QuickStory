package server.bot.move;

import org.junit.jupiter.api.Test;
import server.bot.physics.BotPhysics;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A walker stops where the approach model says on a normal floor and on ice (fs 0.2). */
class BotBrakeTest {
    @Test
    void approachSettles() {
        for (double slip : new double[]{1.0, 0.2}) {
            settle(slip);
        }
    }

    private static void settle(double slip) {
        for (int start : new int[]{-300, -60, -20, 20, 60, 300}) {
            BotBody b = new BotBody(BotPhysics.Field.of(new int[][]{{1, -3000, 0, 3000, 0, 0, 0}}, new int[][]{}, false, slip, null), start, 0, 0);
            long t = 0;
            int at = -1, minX = start, maxX = start;
            for (int i = 0; i < 1200; i++) {
                int d = 0 - b.phys.xi();
                if (Math.abs(d) <= BotBody.ARRIVE && Math.abs(b.phys.hspeedPxPerSec()) < 15 && at < 0) {
                    at = i;
                }
                t += 16;
                b.advance(t, b.approach(d));
                minX = Math.min(minX, b.phys.xi());
                maxX = Math.max(maxX, b.phys.xi());
            }
            int past = start < 0 ? maxX : -minX; // px beyond the target
            org.junit.jupiter.api.Assertions.assertTrue(past <= BotBody.ARRIVE, "slip " + slip + " from " + start + " overshot by " + past);
            org.junit.jupiter.api.Assertions.assertTrue(at >= 0 && at * 16 < 8000, "slip " + slip + " from " + start + " settled at " + at);
            org.junit.jupiter.api.Assertions.assertTrue(Math.abs(b.phys.xi()) <= BotBody.ARRIVE, "end " + b.phys.xi());
        }
    }
}
