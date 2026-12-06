package server.bot;

import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;

/** The client's natural HP / MP recovery (CWvsContext::TryRecovery): every 10 s it sends HEAL_OVER_TIME with the amounts, the server only validates and adds them. */
final class BotRegen {
    static final int INTERVAL_MS = 10_000;
    private static final int BASE_HP = 10;
    private static final int BASE_MP = 3;
    private static final int MASK_HP_MP = 0x1400;

    private BotRegen() {
    }

    /** HP per interval: 10 x the map's recovery rate (client adds no skill bonus). */
    static int hp(float mapRecovery) {
        return (int) (BASE_HP * mapRecovery);
    }

    static int mp() {
        return BASE_MP;
    }

    /** Body of HEAL_OVER_TIME as the server reads it: tick, stat mask (HP | MP), HP, MP. */
    static OutPacket packet(int tick, int hp, int mp) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(tick);
        o.writeInt(MASK_HP_MP);
        o.writeShort(hp);
        o.writeShort(mp);
        return o;
    }
}
