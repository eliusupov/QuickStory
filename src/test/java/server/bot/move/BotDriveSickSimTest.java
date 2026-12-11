package server.bot.move;

import client.Disease;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;
import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BotMove.drive with the disease checks behind the one any-disease test: a healthy bot walks to a mob, a stunned one stands. */
class BotDriveSickSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static int walked(boolean stunned) throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(0, 215), new Point(0, 215))) {
            s.kit(4000, 1500, 100, 100);
            s.mob(1210100, 400, 215);
            if (stunned) {
                Field f = client.Character.class.getDeclaredField("diseases");
                f.setAccessible(true);
                @SuppressWarnings("unchecked")
                Map<Disease, Object> m = (Map<Disease, Object>) f.get(s.bot);
                m.put(Disease.STUN, null);
                assertTrue(s.bot.hasAnyDisease());
            }
            int x0 = s.bot.getPosition().x;
            s.run(3000, () -> false);
            return Math.abs(s.bot.getPosition().x - x0);
        }
    }

    @Test
    void stunStandsHealthyWalks() throws Exception {
        assertTrue(walked(false) > 40, "healthy bot walks");
        assertEquals(0, walked(true), "stunned bot stands");
    }
}
