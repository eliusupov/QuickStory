package server.maps;

import client.Character;
import client.Client;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.BotActs;
import server.bot.BotPackets;
import tools.PacketCreator;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A visit that cannot enter always answers with a mini-room error; the client never waits on a silent server. */
class PlayerShopVisitTest {
    private static final int FULL = 2, NOT_ALLOWED = 17, CLOSED_FOR_NOW = 18, GONE = 1;

    private static Character chr(String name, int id) {
        Character c = mock(Character.class);
        Client client = mock(Client.class);
        when(c.getName()).thenReturn(name);
        when(c.getId()).thenReturn(id);
        when(c.getClient()).thenReturn(client);
        when(c.getPosition()).thenReturn(new Point());
        when(c.getMap()).thenReturn(mock(MapleMap.class));
        return c;
    }

    private static PlayerShop shop(boolean open) {
        PlayerShop s = new PlayerShop(chr("owner", 1), "title", 5140000);
        s.setOpen(open);
        return s;
    }

    private static List<byte[]> sent(Character c) {
        ArgumentCaptor<Packet> p = ArgumentCaptor.forClass(Packet.class);
        verify(c, Mockito.atLeast(0)).sendPacket(p.capture());
        return p.getAllValues().stream().map(Packet::getBytes).toList();
    }

    private static void assertError(int status, Character c) {
        List<byte[]> out = sent(c);
        assertEquals(1, out.size());
        assertArrayEquals(PacketCreator.getMiniRoomError(status).getBytes(), out.get(0));
    }

    @Test
    void fullShopSaysFull() {
        try (MockedStatic<PacketCreator> pc = Mockito.mockStatic(PacketCreator.class, inv ->
                inv.getMethod().getName().equals("getMiniRoomError") ? inv.callRealMethod() : mock(Packet.class))) {
            PlayerShop s = shop(true);
            for (int i = 0; i < 3; i++) {
                assertTrue(s.visitShop(chr("v" + i, 10 + i)));
            }
            Character late = chr("late", 99);
            assertFalse(s.visitShop(late));
            assertError(FULL, late);
        }
    }

    @Test
    void closedShopSaysMaintenance() {
        PlayerShop s = shop(false);
        Character v = chr("v", 10);
        assertFalse(s.visitShop(v));
        assertError(CLOSED_FOR_NOW, v);
    }

    @Test
    void bannedVisitorIsTold() {
        PlayerShop s = shop(true);
        s.banPlayer("v");
        Character v = chr("v", 10);
        assertFalse(s.visitShop(v));
        assertError(NOT_ALLOWED, v);
    }

    @Test
    void revisitResendsTheRoomInsteadOfStaySilent() {
        try (MockedStatic<PacketCreator> pc = Mockito.mockStatic(PacketCreator.class, inv -> mock(Packet.class))) {
            PlayerShop s = shop(true);
            Character v = chr("v", 10);
            assertTrue(s.visitShop(v));
            assertTrue(s.visitShop(v));
            verify(v.getClient(), Mockito.times(2)).sendPacket(Mockito.any());
        }
    }

    @Test
    void visitToAVanishedShopSaysGone() {
        Client c = mock(Client.class);
        Character v = mock(Character.class);
        MapleMap map = mock(MapleMap.class);
        when(c.getPlayer()).thenReturn(v);
        when(c.tryacquireClient()).thenReturn(true);
        when(v.getMap()).thenReturn(map);
        when(map.getMapObject(1234)).thenReturn(null);
        new PlayerInteractionHandler().handlePacket(BotPackets.in(BotActs.shopVisit(1234)), c);
        assertError(GONE, v);
        verify(v, never()).dropMessage(Mockito.anyInt(), Mockito.anyString());
    }
}
