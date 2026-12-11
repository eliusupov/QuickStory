package tools;

import client.Character;
import client.Client;
import client.Job;
import net.packet.OutPacket;
import net.packet.Packet;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.maps.MapleMap;
import server.maps.PlayerShop;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v84 CPersonalShopDlg::OnLeave (0x6fafb1): an EXIT for the viewer's own slot reads a reason byte and words only
 * 0/4 (left), 5 (expelled), 3 (closed) and 2; any other reason opens an OK box with an empty string.
 * Every packet a visitor receives must therefore leave his own slot alone, or carry one of those reasons.
 */
class PlayerShopRoomTest {
    private static final byte[] LOOK = {0x4C, 0x4F, 0x4F, 0x4B};
    private static final int PLAYER_INTERACTION_HEADER = 2, VISIT = 4, ROOM = 5, EXIT = 0x0A;
    private static final int LEFT = 0, CLOSED = 3, EXPELLED = 5, FULL = 2;

    private static Character chr(String name, int id) {
        Character c = mock(Character.class);
        Client client = mock(Client.class);
        Job job = mock(Job.class);
        when(job.getId()).thenReturn(100);
        when(c.getJob()).thenReturn(job);
        when(c.getName()).thenReturn(name);
        when(c.getId()).thenReturn(id);
        when(c.getClient()).thenReturn(client);
        when(c.getPosition()).thenReturn(new Point());
        when(c.getMap()).thenReturn(mock(MapleMap.class));
        return c;
    }

    private static MockedStatic<PacketCreator> avatarAsMarker() {
        MockedStatic<PacketCreator> pc = Mockito.mockStatic(PacketCreator.class, Mockito.CALLS_REAL_METHODS);
        pc.when(() -> PacketCreator.addCharLook(any(), any(), anyBoolean())).thenAnswer(inv -> {
            inv.<OutPacket>getArgument(0).writeBytes(LOOK);
            return null;
        });
        return pc;
    }

    private static List<byte[]> received(Character c) {
        ArgumentCaptor<Packet> p = ArgumentCaptor.forClass(Packet.class);
        verify(c, Mockito.atLeast(0)).sendPacket(p.capture());
        return p.getAllValues().stream().map(pk -> Arrays.copyOfRange(pk.getBytes(), PLAYER_INTERACTION_HEADER, pk.getBytes().length)).toList();
    }

    private static PlayerShop shop(Character owner) {
        PlayerShop s = new PlayerShop(owner, "naruto's shop", 5140000);
        s.setOpen(true);
        return s;
    }

    /** What the v84 client would do with each packet; a failure names the packet that would open an empty box. */
    private static void assertNoEmptyBox(String who, int mySlot, List<byte[]> packets) {
        for (byte[] p : packets) {
            int mode = p[0] & 0xFF;
            if (mode == EXIT && (p[1] & 0xFF) == mySlot) {
                assertTrue(p.length > 2, who + " own-slot EXIT without a reason");
                int reason = p[2] & 0xFF;
                assertTrue(reason == LEFT || reason == CLOSED || reason == EXPELLED || reason == 4,
                        who + " own-slot EXIT with reason " + reason + " opens an empty message box");
            }
            if (mode == VISIT) {
                int slot = p[1] & 0xFF;
                assertTrue(slot >= 1 && slot <= 3, who + " got a visitor in slot " + slot);
            }
        }
    }

    @Test
    void aVisitorLeavingNeverTouchesTheOthersOwnSlot() {
        try (MockedStatic<PacketCreator> pc = avatarAsMarker()) {
            Character owner = chr("5ug4rH4wk", 1), longBoi = chr("LongBoi", 2), panda = chr("PaNdA", 3);
            PlayerShop s = shop(owner);
            assertTrue(s.visitShop(longBoi));
            assertTrue(s.visitShop(panda));
            s.removeVisitor(panda);
            assertTrue(s.visitShop(panda));
            s.removeVisitor(longBoi);

            ArgumentCaptor<Packet> room = ArgumentCaptor.forClass(Packet.class);
            verify(longBoi.getClient()).sendPacket(room.capture());
            assertEquals(ROOM, room.getValue().getBytes()[PLAYER_INTERACTION_HEADER]);

            List<byte[]> got = received(longBoi);
            // the echoed VISIT of himself, PaNdA in slot 2, out again, in again; nothing else reaches him
            assertEquals(VISIT, got.get(0)[0]);
            assertArrayEquals(new byte[]{VISIT, 2}, Arrays.copyOf(got.get(1), 2));
            assertArrayEquals(new byte[]{EXIT, 2, 0}, got.get(2));
            assertEquals(VISIT, got.get(3)[0]);
            assertEquals(4, got.size());
            assertNoEmptyBox("LongBoi", 1, got);
            assertTrue(s.getVisitors()[0] == null && s.getVisitors()[1] == panda, "slots stay where they were");
        }
    }

    @Test
    void theOwnerClosingTellsEachVisitorHisOwnSlotAndTheClosedReason() {
        try (MockedStatic<PacketCreator> pc = avatarAsMarker()) {
            Character owner = chr("5ug4rH4wk", 1), longBoi = chr("LongBoi", 2), panda = chr("PaNdA", 3);
            PlayerShop s = shop(owner);
            s.visitShop(longBoi);
            s.visitShop(panda);
            s.closeShop();

            assertTrue(received(longBoi).stream().anyMatch(p -> Arrays.equals(p, new byte[]{EXIT, 1, CLOSED})));
            List<byte[]> pandaGot = received(panda);
            assertTrue(pandaGot.stream().anyMatch(p -> Arrays.equals(p, new byte[]{EXIT, 2, CLOSED})));
            assertNoEmptyBox("LongBoi", 1, received(longBoi));
            assertNoEmptyBox("PaNdA", 2, pandaGot);
        }
    }

    @Test
    void aBanNamesTheBannedVisitorsOwnSlot() {
        try (MockedStatic<PacketCreator> pc = avatarAsMarker()) {
            Character owner = chr("own", 1), a = chr("a", 2), b = chr("b", 3);
            PlayerShop s = shop(owner);
            s.visitShop(a);
            s.visitShop(b);
            s.banPlayer("b");
            assertTrue(received(b).stream().anyMatch(p -> Arrays.equals(p, new byte[]{EXIT, 2, EXPELLED})));
            assertNoEmptyBox("a", 1, received(a));
        }
    }

    @Test
    void fiveBotsAgainstThreeSeatsNeverSeatMoreThanThreeOrSendASlotPastThree() {
        try (MockedStatic<PacketCreator> pc = avatarAsMarker()) {
            Character owner = chr("own", 1), longBoi = chr("LongBoi", 2);
            PlayerShop s = shop(owner);
            assertTrue(s.visitShop(longBoi));
            List<Character> bots = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                bots.add(chr("bot" + i, 10 + i));
            }
            int seated = 0;
            for (Character b : bots) {
                if (s.visitShop(b)) {
                    seated++;
                } else {
                    assertEquals(FULL, received(b).get(0)[2]);
                }
                assertTrue(Arrays.stream(s.getVisitors()).filter(v -> v != null).count() <= 3);
            }
            assertEquals(2, seated);
            s.removeVisitor(bots.get(0));
            assertTrue(s.visitShop(bots.get(2)));
            assertTrue(Arrays.stream(s.getVisitors()).filter(v -> v != null).count() <= 3);
            assertNoEmptyBox("LongBoi", 1, received(longBoi));
            assertFalse(received(longBoi).isEmpty());
        }
    }

    /** v84 CPersonalShopDlg::OnLeave (0x6fafcd) compares the leaving slot with the dialog's my-position (+0xc8) that the ROOM packet sets, and 0x674fff pushes his avatar into that slot every frame: a hard-coded 1 crashed the client once the visitor in slot 1 left. */
    @Test
    void theRoomPacketCarriesTheViewersOwnSeat() {
        try (MockedStatic<PacketCreator> pc = avatarAsMarker()) {
            Character owner = chr("own", 1), first = chr("first", 2), longBoi = chr("LongBoi", 3);
            PlayerShop s = shop(owner);
            s.visitShop(first);
            s.visitShop(longBoi);
            int myPos = PLAYER_INTERACTION_HEADER + 3;
            assertEquals(2, PacketCreator.getPlayerShop(s, s.seat(longBoi)).getBytes()[myPos]);
            assertEquals(1, PacketCreator.getPlayerShop(s, s.seat(first)).getBytes()[myPos]);
            assertEquals(0, PacketCreator.getPlayerShop(s, s.seat(owner)).getBytes()[myPos]);

            s.removeVisitor(first);
            assertEquals(2, s.seat(longBoi));
            assertEquals(2, PacketCreator.getPlayerShop(s, s.seat(longBoi)).getBytes()[myPos]);
            assertNoEmptyBox("LongBoi", 2, received(longBoi));
        }
    }

    @Test
    void theOwnersChatIsSlotZeroEvenInAFullShop() {
        try (MockedStatic<PacketCreator> pc = avatarAsMarker()) {
            Character owner = chr("own", 1), a = chr("a", 2), b = chr("b", 3), c = chr("c", 4);
            PlayerShop s = shop(owner);
            s.visitShop(a);
            s.visitShop(b);
            s.visitShop(c);
            assertEquals(0, s.seat(owner));
            assertEquals(3, s.seat(c));
        }
    }

    @Test
    void exitPacketsMatchTheV84Layout() {
        assertArrayEquals(new byte[]{EXIT, 2, CLOSED}, Arrays.copyOfRange(PacketCreator.shopErrorMessage(CLOSED, 2).getBytes(), 2, 5));
        assertArrayEquals(new byte[]{EXIT, 3, 0, 0}, Arrays.copyOfRange(PacketCreator.getPlayerShopRemoveVisitor(3).getBytes(), 2, 6));
    }
}
