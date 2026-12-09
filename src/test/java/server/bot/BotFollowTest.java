package server.bot;

import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class BotFollowTest {
    @Test
    void replaysInOrderOnlyAfterDelay() {
        Queue<Bot.Move> q = new ArrayDeque<>();
        Bot.Move a = new Bot.Move(1000, 1, new Point(), 0, new byte[0]);
        Bot.Move b = new Bot.Move(1100, 1, new Point(), 0, null);
        q.add(a);
        q.add(b);
        assertNull(Bot.pollDue(q, 1000 + Bot.DELAY_MS - 1));
        assertSame(a, Bot.pollDue(q, 1000 + Bot.DELAY_MS));
        assertNull(Bot.pollDue(q, 1000 + Bot.DELAY_MS));
        assertSame(b, Bot.pollDue(q, 1100 + Bot.DELAY_MS));
        assertEquals(0, q.size());
    }

    @Test
    void modeSwitchAndPotionThresholds() {
        assertTrue(Bot.fighting(60_000 + 59_999, 60_000, true, true));
        assertFalse(Bot.fighting(60_000 + Bot.IDLE_MS, 60_000, true, true));
        assertFalse(Bot.fighting(61_000, 60_000, false, true));
        assertFalse(Bot.fighting(61_000, 60_000, true, false));
        assertFalse(BotBuff.low(1000, 2000, 50));
        assertTrue(BotBuff.low(999, 2000, 50));
        assertTrue(BotBuff.low(29, 100, 30));
        assertFalse(BotBuff.low(30, 100, 30));
    }
}
