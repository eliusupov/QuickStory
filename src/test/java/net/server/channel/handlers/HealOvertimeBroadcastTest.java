package net.server.channel.handlers;

import client.Character;
import client.autoban.AutobanManager;
import net.packet.InPacket;
import net.packet.Packet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import server.maps.MapleMap;
import testutil.HandlerTest;
import testutil.Packets;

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

    private void prepare() {
        when(chr.isLoggedinWorld()).thenReturn(true);
        when(chr.getAutobanManager()).thenReturn(autoban);
        when(chr.getMap()).thenReturn(map);
        when(map.getRecovery()).thenReturn(1f);
    }

    @Test
    void naturalRegenIsNeverBroadcastToTheMap() {
        prepare();
        new HealOvertimeHandler().handlePacket(heal(10), client);
        verify(chr).addHP(10);
        verify(map, never()).broadcastMessage(any(Character.class), any(Packet.class), eq(false));
    }
}
