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

/** The bodies (no opcode) a real v84 client sends for attacks and damage taken, laid out as the server's own parsers read them. */
final class BotPackets {
    /** One mob in an attack: oid, where it stands, ms until its damage shows, one damage value per line (0 = miss). */
    record Hit(int oid, Point pos, int delayMs, int[] damage, int hitAction, int foreAction) {
    }

    /** `option` is the client's flag byte (8 = Shadow Partner), `action` a BotTiming code. */
    record Attack(int skill, int charge, int option, int action, boolean left, int speed, List<Hit> hits) {
    }

    private BotPackets() {
    }

    static OutPacket closeRange(Attack a) {
        return attack(a, false, false);
    }

    static OutPacket ranged(Attack a) {
        return attack(a, true, false);
    }

    static OutPacket magic(Attack a) {
        return attack(a, false, true);
    }

    static InPacket in(OutPacket o) {
        return new ByteBufInPacket(Unpooled.wrappedBuffer(o.getBytes()));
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
        o.writeByte(0);
        o.writeLong(0); // dr0, dr1
        o.writeByte(a.hits().size() << 4 | lines);
        o.writeLong(0); // dr2, dr3
        o.writeInt(a.skill());
        for (int i = 0; i < (magic ? 4 : 1); i++) {
            o.writeLong(0); // randomDr + crc32, magic adds the second block
        }
        if (charged(a.skill())) {
            o.writeInt(a.charge());
        }
        o.writeLong(0);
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
            o.writeShort(0); // animation frame, stat index: the server ignores both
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

    /** Mob contact: damage-from -1. */
    static OutPacket touch(int damage, int mobId, int oid, boolean fromLeft) {
        return hurt(-1, damage, mobId, oid, fromLeft);
    }

    /** A mob's attack: `attackIndex` is its Mob.wz attack(N+1), so 0 is attack1. */
    static OutPacket mobAttack(int attackIndex, int damage, int mobId, int oid, boolean fromLeft) {
        return hurt(attackIndex, damage, mobId, oid, fromLeft);
    }

    private static OutPacket hurt(int from, int damage, int mobId, int oid, boolean fromLeft) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0); // tick
        o.writeByte(from);
        o.writeByte(0); // element
        o.writeInt(damage);
        o.writeInt(mobId);
        o.writeInt(oid);
        o.writeByte(fromLeft ? 1 : 0);
        return o;
    }
}
