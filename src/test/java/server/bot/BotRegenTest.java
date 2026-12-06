package server.bot;

import net.packet.InPacket;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotRegenTest {
    @Test
    void amountsAreTenTimesMapRateAndThreeMp() {
        assertEquals(10, BotRegen.hp(1f));
        assertEquals(30, BotRegen.hp(3f));
        assertEquals(3, BotRegen.mp());
    }

    @Test
    void packetIsWhatTheHandlerReads() {
        InPacket p = BotPackets.in(BotRegen.packet(1234, 60, 5));
        assertEquals(1234, p.readInt());
        assertEquals(0x1400, p.readInt());
        assertEquals(60, p.readShort());
        assertEquals(5, p.readShort());
        assertEquals(0, p.available());
    }
}
