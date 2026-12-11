package server.bot.fight;

import net.packet.ByteBufOutPacket;
import client.SkillFactory;
import net.packet.OutPacket;
import server.StatEffect;

import java.util.function.IntUnaryOperator;

/** The client's natural HP / MP recovery (CWvsContext::TryRecovery): every 10 s (HP 5 s with Improved HP Recovery) it sends HEAL_OVER_TIME with the amounts, the server only validates and adds them. */
final class BotRegen {
    static final int INTERVAL_MS = 10_000;
    private static final int BASE_HP = 10;
    private static final int BASE_MP = 3;
    private static final int IMPROVED_HP_REC = 1000000;
    private static final int IMPROVED_MP_REC = 2000000;
    private static final int ASSASSIN_ENDURE = 4100002;
    private static final int CRUSADER_MP = 1110000;
    private static final int DAWN_WARRIOR_MP = 11100000;
    private static final int WHITE_KNIGHT_MP = 1210000;
    private static final int BANDIT_ENDURE = 4200001;
    private static final int MASK_HP_MP = 0x1400;

    private BotRegen() {
    }

    /** HP timer: Improved HP Recovery (v84 client, see bot-client-formulas.md E) halves it. */
    static int hpInterval(IntUnaryOperator skillLevel) {
        return skillLevel.applyAsInt(IMPROVED_HP_REC) > 0 ? INTERVAL_MS / 2 : INTERVAL_MS;
    }

    /** The HP timer ran out: the skill is read only once it can matter (the interval is never under half of INTERVAL_MS). */
    static boolean hpDue(long ms, IntUnaryOperator skillLevel) {
        return ms >= INTERVAL_MS / 2 && ms >= hpInterval(skillLevel);
    }

    /** Skill bonus to HP per tick: "hp" of Improved HP Recovery and the two Endures at the learned level (v84 client, E). */
    static int hpBonus(IntUnaryOperator skillLevel) {
        return perLevel(skillLevel, true);
    }

    /** Skill bonus to MP per tick: Improving MP Recovery = level x 0.1 x character level, plus "mp" of the Endures and the warrior MP skills 1110000 / 11100000 / 1210000 (v84 client, E). ponytail: Endure mp property is the doc's best reading. */
    static int mpBonus(IntUnaryOperator skillLevel, int charLevel) {
        return (int) (skillLevel.applyAsInt(IMPROVED_MP_REC) * 0.1 * charLevel) + perLevel(skillLevel, false);
    }

    private static int perLevel(IntUnaryOperator skillLevel, boolean hp) {
        int sum = 0;
        for (int id : hp ? new int[]{IMPROVED_HP_REC, ASSASSIN_ENDURE, BANDIT_ENDURE} : new int[]{ASSASSIN_ENDURE, BANDIT_ENDURE}) {
            int lvl = skillLevel.applyAsInt(id);
            if (lvl > 0) {
                StatEffect e = SkillFactory.getSkill(id).getEffect(lvl);
                sum += hp ? e.getHp() : e.getMp();
            }
        }
        return sum;
    }

    /** HP per tick: (10 + skill bonus) x the map's recovery rate (v84 client, E). On the Relaxer the chair's own recoveryHP replaces it (BotChair.recovery, Item.wz; the client's chair path is not pinned beyond that). */
    static int hp(int bonus, float mapRecovery) {
        return (int) ((BASE_HP + bonus) * mapRecovery);
    }

    static int mp(int bonus, float mapRecovery) {
        return (int) ((BASE_MP + bonus) * mapRecovery);
    }

    /** Body of HEAL_OVER_TIME as the real client sends it (13 bytes, owner truth): tick, stat mask (HP | MP), HP, MP, flag byte 0. */
    static OutPacket packet(int tick, int hp, int mp) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(tick);
        o.writeInt(MASK_HP_MP);
        o.writeShort(hp);
        o.writeShort(mp);
        o.writeByte(0);
        return o;
    }
}
