package server.bot.move;

import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BotDragonTest {
    private static int[] last(List<int[]> f) {
        return f.get(f.size() - 1);
    }

    @Test
    void trailsOwnerWithinOffsetAtMostSevenPerStep() {
        BotDragon d = new BotDragon();
        int x = 0, y = 0, stance = 4;
        Point owner = new Point(300, 0);
        for (int i = 0; i < 6; i++) {
            List<int[]> f = d.run(x, y, owner, 17, stance);
            if (f == null) {
                break;
            }
            int steps = f.stream().mapToInt(e -> e[7] / BotDragon.STEP_MS).sum();
            assertTrue(steps <= BotDragon.MAX_STEPS);
            assertTrue(last(f)[1] - x <= BotDragon.REACH * steps);
            x = last(f)[1];
            y = last(f)[2];
            stance = last(f)[6];
        }
        assertEquals(owner.x - BotDragon.OFF, x);
    }

    @Test
    void settledSendsNothing() {
        assertNull(new BotDragon().run(100, 50, new Point(103, 60), 17, 4));
    }

    @Test
    void farOwnerSnaps() {
        BotDragon d = new BotDragon();
        List<int[]> f = d.run(0, 0, new Point(1000, 500), 17, 4);
        assertEquals(1000, last(f)[1]);
        assertEquals(500, last(f)[2]);
        assertArrayEquals(new int[]{4, 1000, 500, 0, 0, 0, 4, 0}, f.get(0), "the snap is a type 4 fragment of no duration at the owner (0x53b018(4))");
        assertEquals(0, f.get(1)[0]);
    }

    @Test
    void aPacketIsTheFirstStepCountThatQueuesFiveHundredMs() {
        assertTrue((BotDragon.MAX_STEPS - 1) * BotDragon.STEP_MS < 500 && BotDragon.MAX_STEPS * BotDragon.STEP_MS >= 500, "CMovePath 0x6a1502 with the flag set");
        assertEquals(510, BotDragon.SEND_MS);
    }

    @Test
    void stanceTurnsToWalkAfterFiveSteps() {
        BotDragon d = new BotDragon();
        List<int[]> f = d.run(0, 0, new Point(200, 0), 17, 4);
        assertEquals(4, f.get(0)[6]);
        assertEquals(2, last(f)[6]);
    }
}
