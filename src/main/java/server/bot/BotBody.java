package server.bot;

import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;

import java.util.ArrayList;
import java.util.List;

import static server.bot.BotPhysics.DOWN;
import static server.bot.BotPhysics.JUMP;
import static server.bot.BotPhysics.LEFT;
import static server.bot.BotPhysics.RIGHT;
import static server.bot.BotPhysics.UP;

/**
 * One bot's body: BotPhysics driven by held keys, plus the client's movement sending. Ported from HeavenClient
 * (github.com/ryantpayton/HeavenClient, AGPL-3.0): Character/Player.cpp (update: a fragment whenever position or state changed,
 * per 8 ms tick), Gameplay/Movement.h, Net/Packets/MovementPacket.h + GameplayPackets.h (MovePlayerPacket: absolute fragment,
 * command 0), Character/Char.h (state -> stance byte, +1 facing left), Gameplay/Stage.cpp (check_portals, intra-map respawn).
 * Differences: the batch of fragments recorded since the last tick goes in one packet, the x/y "last" shorts carry the speed in
 * px/s (what AbstractMovementPacketHandler names them), and each fragment lasts one 8 ms tick.
 */
final class BotBody {
    private static final int MAX_CATCHUP_MS = 200;
    static final int ARRIVE = 8; // px from a takeoff point counted as there
    private static final int STILL = 15; // px/s counted as standing
    private static final int RUN_UP = 30;
    private static final int FAST = 100; // px/s needed at a jump takeoff (walk is 125)
    private static final int AIR_DEADBAND = 4;

    final BotPhysics phys;
    private final List<int[]> frags = new ArrayList<>();
    private long clock, sentAt;
    int sendGapMs; // fragments pile up until this long after the last packet (0 = every call)
    private int carry, lastX, lastY, lastStance;
    private boolean backing;

    BotBody(BotPhysics.Field field, int x, int y, long now) {
        phys = new BotPhysics(field);
        phys.place(x, y);
        clock = now;
        lastX = phys.xi();
        lastY = phys.yi();
        lastStance = stance();
    }

    /** Runs the physics up to `now` with `keys` held. Returns the movement data of the fragments recorded, null when nothing changed. */
    byte[] advance(long now, int keys) {
        carry += (int) Math.max(0, Math.min(now - clock, MAX_CATCHUP_MS));
        clock = now;
        while (carry >= BotPhysics.TICK_MS) {
            carry -= BotPhysics.TICK_MS;
            phys.step(BotPhysics.TICK_MS, keys);
            record();
        }
        if (frags.isEmpty() || now - sentAt < sendGapMs) {
            return null;
        }
        sentAt = now;
        byte[] out = encode(frags);
        frags.clear();
        return out;
    }

    /** Intra-map portal: the client just puts the player at the target. */
    void teleport(int x, int y) {
        phys.place(x, y);
        backing = false;
        record();
    }

    /** In the air or on a rope / ladder: keys come from the manoeuvre in progress, not from a new plan. */
    boolean busy() {
        return !phys.onGround() || phys.climbing();
    }

    /** Stance byte of the movement packet: state + 1 when facing left. */
    int stance() {
        int s = switch (phys.state()) {
            case BotPhysics.WALK -> 2;
            case BotPhysics.FALL -> 6;
            case BotPhysics.PRONE -> 10;
            case BotPhysics.SWIM -> 12;
            case BotPhysics.LADDER -> 14;
            case BotPhysics.ROPE -> 16;
            default -> 4;
        };
        return phys.facingRight() ? s : s + 1;
    }

    private void record() {
        int x = phys.xi(), y = phys.yi(), s = stance();
        if (x != lastX || y != lastY || s != lastStance) {
            frags.add(new int[]{x, y, (int) phys.hspeedPxPerSec(), (int) phys.vspeedPxPerSec(), fhField(), s, BotPhysics.TICK_MS});
            lastX = x;
            lastY = y;
            lastStance = s;
        }
    }

    /** Foothold field of a fragment: the foothold's id, or minus the ladder's serial on a rope / ladder (client CMovePath::AddNewElem), which is how other clients pick the layer to draw him on. */
    private int fhField() {
        return phys.climbing() ? -phys.ladderSn() : phys.foothold();
    }

    /** Count byte, then absolute fragments: command 0, x, y, vx, vy, foothold, stance, duration. */
    static byte[] encode(List<int[]> frags) {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(frags.size());
        for (int[] f : frags) {
            o.writeByte(0);
            o.writeShort(f[0]);
            o.writeShort(f[1]);
            o.writeShort(f[2]);
            o.writeShort(f[3]);
            o.writeShort(f[4]);
            o.writeByte(f[5]);
            o.writeShort(f[6]);
        }
        return o.getBytes();
    }

    private static int side(int d) {
        return d < 0 ? LEFT : d > 0 ? RIGHT : 0;
    }

    /** Keys to hold this tick to cross `e`, from the platform `from` (may be null) he stands on; air steering is only what physics allows. */
    int keys(BotNav.Edge e, BotNav.Plat from) {
        int x = phys.xi(), y = phys.yi();
        if (phys.climbing()) {
            // judged from where the hop started: near the top y passes toY before he is off the rope, and UP must stay held to step off
            return e.toY() < (from != null ? from.y() : y) ? UP : DOWN;
        }
        if (!phys.onGround()) {
            boolean grab = (e.kind() == BotNav.Kind.ROPE || e.kind() == BotNav.Kind.LADDER) && e.toY() < y; // the client grabs a rope in mid-air when UP is held beside it
            return (grab ? UP : 0) | (Math.abs(e.landX() - x) > AIR_DEADBAND ? side(e.landX() - x) : 0);
        }
        int d = e.x() - x;
        boolean still = Math.abs(phys.hspeedPxPerSec()) < STILL;
        switch (e.kind()) {
            case JUMP -> {
                return jumpKeys(e, from, x, d, still);
            }
            case DROP -> {
                if (e.landX() != e.x()) { // walk off the end
                    return side(e.landX() - x);
                }
                if (Math.abs(d) > ARRIVE) {
                    return side(d);
                }
                return !still ? 0 : phys.state() == BotPhysics.PRONE ? DOWN | JUMP : DOWN;
            }
            default -> { // rope, ladder, portal
                if (Math.abs(d) > ARRIVE) {
                    return side(d);
                }
                if (!still) {
                    return 0;
                }
                return e.kind() == BotNav.Kind.PORTAL ? UP : e.toY() < y ? UP | JUMP : DOWN;
            }
        }
    }

    /** Run up from behind the takeoff so he leaves it at walking speed, which is what the platform graph assumed. */
    private int jumpKeys(BotNav.Edge e, BotNav.Plat from, int x, int d, boolean still) {
        int dir = Integer.signum(e.landX() - e.x());
        if (dir == 0) {
            return Math.abs(d) > ARRIVE ? side(d) : still ? JUMP : 0;
        }
        int start = e.x() - dir * RUN_UP;
        if (from != null) {
            start = Math.max(from.x1() + ARRIVE, Math.min(from.x2() - ARRIVE, start));
        }
        int rel = (x - e.x()) * dir;
        if (backing && rel > (start - e.x()) * dir) {
            return side(-dir);
        }
        backing = false;
        if (rel < 0) {
            return side(dir);
        }
        if (phys.hspeedPxPerSec() * dir >= FAST && rel <= 3 * ARRIVE) {
            return JUMP | side(dir);
        }
        backing = true;
        return side(-dir);
    }
}
