package server.bot;

import server.bot.party.BotFollow;

import client.Character;
import client.Client;
import client.command.commands.gm2.BotCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.awt.Point;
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
    private final Bot[] up = new Bot[1];

    @AfterEach
    void reset() {
        if (up[0] != null) {
            BotRoster.unregister(up[0]);
        }
    }

    private Bot running(Character bot, Character leader) {
        Bot b = new Bot();
        b.bot = bot;
        b.lead(leader);
        BotRoster.register(b);
        up[0] = b;
        return b;
    }

    @Test
    void offResetsEverythingEvenWhenDisconnectThrows() {
        Character bot = mock(Character.class);
        Client client = mock(Client.class);
        when(bot.getClient()).thenReturn(client);
        doThrow(new NullPointerException("account view")).when(client).forceDisconnect();
        Bot b = running(bot, mock(Character.class));
        b.stay = true;
        b.farmSpot = new Point(1, 2);

        assertDoesNotThrow(b::stop);

        assertNull(b.bot());
        assertNull(b.ownLeader());
        assertFalse(b.stay);
        assertNull(b.farmSpot);
    }

    @Test
    void offTwiceDisconnectsOnce() {
        Character bot = mock(Character.class);
        Client client = mock(Client.class);
        when(bot.getClient()).thenReturn(client);
        Bot b = running(bot, mock(Character.class));

        b.stop();
        b.stop();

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
    void onWhileRunningIsRefusedNotDoubled() {
        Character basher = mock(Character.class);
        when(basher.getId()).thenReturn(BotRoster.BOT_CHAR_ID);
        running(basher, mock(Character.class));
        Character gm = mock(Character.class);
        Client c = mock(Client.class);
        when(c.getPlayer()).thenReturn(gm);
        new BotCommand().execute(c, new String[]{"on"});
        verify(gm).yellowMessage("The bot is already running.");
    }

    @Test
    void leaderLeavingKeepsHimOnlineOnHisOwn() {
        Character bot = mock(Character.class);
        Client client = mock(Client.class);
        when(bot.getClient()).thenReturn(client);
        when(bot.isLoggedin()).thenReturn(true);
        when(bot.isAlive()).thenReturn(true);
        Character leader = mock(Character.class);
        Client lc = mock(Client.class);
        when(leader.getClient()).thenReturn(lc);
        when(lc.getChannel()).thenReturn(2);
        when(client.getChannel()).thenReturn(1);
        Bot b = running(bot, leader);
        try {
            b.step();
        } catch (RuntimeException e) {
            // the rest of the tick needs a real map
        }
        assertNull(b.ownLeader());
        assertSame(bot, b.bot());
        verify(client, times(0)).forceDisconnect();
    }

    @Test
    void ownerMapChangeIsFollowedEvenAfterWalkingMoves() {
        Queue<BotFollow.Move> q = new ArrayDeque<>();
        BotFollow.Move walk = new BotFollow.Move(1000, 1, new Point(), 0, new byte[0]);
        BotFollow.Move warp = new BotFollow.Move(2000, 2, new Point(5, 5), 0, null);
        BotFollow.Move laterWalk = new BotFollow.Move(2500, 2, new Point(), 0, new byte[0]);
        q.add(walk);
        q.add(warp);
        q.add(laterWalk);
        assertNull(BotFollow.dueMapChange(q, 2000 + BotFollow.DELAY_MS - 1));
        assertEquals(3, q.size());
        assertSame(warp, BotFollow.dueMapChange(q, 2000 + BotFollow.DELAY_MS));
        assertEquals(1, q.size());
        assertSame(laterWalk, q.peek());
    }

    @Test
    void newestMapChangeWins() {
        Queue<BotFollow.Move> q = new ArrayDeque<>();
        BotFollow.Move a = new BotFollow.Move(1000, 2, new Point(), 0, null);
        BotFollow.Move b = new BotFollow.Move(1200, 3, new Point(), 0, null);
        q.add(a);
        q.add(b);
        assertSame(b, BotFollow.dueMapChange(q, 1200 + BotFollow.DELAY_MS));
        assertEquals(0, q.size());
    }
}
