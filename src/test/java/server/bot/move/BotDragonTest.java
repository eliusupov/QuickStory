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
        Point owner = new Point(300, 0);
        int x = 0;
        while (d.run(owner)) {
            int at = last(d.queue())[1];
            assertTrue(at - x <= BotDragon.REACH, "at most " + BotDragon.REACH + " px a step");
            x = at;
        }
        assertEquals(owner.x - BotDragon.OFF, x);
        assertEquals(4, last(d.queue())[6], "he stands when he is there");
    }

    @Test
    void walksAtTheOwnersPaceBehindAWalkingOwner() {
        BotDragon d = new BotDragon();
        int x = 0, worst = 0;
        for (int i = 1; i <= 100; i++) { // 125 px/s
            d.run(new Point((int) (i * 3.75), 0));
            int at = d.queue().isEmpty() ? 0 : last(d.queue())[1];
            worst = Math.max(worst, at - x);
            x = at;
        }
        assertTrue(worst <= 4, "no dash and stop: " + worst + " px in a step");
        assertEquals(375 - BotDragon.OFF, x, 1);
    }

    @Test
    void settledSendsNothing() {
        BotDragon d = new BotDragon();
        assertFalse(d.run(new Point(3, 10)));
        assertTrue(d.queue().isEmpty());
    }

    @Test
    void farOwnerSnaps() {
        BotDragon d = new BotDragon();
        assertTrue(d.run(new Point(1000, 500)));
        List<int[]> f = d.queue();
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
        for (int i = 0; i < 17; i++) {
            d.run(new Point(200, 0));
        }
        assertEquals(4, d.queue().get(0)[6]);
        assertEquals(2, last(d.queue())[6]);
    }
}
