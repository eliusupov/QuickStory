package server.bot.move;

import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BotFollowerTest {
    private static int[] last(List<int[]> f) {
        return f.get(f.size() - 1);
    }

    @Test
    void trailsOwnerWithinOffsetAtMostSevenPerStep() {
        BotFollower d = new BotFollower(BotFollower.MIR, false);
        Point owner = new Point(300, 0);
        int x = 0;
        while (d.run(owner)) {
            int at = last(d.queue())[1];
            assertTrue(at - x <= BotFollower.REACH, "at most " + BotFollower.REACH + " px a step");
            x = at;
        }
        assertEquals(owner.x - BotFollower.MIR.off(), x);
        assertEquals(4, last(d.queue())[6], "he stands when he is there");
    }

    @Test
    void walksAtTheOwnersPaceBehindAWalkingOwner() {
        BotFollower d = new BotFollower(BotFollower.MIR, false);
        int x = 0, worst = 0;
        for (int i = 1; i <= 100; i++) { // 125 px/s
            d.run(new Point((int) (i * 3.75), 0));
            int at = d.queue().isEmpty() ? 0 : last(d.queue())[1];
            worst = Math.max(worst, at - x);
            x = at;
        }
        assertTrue(worst <= 4, "no dash and stop: " + worst + " px in a step");
        assertEquals(375 - BotFollower.MIR.off(), x, 1);
    }

    @Test
    void settledSendsNothing() {
        BotFollower d = new BotFollower(BotFollower.MIR, false);
        assertFalse(d.run(new Point(3, 10)));
        assertTrue(d.queue().isEmpty());
    }

    @Test
    void farOwnerSnaps() {
        BotFollower d = new BotFollower(BotFollower.MIR, false);
        assertTrue(d.run(new Point(1000, 500)));
        List<int[]> f = d.queue();
        assertEquals(1000, last(f)[1]);
        assertEquals(500, last(f)[2]);
        assertArrayEquals(new int[]{4, 1000, 500, 0, 0, 0, 4, 0}, f.get(0), "the snap is a type 4 fragment of no duration at the owner (0x53b018(4))");
        assertEquals(0, f.get(1)[0]);
    }

    @Test
    void aPacketIsTheFirstStepCountThatQueuesFiveHundredMs() {
        assertTrue((BotFollower.MAX_STEPS - 1) * BotFollower.STEP_MS < 500 && BotFollower.MAX_STEPS * BotFollower.STEP_MS >= 500, "CMovePath 0x6a1502 with the flag set");
        assertEquals(510, BotFollower.SEND_MS);
    }

    @Test
    void stanceTurnsToWalkAfterFiveSteps() {
        BotFollower d = new BotFollower(BotFollower.MIR, false);
        for (int i = 0; i < 17; i++) {
            d.run(new Point(200, 0));
        }
        assertEquals(4, d.queue().get(0)[6]);
        assertEquals(2, last(d.queue())[6]);
    }

    /** v84 CVecCtrlSummoned 0xa0f753 / 0xa0f82a. */
    @Test
    void summonsTrailAtTheClientsDistances() {
        for (BotFollower.Kind k : new BotFollower.Kind[]{BotFollower.CYGNUS, BotFollower.SUMMON}) {
            BotFollower s = new BotFollower(k, false);
            int x = 0;
            while (s.run(new Point(250, 15))) {
                int at = last(s.queue())[1];
                assertTrue(at - x <= 7, "at most 7 px a step");
                x = at;
            }
            assertEquals(250 - (k == BotFollower.CYGNUS ? 42 : 70), x);
            assertEquals(0, last(s.queue())[2], "15 px higher or lower: it does not follow up or down");
        }
    }

    @Test
    void aSummonRisesSevenPxAStepOnceItsOwnerStaysThirtyStepsAbove() {
        BotFollower s = new BotFollower(BotFollower.CYGNUS, false);
        Point up = new Point(0, -60);
        for (int i = 0; i < 29; i++) {
            s.run(up);
        }
        assertEquals(0, last(s.queue())[2]);
        s.run(up);
        assertEquals(-7, last(s.queue())[2]);
        while (s.run(up)) {
            assertTrue(last(s.queue())[2] >= -60);
        }
        assertEquals(-60, last(s.queue())[2], "to his own height");
    }
}
