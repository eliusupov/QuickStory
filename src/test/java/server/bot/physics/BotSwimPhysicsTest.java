package server.bot.physics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static server.bot.physics.BotPhysics.*;

/** CalcFloat's swim branch (0x9fa4c0): the speeds he settles at in open water, swimSpeed 140 x swimSpeedH, Physics.img swimForce. */
class BotSwimPhysicsTest {
    static BotPhysics sea() {
        BotPhysics p = new BotPhysics(BotPhysics.Field.of(new int[][]{{1, -9000, 9000, 9000, 9000, 0, 0}, {2, 8000, -9000, 8100, -9000, 0, 0}}, new int[0][], true, 1.0, null));
        p.place(0, 0);
        return p;
    }

    static double settle(BotPhysics p, int keys, boolean vertical) {
        for (int i = 0; i < 100; i++) {
            p.step(TICK_MS, keys);
        }
        return vertical ? p.vspeedPxPerSec() : p.hspeedPxPerSec();
    }

    @Test
    void openWaterSpeeds() {
        assertEquals(140, settle(sea(), 0, true), 1e-6, "no key: he sinks to swimSpeed");
        assertEquals(42, settle(sea(), UP, true), 1e-6, "up only slows the sink, to 0.3 of it");
        assertEquals(210, settle(sea(), DOWN, true), 1e-6, "down sinks him at 1.5 times it");
        assertEquals(140, settle(sea(), RIGHT, false), 1e-6);
        BotPhysics fast = sea();
        fast.setStats(140, 100);
        assertEquals(196, settle(fast, RIGHT, false), 1e-6, "speed: the side limit scales with swimSpeedH");
    }

    @Test
    void aJumpStrokeLiftsHimThenTheWaterSlowsIt() {
        BotPhysics p = sea();
        settle(p, 0, true);
        int y0 = p.yi();
        p.step(TICK_MS, UP | JUMP);
        assertEquals(-700, p.vspeedPxPerSec(), 50, "swimSpeedV x swimSpeed x 5");
        for (int i = 0; i < 10; i++) {
            p.step(TICK_MS, UP);
        }
        assertEquals(true, p.yi() < y0 - 60, "" + (p.yi() - y0));
    }
}
