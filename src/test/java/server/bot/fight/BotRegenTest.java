package server.bot.fight;

import server.bot.BotPackets;

import net.packet.InPacket;
import org.junit.jupiter.api.Test;

import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotRegenTest {
    @org.junit.jupiter.api.BeforeAll
    static void load() {
        client.SkillFactory.loadAllSkills();
    }

    private static IntUnaryOperator skills(int... idLevel) {
        return id -> {
            for (int i = 0; i < idLevel.length; i += 2) {
                if (idLevel[i] == id) {
                    return idLevel[i + 1];
                }
            }
            return 0;
        };
    }

    @Test
    void baseAmountsAreTenAndThreeTimesMapRate() {
        assertEquals(10, BotRegen.hp(0, 1f));
        assertEquals(30, BotRegen.hp(0, 3f));
        assertEquals(3, BotRegen.mp(0, 1f));
        assertEquals(4, BotRegen.mp(0, 1.5f));
    }

    @Test
    void improvedHpRecoveryHalvesIntervalAndAddsThreePerLevel() {
        assertEquals(10_000, BotRegen.hpInterval(skills()));
        assertEquals(5_000, BotRegen.hpInterval(skills(1000000, 1)));
        assertEquals(0, BotRegen.hpBonus(skills()));
        assertEquals(15, BotRegen.hpBonus(skills(1000000, 5)));
        assertEquals(25, BotRegen.hp(BotRegen.hpBonus(skills(1000000, 5)), 1f));
    }

    @Test
    void endureAddsHpAndMp() {
        assertEquals(9, BotRegen.hpBonus(skills(4100002, 3)));
        assertEquals(3, BotRegen.mpBonus(skills(4200001, 3), 50));
    }

    @Test
    void improvingMpRecoveryIsLevelTimesTenthOfCharLevel() {
        assertEquals(50, BotRegen.mpBonus(skills(2000000, 10), 50));
        assertEquals(79, BotRegen.mp(50, 1.5f));
    }

    @Test
    void packetIsWhatTheHandlerReads() {
        InPacket p = BotPackets.in(BotRegen.packet(1234, 60, 5));
        assertEquals(1234, p.readInt());
        assertEquals(0x1400, p.readInt());
        assertEquals(60, p.readShort());
        assertEquals(5, p.readShort());
        assertEquals(0, p.readByte());
        assertEquals(0, p.available());
    }

    /** Recorded from the owner's real client (client-truth.log HEAL_OVER_TIME): MP-only and HP-only ticks, 13 bytes each. */
    @Test
    void packetMatchesTheOwnersRealClient() {
        assertEquals("43704301001400000000030000", hex(BotRegen.packet(0x01437043, 0, 3)));
        assertEquals("0B024401001400000A00000000", hex(BotRegen.packet(0x0144020B, 10, 0)));
    }

    private static String hex(net.packet.OutPacket o) {
        StringBuilder sb = new StringBuilder();
        for (byte b : o.getBytes()) {
            sb.append(String.format("%02X", b));
        }
        return sb.toString();
    }
}
