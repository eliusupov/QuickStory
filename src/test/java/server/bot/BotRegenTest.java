package server.bot;

import net.packet.InPacket;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotRegenTest {
    @Test
    void hpOnlyWhileStillWithSkillAndMapRate() {
        assertEquals(0, BotRegen.hp(false, 50, 1f));
        assertEquals(10, BotRegen.hp(true, 0, 1f));
        assertEquals(60, BotRegen.hp(true, 50, 1f));
        assertEquals(30, BotRegen.hp(true, 0, 3f));
    }

    @Test
    void mpIsBasePlusMageSkill() {
        assertEquals(3, BotRegen.mp(33, 0));
        assertEquals(3 + 33 * 16 / 10, BotRegen.mp(33, 16));
    }

    @Test
    void packetIsWhatTheHandlerReads() {
        InPacket p = BotPackets.in(BotRegen.packet(1234, 60, 5));
        p.skip(8);
        assertEquals(60, p.readShort());
        assertEquals(5, p.readShort());
        assertEquals(0, p.available());
    }
}
