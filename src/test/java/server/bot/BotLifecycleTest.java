package server.bot;

import client.Character;
import client.Client;
import client.command.commands.gm2.BotCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BotLifecycleTest {
    @AfterEach
    void reset() {
        Bot.despawn();
    }

    private static void running(Character bot, Character owner) throws Exception {
        for (Object[] f : new Object[][]{{"bot", bot}, {"owner", owner}}) {
            Field field = Bot.class.getDeclaredField((String) f[0]);
            field.setAccessible(true);
            field.set(null, f[1]);
        }
    }

    @Test
    void offResetsEverythingEvenWhenDisconnectThrows() throws Exception {
        Character bot = mock(Character.class);
        Client client = mock(Client.class);
        when(bot.getClient()).thenReturn(client);
        doThrow(new NullPointerException("account view")).when(client).forceDisconnect();
        running(bot, mock(Character.class));
        Bot.stay = true;
        Bot.farmSpot = new Point(1, 2);

        assertDoesNotThrow(Bot::despawn);

        assertNull(Bot.bot());
        assertNull(Bot.owner());
        assertFalse(Bot.stay);
        assertNull(Bot.farmSpot);
    }

    @Test
    void offTwiceDisconnectsOnce() throws Exception {
        Character bot = mock(Character.class);
        Client client = mock(Client.class);
        when(bot.getClient()).thenReturn(client);
        running(bot, mock(Character.class));

        Bot.despawn();
        Bot.despawn();

        verify(client, times(1)).forceDisconnect();
    }

    @Test
    void commandOffWhenAlreadyOffIsHarmless() {
        Character gm = mock(Character.class);
        Client c = mock(Client.class);
        when(c.getPlayer()).thenReturn(gm);
        assertDoesNotThrow(() -> new BotCommand().execute(c, new String[]{"off"}));
        assertDoesNotThrow(() -> new BotCommand().execute(c, new String[]{"off"}));
        verify(gm, times(2)).yellowMessage("Bot is off.");
    }

    @Test
    void onWhileRunningIsRefusedNotDoubled() throws Exception {
        running(mock(Character.class), mock(Character.class));
        Character gm = mock(Character.class);
        Client c = mock(Client.class);
        when(c.getPlayer()).thenReturn(gm);
        new BotCommand().execute(c, new String[]{"on"});
        verify(gm).yellowMessage("The bot is already running.");
    }

    @Test
    void ownerMapChangeIsFollowedEvenAfterWalkingMoves() {
        Queue<Bot.Move> q = new ArrayDeque<>();
        Bot.Move walk = new Bot.Move(1000, 1, new Point(), 0, new byte[0]);
        Bot.Move warp = new Bot.Move(2000, 2, new Point(5, 5), 0, null);
        Bot.Move laterWalk = new Bot.Move(2500, 2, new Point(), 0, new byte[0]);
        q.add(walk);
        q.add(warp);
        q.add(laterWalk);
        assertNull(Bot.dueMapChange(q, 2000 + Bot.DELAY_MS - 1));
        assertEquals(3, q.size());
        assertSame(warp, Bot.dueMapChange(q, 2000 + Bot.DELAY_MS));
        assertEquals(1, q.size());
        assertSame(laterWalk, q.peek());
    }

    @Test
    void newestMapChangeWins() {
        Queue<Bot.Move> q = new ArrayDeque<>();
        Bot.Move a = new Bot.Move(1000, 2, new Point(), 0, null);
        Bot.Move b = new Bot.Move(1200, 3, new Point(), 0, null);
        q.add(a);
        q.add(b);
        assertSame(b, Bot.dueMapChange(q, 1200 + Bot.DELAY_MS));
        assertEquals(0, q.size());
    }
}
