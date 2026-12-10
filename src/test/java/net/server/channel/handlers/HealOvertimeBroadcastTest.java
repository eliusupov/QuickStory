package net.server.channel.handlers;

import client.Character;
import client.autoban.AutobanManager;
import net.packet.InPacket;
import net.packet.Packet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import server.maps.MapleMap;
import testutil.HandlerTest;
import testutil.Packets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HealOvertimeBroadcastTest extends HandlerTest {
    @Mock
    private MapleMap map;

    @Mock
    private AutobanManager autoban;

    private InPacket heal(int hp) {
        return Packets.buildInPacket(out -> {
            out.writeInt(0);
            out.writeInt(0);
            out.writeShort(hp);
            out.writeShort(0);
        });
    }

    private void prepare(int hpBefore, int hpAfter) {
        when(chr.isLoggedinWorld()).thenReturn(true);
        when(chr.getAutobanManager()).thenReturn(autoban);
        when(chr.getMap()).thenReturn(map);
        when(map.getRecovery()).thenReturn(1f);
        when(chr.getHp()).thenReturn(hpBefore, hpAfter);
    }

    @Test
    void nothingShownWhenAlreadyFull() {
        prepare(100, 100);
        new HealOvertimeHandler().handlePacket(heal(10), client);
        verify(map, never()).broadcastMessage(any(Character.class), any(Packet.class), eq(false));
    }

    @Test
    void shownAmountIsWhatWasActuallyGained() {
        prepare(95, 100);
        new HealOvertimeHandler().handlePacket(heal(10), client);
        ArgumentCaptor<Packet> sent = ArgumentCaptor.forClass(Packet.class);
        verify(map).broadcastMessage(eq(chr), sent.capture(), eq(false));
        assertArrayEquals(tools.PacketCreator.showHpHealed(chr.getId(), 5).getBytes(), sent.getValue().getBytes());
    }
}
