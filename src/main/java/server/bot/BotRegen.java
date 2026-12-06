package server.bot;

import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;

/** The client's natural HP / MP recovery: every 10 s it sends HEAL_OVER_TIME with the amounts, the server only validates and adds them. */
final class BotRegen {
    static final int INTERVAL_MS = 10_000;
    // ayumilovemaple.wordpress.com/2009/09/06/maplestory-formula-compilation: base HP 10 / 10 s while inactive, base MP 3 / 10 s
    private static final int BASE_HP = 10;
    private static final int BASE_MP = 3;

    private BotRegen() {
    }

    /** HP per interval: nothing while he moves; standing still base + Improved HP Recovery (Skill.wz hp), scaled by the map's recovery rate (the server's own check scales by it). */
    static int hp(boolean still, int skillHp, float mapRecovery) {
        return still ? (int) ((BASE_HP + skillHp) * mapRecovery) : 0;
    }

    /** MP per interval: base + Improved MP Recovery (magician: character level * skill level / 10, same source). */
    static int mp(int level, int mpRecoverySkillLevel) {
        return BASE_MP + level * mpRecoverySkillLevel / 10;
    }

    /** Body of HEAL_OVER_TIME as the server reads it: tick, flag, HP, MP (a full pool sends 0). */
    static OutPacket packet(int tick, int hp, int mp) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(tick);
        o.writeInt(0);
        o.writeShort(hp);
        o.writeShort(mp);
        return o;
    }
}
