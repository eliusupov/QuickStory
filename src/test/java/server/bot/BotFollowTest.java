package server.bot;

import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotFollowTest {
    @Test
    void staysWhenClose() {
        assertNull(Bot.nextPoint(new Point(0, 0), new Point(80, 10)));
    }

    @Test
    void stepsTowardOwnerBothWays() {
        assertEquals(new Point(Bot.STEP, 0), Bot.nextPoint(new Point(0, 0), new Point(500, 0)));
        assertEquals(new Point(500 - Bot.STEP, 0), Bot.nextPoint(new Point(500, 0), new Point(0, 0)));
    }

    @Test
    void neverOvershoots() {
        Point p = Bot.nextPoint(new Point(0, 0), new Point(Bot.FOLLOW_DISTANCE + 5, 0));
        assertTrue(p.x > 0 && p.x < Bot.FOLLOW_DISTANCE + 5);
    }

    @Test
    void snapsOnUnwalkableVerticalGap() {
        assertEquals(new Point(10, 300), Bot.nextPoint(new Point(0, 0), new Point(10, 300)));
    }
}
