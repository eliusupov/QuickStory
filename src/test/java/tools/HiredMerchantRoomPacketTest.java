package tools;

import client.Character;
import client.Client;
import client.Job;
import net.packet.OutPacket;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import net.packet.Packet;
import org.mockito.ArgumentCaptor;
import server.maps.HiredMerchant;
import server.maps.MapleMap;

import java.awt.Point;
import java.lang.reflect.Method;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v84 CMiniRoomBaseDlg::OnEnterBase (0x674aa6, shared by every room type incl. the hired merchant) and the
 * visitor-add arm (0x674bad) read a job short after each occupant's name except the merchant's slot 0.
 * A visitor entry without it shifts every later field and the client dies with error 38 (packet too short).
 */
class HiredMerchantRoomPacketTest {
    private static final int JOB = 0x0112;

    private static Character visitor() {
        Character c = mock(Character.class);
        Job job = mock(Job.class);
        when(job.getId()).thenReturn(JOB);
        when(c.getJob()).thenReturn(job);
        when(c.getName()).thenReturn("Vis");
        when(c.getMeso()).thenReturn(7);
        return c;
    }

    private static final byte[] LOOK = {0x4C, 0x4F, 0x4F, 0x4B};

    private static MockedStatic<PacketCreator> avatarAsMarker() {
        MockedStatic<PacketCreator> pc = Mockito.mockStatic(PacketCreator.class, Mockito.CALLS_REAL_METHODS);
        pc.when(() -> PacketCreator.addCharLook(any(), any(), anyBoolean())).thenAnswer(inv -> {
            inv.<OutPacket>getArgument(0).writeBytes(LOOK);
            return null;
        });
        return pc;
    }

    private static byte[] body(byte[] packet) {
        byte[] out = new byte[packet.length - 2];
        System.arraycopy(packet, 2, out, 0, out.length);
        return out;
    }

    @Test
    void visitorAddEndsWithTheJobShort() {
        try (MockedStatic<PacketCreator> pc = avatarAsMarker()) {
            byte[] expected = new OutPacketBuilder().b(4).b(2).raw(LOOK).str("Vis").s(JOB).bytes();
            assertArrayEquals(expected, body(PacketCreator.hiredMerchantVisitorAdd(visitor(), 2).getBytes()));
        }
    }

    @Test
    void roomEntryCarriesTheJobShortOnEveryVisitor() {
        try (MockedStatic<PacketCreator> pc = avatarAsMarker()) {
            Character v = visitor();
            HiredMerchant hm = mock(HiredMerchant.class);
            when(hm.getVisitorSlotThreadsafe(v)).thenReturn(0);
            when(hm.getItemId()).thenReturn(5030000);
            when(hm.getVisitorCharacters()).thenReturn(new Character[]{v, null, null});
            when(hm.isOwner(v)).thenReturn(false);
            when(hm.getOwner()).thenReturn("Own");
            when(hm.getDescription()).thenReturn("shop");
            when(hm.getItems()).thenReturn(List.of());

            byte[] expected = new OutPacketBuilder()
                    .b(5).b(5).b(4).s(1).i(5030000).str("Hired Merchant")
                    .b(1).raw(LOOK).str("Vis").s(JOB)
                    .b(0xFF).s(0).str("Own").str("shop").b(0x10).i(7).b(0).b(0)
                    .bytes();
            assertArrayEquals(expected, body(PacketCreator.getHiredMerchant(v, hm, false).getBytes()));
        }
    }

    /** v84 entrusted OnLeave (0x521dd7) words only reasons 6/17-20; the owner's close (0x2A) already closes and words it. */
    @Test
    void closingTheMerchantSendsTheOwnerOnlyTheCloseNotice() throws Exception {
        Character owner = mock(Character.class);
        Client client = mock(Client.class);
        when(owner.getClient()).thenReturn(client);
        when(owner.getMap()).thenReturn(mock(MapleMap.class));
        when(owner.getPosition()).thenReturn(new Point());
        HiredMerchant hm = new HiredMerchant(owner, "shop", 5030000);
        when(owner.getHiredMerchant()).thenReturn(hm);

        Method removeOwner = HiredMerchant.class.getDeclaredMethod("removeOwner", Character.class);
        removeOwner.setAccessible(true);
        removeOwner.invoke(hm, owner);

        ArgumentCaptor<Packet> sent = ArgumentCaptor.forClass(Packet.class);
        verify(owner).sendPacket(sent.capture());
        assertArrayEquals(new byte[]{0x2A, 0}, body(sent.getValue().getBytes()));
    }

    private static final class OutPacketBuilder {
        private final ByteArrayOutputStream o = new ByteArrayOutputStream();

        OutPacketBuilder b(int v) {
            o.write(v);
            return this;
        }

        OutPacketBuilder s(int v) {
            o.write(v);
            o.write(v >> 8);
            return this;
        }

        OutPacketBuilder i(int v) {
            s(v);
            return s(v >> 16);
        }

        OutPacketBuilder str(String v) {
            s(v.length());
            o.writeBytes(v.getBytes(StandardCharsets.US_ASCII));
            return this;
        }

        OutPacketBuilder raw(byte[] v) {
            o.writeBytes(v);
            return this;
        }

        byte[] bytes() {
            return o.toByteArray();
        }
    }
}
