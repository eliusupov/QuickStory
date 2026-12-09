package server.bot.party;

import server.bot.fight.BotBuff;
import server.bot.fight.BotEngage;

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
        Queue<BotFollow.Move> q = new ArrayDeque<>();
        BotFollow.Move a = new BotFollow.Move(1000, 1, new Point(), 0, new byte[0]);
        BotFollow.Move b = new BotFollow.Move(1100, 1, new Point(), 0, null);
        q.add(a);
        q.add(b);
        assertNull(BotFollow.pollDue(q, 1000 + BotFollow.DELAY_MS - 1));
        assertSame(a, BotFollow.pollDue(q, 1000 + BotFollow.DELAY_MS));
        assertNull(BotFollow.pollDue(q, 1000 + BotFollow.DELAY_MS));
        assertSame(b, BotFollow.pollDue(q, 1100 + BotFollow.DELAY_MS));
        assertEquals(0, q.size());
    }

    @Test
    void modeSwitchAndPotionThresholds() {
        assertTrue(BotEngage.fighting(60_000 + 59_999, 60_000, true, true));
        assertFalse(BotEngage.fighting(60_000 + BotEngage.IDLE_MS, 60_000, true, true));
        assertFalse(BotEngage.fighting(61_000, 60_000, false, true));
        assertFalse(BotEngage.fighting(61_000, 60_000, true, false));
        assertFalse(BotBuff.low(1000, 2000, 50));
        assertTrue(BotBuff.low(999, 2000, 50));
        assertTrue(BotBuff.low(29, 100, 30));
        assertFalse(BotBuff.low(30, 100, 30));
    }
}
