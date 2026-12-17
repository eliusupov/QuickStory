package server.bot;

import constants.skills.Bishop;
import constants.skills.Bowmaster;
import constants.skills.Brawler;
import constants.skills.Corsair;
import constants.skills.Evan;
import constants.skills.FPArchMage;
import constants.skills.Gunslinger;
import constants.skills.ILArchMage;
import constants.skills.Marksman;
import constants.skills.NightWalker;
import constants.skills.ThunderBreaker;
import constants.skills.WindArcher;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.packet.ByteBufOutPacket;
import net.packet.InPacket;
import net.packet.OutPacket;

import java.awt.Point;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** The bodies (no opcode) a real v84 client sends for attacks and damage taken, laid out as the server's own parsers read them. */
public final class BotPackets {
    /** One mob in an attack: oid, where it stands, ms until its damage shows, one damage value per line (0 = miss), the client's animation bytes. */
    public record Hit(int oid, Point pos, int delayMs, int[] damage, int hitAction, int foreAction, int frame, int stat) {
    }

    /** `option` is the client's flag byte (8 = Shadow Partner), `action` a BotTiming code, `fieldKey` the first byte (1 until the first map change after login, then 0). */
    public record Attack(int skill, int charge, int option, int action, boolean left, int speed, int fieldKey, List<Hit> hits) {
    }

    /**
     * The mob's foreAction byte, v84 client (0x98c722..0x98c738): facing << 7 | action id. Facing is the move packet's low bit, forced 1 for a noFlip
     * mob (0x679efc). The id is the raw move action >> 1 mapped by 0x67ac66: 1 -> 0, 2 -> 1, 3 -> 2, 6 -> 3, 16 -> 38, anything else -> 1.
     */
    public static int foreAction(int stance, boolean noFlip) {
        int id = switch (stance >> 1) {
            case 1 -> 0;
            case 2 -> 1;
            case 3 -> 2;
            case 6 -> 3;
            case 16 -> 38;
            default -> 1;
        };
        return (noFlip ? 1 : stance & 1) << 7 | id;
    }

    private BotPackets() {
    }

    public static OutPacket closeRange(Attack a) {
        return attack(a, false, false);
    }

    public static OutPacket ranged(Attack a) {
        return attack(a, true, false);
    }

    public static OutPacket magic(Attack a) {
        return attack(a, false, true);
    }

    public static InPacket in(OutPacket o) {
        return in(o.getBytes());
    }

    public static InPacket in(byte[] b) {
        return new ByteBufInPacket(Unpooled.wrappedBuffer(b));
    }

    private static boolean charged(int skill) {
        return skill == Evan.ICE_BREATH || skill == Evan.FIRE_BREATH || skill == FPArchMage.BIG_BANG || skill == ILArchMage.BIG_BANG
                || skill == Bishop.BIG_BANG || skill == Gunslinger.GRENADE || skill == Brawler.CORKSCREW_BLOW
                || skill == ThunderBreaker.CORKSCREW_BLOW || skill == NightWalker.POISON_BOMB;
    }

    private static boolean keyedRanged(int skill) {
        return skill == Bowmaster.HURRICANE || skill == Marksman.PIERCING_ARROW || skill == Corsair.RAPID_FIRE || skill == WindArcher.HURRICANE;
    }

    private static OutPacket attack(Attack a, boolean ranged, boolean magic) {
        int lines = a.hits().isEmpty() ? 1 : a.hits().get(0).damage().length;
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(a.fieldKey());
        o.writeLong(-1); // dr0, dr1: 0xFFFFFFFF in every real packet
        o.writeByte(a.hits().size() << 4 | lines);
        o.writeLong(-1); // dr2, dr3
        o.writeInt(a.skill());
        for (int i = 0; i < (magic ? 4 : 1); i++) {
            o.writeInt(ThreadLocalRandom.current().nextInt()); // randomDr and crc: random 32 bits each in the real packets, magic adds a second block
            o.writeInt(ThreadLocalRandom.current().nextInt());
        }
        if (charged(a.skill())) {
            o.writeInt(a.charge());
        }
        o.writeShort(0x181C); // bytes 30-31 of every real ranged head: 1C 18
        o.writeBytes(new byte[6]);
        o.writeByte(a.option());
        o.writeByte(a.action());
        int stance = a.left() ? 0x80 : 0;
        o.writeByte(stance); // high byte of the (left << 15 | action) short
        o.writeByte(0);
        o.writeByte(a.speed());
        if (ranged) {
            o.writeByte(0);
            o.writeByte(stance);
            o.writeBytes(new byte[7]);
            if (keyedRanged(a.skill())) {
                o.writeInt(a.charge());
            }
        } else {
            o.writeInt(0);
        }
        for (Hit h : a.hits()) {
            o.writeInt(h.oid());
            o.writeByte(h.hitAction());
            o.writeByte(h.foreAction());
            o.writeByte(h.frame());
            o.writeByte(h.stat());
            o.writePos(h.pos());
            o.writePos(h.pos());
            o.writeShort(h.delayMs());
            for (int d : h.damage()) {
                o.writeInt(d);
            }
            o.writeInt(0); // crc
        }
        return o;
    }

    /** ARAN_COMBO_COUNTER (0xA9): the v84 client sends it with no body (sender 0x99f346). */
    public static OutPacket aranCombo() {
        return new ByteBufOutPacket();
    }

    /** Mob contact: damage-from -1. */
    public static OutPacket touch(int damage, int mobId, int oid, boolean knockedLeft) {
        return hurt(-1, damage, mobId, oid, knockedLeft);
    }

    /** A mob's attack: `attackIndex` is its Mob.wz attack(N+1), so 0 is attack1. */
    public static OutPacket mobAttack(int attackIndex, int damage, int mobId, int oid, boolean knockedLeft) {
        return hurt(attackIndex, damage, mobId, oid, knockedLeft);
    }

    private static OutPacket hurt(int from, int damage, int mobId, int oid, boolean knockedLeft) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0); // tick
        o.writeByte(from);
        o.writeByte(0); // element
        o.writeInt(damage);
        o.writeInt(mobId);
        o.writeInt(oid);
        o.writeByte(knockedLeft ? 1 : 0);
        return o;
    }
}
