package server.bot.move;

import server.bot.physics.BotPhysics;

import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static server.bot.physics.BotPhysics.DOWN;
import static server.bot.physics.BotPhysics.JUMP;
import static server.bot.physics.BotPhysics.LEFT;
import static server.bot.physics.BotPhysics.RIGHT;
import static server.bot.physics.BotPhysics.UP;

/**
 * One bot's body: BotPhysics (the client's CVecCtrlUser) driven by held keys, plus the client's movement sending: one 30 ms
 * physics tick per step, a fragment whenever position or state changed, absolute fragments (command 0), stance byte = state
 * (+1 facing left). Fragments follow the owner's recorded v84 packets (logs/client-truth.log): the x/y "last" shorts carry the speed in px/s, a
 * fragment's duration is the time since the previous one, a fragment is cut when the stance or foothold changes or the velocity
 * moves, the foothold field is 0 in the air, a jump opens with a relative type 1 fragment (vx, -jump speed), a knockback with a type 2 one after the state he was in, a down-jump with a
 * type 14 then type 15 fragments (they carry the foothold left), and a stand is the alert stance for 5 s after a swing.
 * Packets go out every SEND_MS (the client's own: every 510 ms, 17 x 30 ms of key samples).
 */
public final class BotBody {
    private static final int MAX_CATCHUP_MS = 200;
    private static final int DOWN_TRIES = 8;
    public static final int ARRIVE = 8; // px from a takeoff point counted as there
    private static final int STILL = 15; // px/s counted as standing
    private static final int RUN_UP = 30;
    private static final int UNDER = 2; // px from a straight-up takeoff at a platform end counted as under the ledge
    private static final int LEAD = 4; // at a platform end waiting one more tick walks off: leave a little before the takeoff, at least the way one tick carries him
    private static final int FAST = 100; // px/s needed at a jump takeoff (walk is 125)
    private static final int AIR_DEADBAND = 4;
    private static final int ALERT_MS = 5000; // client-truth.log: stand turns 8/9 -> 4/5 5.0 - 5.5 s after the last attack
    private static final int KEY_MS = 120; // client-truth.log: airborne fragments come 120 ms apart or more
    private static final int VELOCITY_STEP = 2; // px/s: the client's own vx jitters 137 / 138
    /** The viewer (CMovePath 0x6a203f / 0x6a1aa0) only plays what is queued and stands still on an empty queue: 8 physics steps a packet, under half the client's own 17, leave room for QUEUE_MS. */
    public static final int SEND_MS = 8 * BotPhysics.TICK_MS;
    /** Held in the viewer's queue on arrival, so a late tick does not run it dry. It plays 10% fast from 500 x 1.1 = 550 ms queued; both ends count in 30 ms steps (the viewer's update, the body's physics), and a packet can come a step early. */
    public static final int QUEUE_MS = 550 - 3 * BotPhysics.TICK_MS;
    private static final int STRETCH_MS = SEND_MS * 15 / 510; // most a moving fragment is lengthened or shortened per packet

    public final BotPhysics phys;
    public boolean seated; // on a chair: the client draws the sit pose only from the movement stance (20 / 21), the chair packet alone leaves him standing on it
    private final List<int[]> frags = new ArrayList<>();
    private long clock, sentTick;
    public int sendGapMs; // fragments pile up until this long after the last packet (0 = every call)
    private long alertUntil, tickMs, emitMs, stepMs, playEnd, moveEnd;
    private int sentX, sentY;
    private boolean sentLeft; // the side of the last fragment sent, played to the viewers from turnAt
    private long turnAt;
    private int carry, lastX, lastY, lastFh, lastStance, lastVx, lastVy, jdFh, prevX, prevY, prevVx, prevVy, prevFh;
    private boolean backing;
    private int downTicks;

    public BotBody(BotPhysics.Field field, int x, int y, long now) {
        phys = new BotPhysics(field);
        phys.place(x, y);
        sentX = phys.xi();
        sentY = phys.yi();
        clock = now;
        lastFh = -1; // a real client sends a first fragment on entering a map: it is what gives the viewers his foothold, hence his draw layer
        lastStance = stance();
        sentLeft = !phys.facingRight();
    }

    /** He just swung: standing is the alert stance for a while. */
    public void alert(long now) {
        alertUntil = now + ALERT_MS;
    }

    public java.util.function.IntSupplier steer; // this tick's keys come from a hop: re-read per physics step
    static final int WALL_MS = 1500; // walking into a slope too steep to walk (Lith Harbor's box at x 2830) this long and he jumps it, as a player does
    private long wallMs;
    private int wallX = Integer.MIN_VALUE;
    private int bumpX = Integer.MIN_VALUE, runDir; // the slope he jumped at last; the side he takes a run to (0: none)
    private int run; // 0 backing up, 1 running, 2 jump pressed, 3 in the air
    private long runEnd;

    /** Runs the physics up to `now` with `keys` held. Returns the movement data of the fragments recorded, null when nothing changed. */
    public byte[] advance(long now, int keys) {
        stepMs = Math.max(0, Math.min(now - clock, MAX_CATCHUP_MS));
        carry += (int) stepMs;
        clock = now;
        int side = keys & (BotPhysics.LEFT | BotPhysics.RIGHT);
        boolean pushing = phys.onGround() && (side == BotPhysics.LEFT || side == BotPhysics.RIGHT) && (keys & BotPhysics.JUMP) == 0;
        boolean held = pushing && Math.abs(phys.xi() - wallX) <= 4; // the slope rocks him back and forth a few px
        wallMs = held ? wallMs + stepMs : 0;
        if (!held) {
            wallX = phys.xi();
        }
        if (wallMs >= WALL_MS) {
            wallMs = 0;
            if (Math.abs(phys.xi() - bumpX) <= RUN_UP) { // the jump on the spot put him back before it: he backs up and takes it at a run
                runDir = side == BotPhysics.RIGHT ? 1 : -1;
                run = 0;
                runEnd = now + WALL_MS;
            } else {
                keys |= BotPhysics.JUMP;
                bumpX = phys.xi();
            }
        }
        if (runDir != 0) {
            keys = runUp(now);
        }
        phys.step(0, keys); // a key press is an event in the client: one shorter than a 30 ms tick still counts
        boolean first = true;
        while (carry >= BotPhysics.TICK_MS) {
            carry -= BotPhysics.TICK_MS;
            phys.step(BotPhysics.TICK_MS, runDir != 0 ? runUp(now) : first || steer == null ? keys : steer.getAsInt()); // a late tick: a hop's keys follow the body each physics step, as a player's hands do
            first = false;
            record();
            dash();
            land();
        }
        steer = null;
        return sendGapMs == 0 ? flush() : tickMs - sentTick < sendGapMs ? null : send(clock);
    }

    /** Back from the slope, then at it, and the jump at its foot; the side held until he lands. */
    private int runUp(long now) {
        int key = side(runDir), gone = (bumpX - phys.xi()) * runDir;
        if (!phys.onGround()) {
            run = run == 2 ? 3 : run;
            return run == 0 ? 0 : key;
        }
        if (run == 3 || now >= runEnd) {
            runDir = 0;
            return key;
        }
        if (run == 0 && gone < RUN_UP && phys.floorAt(-runDir * ARRIVE)) {
            return side(-runDir);
        }
        run = Math.max(run, gone <= Math.max(LEAD, (int) Math.ceil(Math.abs(phys.hspeedPxPerSec()) * BotPhysics.TICK_MS / 1000)) ? 2 : 1);
        return run == 2 ? BotPhysics.JUMP | key : key;
    }

    private final java.util.ArrayDeque<int[]> dash = new java.util.ArrayDeque<>();

    /** An attack that moves him: {type, px per 30 ms, ms} one after the other, type 2 slowing by a fifth each time (0x98d846, 0x986447). */
    public void dash(int[]... steps) {
        dash.clear();
        for (int[] s : steps) {
            dash.add(s.clone());
        }
    }

    private void dash() {
        int[] s = dash.peek();
        if (s == null) {
            return;
        }
        s[2] -= BotPhysics.TICK_MS;
        if (s[2] <= 0) {
            dash.remove();
        }
        if (s[0] == 2) {
            s[1] = (int) (s[1] * 0.8);
        }
        if (s[1] == 0) {
            return;
        }
        if (!phys.nudge(s[1])) {
            dash.clear();
            return;
        }
        int st = stance(), fh = fhField();
        frags.add(new int[]{0, phys.xi(), phys.yi(), 0, 0, fh, st, (int) Math.min(tickMs - emitMs, Short.MAX_VALUE), 0});
        sync(st, fh, 0, 0);
    }

    /** The viewers see him face the way he does: their client draws an attack to the side their copy of his path is at, not the attack's own (0x9bffcc, 0x453c43). */
    public boolean turnShown() {
        return sendGapMs == 0 || turnSent() && turnAt <= clock;
    }

    private boolean turnSent() {
        return sentLeft != phys.facingRight();
    }

    /** The viewers have nothing left to play and do not know of his turn: sent now, they see it now. */
    public boolean turnDue() {
        return !turnSent() && playEnd <= clock;
    }

    /** The packet for everything recorded so far, sent now: a chair change must not overtake the movement the viewers have not been sent yet. */
    public byte[] flushNow() {
        return send(Math.max(clock, server.bot.BotClock.now())); // between two ticks: `clock` is still the last one's
    }

    /** A packet of `ms` sent outside this body (the chair's) joins the viewers' queue; returns when they start to play it. */
    public long queued(int ms) {
        long at = Math.max(playEnd, server.bot.BotClock.now());
        playEnd = at + ms;
        return at;
    }

    /** The client's packet: the fragments since the last one closed by one ending now, durations summing to the time since then. */
    private byte[] send(long now) {
        int over = (int) (sentTick - tickMs); // a late tick's packet spans more than the window
        sentTick = tickMs;
        int x = phys.xi(), y = phys.yi(), vx = (int) phys.hspeedPxPerSec(), vy = (int) phys.vspeedPxPerSec();
        if (tickMs > emitMs && (!frags.isEmpty() || vx != 0 || vy != 0 || x != lastX || y != lastY)) {
            int s = stance(), fh = fhField();
            frags.add(new int[]{jdFh != 0 ? 15 : 0, x, y, vx, vy, fh, s, (int) Math.min(tickMs - emitMs, Short.MAX_VALUE), jdFh});
            sync(s, fh, vx, vy);
        }
        for (int[] f : frags) {
            over += f[7];
        }
        for (int[] f : frags) {
            int cut = Math.max(0, Math.min(f[7], over));
            f[7] -= cut;
            over -= cut;
        }
        pad(now);
        return flush();
    }

    /** Holds the viewer's queue at QUEUE_MS on arrival: a wait in place grows as needed, a long moving fragment stretches or shrinks a little. */
    private void pad(long now) {
        int[] wait = null, longest = null;
        int sum = 0, x = sentX, y = sentY;
        for (int[] f : frags) {
            sum += f[7];
            if (f[0] == 0) {
                if (f[3] == 0 && f[4] == 0 && f[1] == x && f[2] == y && (wait == null || f[7] > wait[7])) {
                    wait = f;
                }
                x = f[1];
                y = f[2];
            }
            if (longest == null || f[7] > longest[7]) {
                longest = f;
            }
        }
        if (longest == null) {
            return;
        }
        int turn = -1;
        for (int i = 0; i < frags.size(); i++) {
            if ((frags.get(i)[6] & 1) == 1 != sentLeft) {
                sentLeft = !sentLeft;
                turn = i;
            }
        }
        int[] end = frags.get(frags.size() - 1);
        if (turn > 0 && end[0] == 0 && end[3] == 0 && end[4] == 0) { // he turned on the spot: any wait goes after the turn, and viewers with nothing left to play see it at once
            for (int[] f : frags.subList(0, turn)) {
                if (playEnd <= now && f[0] == 0 && f[3] == 0 && f[4] == 0) {
                    sum -= f[7];
                    f[7] = 0;
                }
            }
            wait = end;
        }
        int want = (int) (QUEUE_MS - Math.max(0, playEnd - now) - sum), extra = 0;
        if (wait != null && want > 0) {
            extra = want;
            wait[7] += extra;
        } else if (longest[7] > SEND_MS / 2) {
            extra = Math.max(-STRETCH_MS, Math.min(want, STRETCH_MS));
            longest[7] += extra;
        }
        long t = Math.max(playEnd, now);
        int px = sentX, py = sentY;
        for (int i = 0; i < frags.size(); i++) {
            int[] f = frags.get(i);
            turnAt = i == turn ? t : turnAt;
            t += f[7];
            if (f[0] != 0 || f[3] != 0 || f[4] != 0 || f[1] != px || f[2] != py) {
                moveEnd = t;
            }
            if (f[0] == 0) {
                px = f[1];
                py = f[2];
            }
        }
        sentX = x;
        sentY = y;
        playEnd = Math.max(playEnd, now) + sum + extra;
    }

    /** A body rebuilt on the same map: the viewers still play what the old one sent. */
    public void keepViewerQueue(BotBody old) {
        playEnd = old.playEnd;
        moveEnd = old.moveEnd;
        turnAt = old.turnAt;
        sentLeft = old.sentLeft;
    }

    /** The viewers have played every moving fragment sent so far: a chair shown now lands on a bot they see at rest. */
    public boolean viewersCaughtUp() {
        return moveEnd <= clock;
    }

    private byte[] flush() {
        if (frags.isEmpty()) {
            return null;
        }
        byte[] out = encode(frags);
        frags.clear();
        return out;
    }

    void teleport(int x, int y) {
        teleport(x, y, false);
    }

    /** `skill`: the Teleport skill, whose fragment (v84 0x995c92 adds type 4) comes before the absolute one at the landing. */
    void teleport(int x, int y, boolean skill) {
        jumpTo(x, y, skill ? 4 : -1);
    }

    /** Rush's dash (v84 0x9a80e4 adds type 9), then the absolute fragment where it ends. */
    public void rush(int x, int y) {
        jumpTo(x, y, 9);
    }

    private void jumpTo(int x, int y, int type) {
        seated = false;
        phys.place(x, y);
        backing = false;
        int s = stance(), fh = fhField(), vx = (int) phys.hspeedPxPerSec(), vy = (int) phys.vspeedPxPerSec();
        int since = (int) Math.min(tickMs - emitMs, Short.MAX_VALUE);
        if (type >= 0) {
            frags.add(new int[]{type, phys.xi(), phys.yi(), 0, 0, fh, s, since, 0});
            since = 0;
        }
        frags.add(new int[]{0, phys.xi(), phys.yi(), vx, vy, fh, s, since, 0});
        sync(s, fh, vx, vy);
    }

    private Point hopTo;

    /** A portal to a spot on the same map, as the owner's client records it: a type 4 fragment where he stands, and one physics step later a type 3 one at the spot, from where he falls. */
    void hop(int x, int y) {
        seated = false;
        toNow();
        int s = stance(), fh = fhField();
        frags.add(new int[]{4, phys.xi(), phys.yi(), 0, 0, fh, s, 0, 0});
        hopTo = new Point(x, y);
    }

    List<int[]> recorded() {
        return frags;
    }

    boolean hopping() {
        return hopTo != null;
    }

    private void land() {
        if (hopTo == null) {
            return;
        }
        toNow();
        int s = stance();
        phys.place(hopTo.x, hopTo.y);
        hopTo = null;
        frags.add(new int[]{3, phys.xi(), phys.yi(), 0, 0, 0, s, 0, 0});
        sync(stance(), 0, 0, 0); // the fall is one stretch from here
    }

    /** Closes the stretch recorded so far. */
    private void toNow() {
        int s = stance(), fh = fhField(), vx = (int) phys.hspeedPxPerSec(), vy = (int) phys.vspeedPxPerSec();
        if (tickMs > emitMs) {
            frags.add(new int[]{0, phys.xi(), phys.yi(), vx, vy, fh, s, (int) Math.min(tickMs - emitMs, Short.MAX_VALUE), 0});
        }
        sync(s, fh, vx, vy);
    }

    /** Flash Jump in the air (v84 0x9ab9d2): a relative type 6 fragment with the velocity he had, then the impulse (px/s). */
    void flashJump(int ivx, int ivy) {
        seated = false;
        int s = stance(), vx = (int) phys.hspeedPxPerSec(), vy = (int) phys.vspeedPxPerSec();
        frags.add(new int[]{6, vx, vy, 0, 0, 0, s, (int) Math.min(tickMs - emitMs, Short.MAX_VALUE), 0});
        phys.impulse(ivx, ivy);
        sync(s, fhField(), vx, vy);
    }

    /** In the air or on a rope / ladder: keys come from the manoeuvre in progress, not from a new plan. */
    public boolean busy() {
        return !phys.onGround() || phys.climbing();
    }

    /** Stance byte of the movement packet: state + 1 when facing left. */
    int stance() {
        int s = switch (phys.state()) {
            case BotPhysics.WALK -> 2;
            case BotPhysics.STAND -> seated ? 20 : clock < alertUntil ? 8 : 4;
            case BotPhysics.FALL -> 6;
            case BotPhysics.PRONE -> 10;
            case BotPhysics.SWIM -> 12;
            case BotPhysics.LADDER -> 14;
            case BotPhysics.ROPE -> 16;
            default -> 4;
        };
        return phys.facingRight() ? s : s + 1;
    }

    private int jumpCount;

    public int takeJumps() {
        int j = jumpCount;
        jumpCount = 0;
        return j;
    }

    private void record() {
        cut();
        prevX = phys.xi();
        prevY = phys.yi();
        prevVx = (int) phys.hspeedPxPerSec();
        prevVy = (int) phys.vspeedPxPerSec();
        prevFh = fhField();
    }

    private void cut() {
        tickMs += BotPhysics.TICK_MS;
        int x = phys.xi(), y = phys.yi(), s = stance(), fh = fhField();
        int vx = (int) phys.hspeedPxPerSec(), vy = (int) phys.vspeedPxPerSec();
        int jump = phys.takeJump();
        if (jump != 0) {
            jumpCount++;
            if (tickMs > emitMs) { // the relative fragment has no duration: the time before the jump is the old state's
                frags.add(new int[]{0, prevX, prevY, prevVx, prevVy, prevFh, lastStance, (int) Math.min(tickMs - emitMs, Short.MAX_VALUE), 0});
            }
            frags.add(new int[]{1, vx, jump, 0, 0, 0, s, 0, 0});
            sync(s, fh, vx, vy);
            return;
        }
        if (phys.takeDownJump() && jdFh == 0) {
            jdFh = lastFh;
            frags.add(new int[]{14, 0, 0, vx, vy, jdFh, lastStance, 0, 0});
            frags.add(new int[]{15, x, y, vx, vy, jdFh, lastStance, 0, jdFh});
        }
        boolean air = !phys.onGround() && !phys.climbing();
        long since = tickMs - emitMs;
        boolean moved = Math.abs(vx - lastVx) >= VELOCITY_STEP || air && Math.abs(vy - lastVy) >= VELOCITY_STEP;
        boolean due = s != lastStance || fh != lastFh || (air || phys.climbing() ? since >= KEY_MS : since >= BotPhysics.TICK_MS) && moved
                || phys.climbing() && since >= KEY_MS && (vy != 0 || vx != 0);
        if (!due) {
            return;
        }
        if (s != lastStance && jdFh == 0 && since > BotPhysics.TICK_MS) { // the time before the change belongs to the old stance: a walk fragment spans a walk, a stand one a stand
            frags.add(new int[]{0, prevX, prevY, prevVx, prevVy, prevFh, lastStance, (int) Math.min(since - BotPhysics.TICK_MS, Short.MAX_VALUE), 0});
            since = BotPhysics.TICK_MS;
        }
        frags.add(new int[]{jdFh != 0 ? 15 : 0, x, y, vx, vy, fh, s, (int) Math.min(since, Short.MAX_VALUE), jdFh});
        if (jdFh != 0 && phys.onGround()) {
            jdFh = 0;
        }
        sync(s, fh, vx, vy);
    }

    /** SetDamaged's knockback as the client sends it: the state he was in (type 0, duration since the last fragment), then a type 2 fragment (v84 0x53b018) with the velocity after the impulse. */
    public boolean knocked(double vxPxS, double vyPxS) {
        int x = phys.xi(), y = phys.yi(), s0 = stance(), fh0 = fhField(), vx0 = (int) phys.hspeedPxPerSec(), vy0 = (int) phys.vspeedPxPerSec();
        long since = tickMs - emitMs;
        if (!phys.knockback(vxPxS, vyPxS)) {
            return false;
        }
        int s = stance(), vx = (int) Math.round(phys.hspeedPxPerSec()), vy = (int) Math.round(phys.vspeedPxPerSec());
        frags.add(new int[]{0, x, y, vx0, vy0, fh0, s0, (int) Math.min(since, Short.MAX_VALUE), 0});
        frags.add(new int[]{2, vx, vy, 0, 0, 0, s, 0, 0});
        sync(s, 0, vx, vy);
        return true;
    }

    private void sync(int s, int fh, int vx, int vy) {
        lastX = phys.xi();
        lastY = phys.yi();
        lastStance = s;
        lastFh = fh;
        lastVx = vx;
        lastVy = vy;
        emitMs = tickMs;
    }

    /** Foothold field of a fragment, as the client's CMovePath::AddNewElem (v84 0x6a1859) writes it: the foothold's id on the ground, minus the ladder's serial (the Map.wz ladderRope child name) on a rope / ladder, else 0. */
    private int fhField() {
        return phys.climbing() ? -phys.ladderSn() : phys.onGround() ? phys.foothold() : 0;
    }

    /** Count byte, then the fragments: type 0 / 15 absolute (x, y, vx, vy, foothold, [foothold left,] stance, duration), type 1 / 2 / 6 relative (vx, vy, stance, duration), type 3 / 4 / 7 / 8 / 9 / 11 (x, y, foothold, stance, duration), type 14 (vx, vy, foothold, stance, duration). */
    public static byte[] encode(List<int[]> frags) {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(frags.size());
        for (int[] f : frags) {
            o.writeByte(f[0]);
            switch (f[0]) {
                case 1, 2, 6 -> {
                    o.writeShort(f[1]);
                    o.writeShort(f[2]);
                }
                case 3, 4, 7, 8, 9, 11 -> {
                    o.writeShort(f[1]);
                    o.writeShort(f[2]);
                    o.writeShort(f[5]);
                }
                case 14 -> {
                    o.writeShort(f[3]);
                    o.writeShort(f[4]);
                    o.writeShort(f[5]);
                }
                default -> {
                    o.writeShort(f[1]);
                    o.writeShort(f[2]);
                    o.writeShort(f[3]);
                    o.writeShort(f[4]);
                    o.writeShort(f[5]);
                    if (f[0] == 15) {
                        o.writeShort(f[8]);
                    }
                }
            }
            o.writeByte(f[6]);
            o.writeShort(f[7]);
        }
        return o.getBytes();
    }

    /** The chain rope at x, the next one first: two ropes of one chain may share an x. */
    private int viaAt(int[] via, int x) {
        for (int s = viaSeg + 1; s < via.length / 4; s++) {
            if (via[4 * s] == x) {
                return s;
            }
        }
        return viaSeg >= 0 && via[4 * viaSeg] == x ? viaSeg : -1;
    }

    private static int side(int d) {
        return d < 0 ? LEFT : d > 0 ? RIGHT : 0;
    }

    private int viaSeg = -1; // the rope of a catch chain he last caught (index in via / 4), -1: none yet
    private boolean viaUp, roped; // roped: has hung on a rope since he left the floor

    /** Keys to hold this tick to cross `e`, from the platform `from` (may be null) he stands on, to `onto` (may be null); air steering is only what physics allows. */
    int keys(BotNav.Edge e, BotNav.Plat from, BotNav.Plat onto) {
        int x = phys.xi(), y = phys.yi();
        int[] via = e.via();
        roped = phys.climbing() || roped && !phys.onGround();
        int air = e.kind() == BotNav.Kind.PORTAL ? e.x() : e.grabX() != BotNav.Edge.NO_GRAB && !roped ? e.grabX() : e.landX(); // before the rope that stands off the floor's end he steers to it
        int seg = via != null && phys.climbing() ? viaAt(via, x) : -1;
        if (seg >= 0) { // caught a rope of the chain: on to its way off, a hop to the next rope or off at the end
            if (seg != viaSeg) {
                viaSeg = seg;
                viaUp = via[4 * seg + 1] < y;
            }
            int s = 4 * seg;
            if (via[s + 2] != 0) {
                return (viaUp ? y <= via[s + 1] || phys.atTop() : y >= via[s + 1]) ? JUMP | (via[s + 2] < 0 ? LEFT : RIGHT) : viaUp ? UP : DOWN;
            }
            return viaUp && phys.heldAtTop() ? JUMP | phys.hopSide() : viaUp ? UP : DOWN;
        }
        if (phys.onGround() || phys.climbing()) {
            viaSeg = -1;
        }
        if (via != null && !phys.onGround() && !phys.climbing()) { // UP held in the air catches the next rope as he falls past it
            boolean last = viaSeg == via.length / 4 - 1;
            int to = viaSeg < 0 ? air : via[4 * viaSeg + 3];
            int steer = Math.abs(to - x) > AIR_DEADBAND ? side(to - x) : 0;
            return (last ? 0 : UP) | steer;
        }
        if (phys.climbing()) {
            // judged from where the hop started: near the top y passes toY before he is off the rope, and UP must stay held to step off
            boolean up = e.toY() < (from != null ? from.y() : y);
            if (e.hop() != 0) { // off sideways at the floor's height (a rope's top holds him, so there too)
                return (up ? y <= e.toY() || phys.atTop() : y >= e.toY()) ? JUMP | (e.hop() < 0 ? LEFT : RIGHT) : up ? UP : DOWN;
            }
            return up && phys.heldAtTop() ? JUMP | phys.hopSide() : up ? UP : DOWN;
        }
        if (!phys.onGround()) {
            int ropeX = e.grabX() != BotNav.Edge.NO_GRAB ? e.grabX() : e.x();
            boolean own = e.via() != null || Math.abs(x - ropeX) <= Math.abs(phys.hspeedPxPerSec()) * MAX_CATCHUP_MS / 1000 + BotNavGraph.GRAB_X; // off his rope's top he lets go of UP: held, it catches the next rope he falls past
            boolean grab = (e.kind() == BotNav.Kind.ROPE || e.kind() == BotNav.Kind.LADDER) && own && (e.toY() < y || from != null && e.toY() >= from.y() && e.grabY() != Integer.MAX_VALUE) && y <= e.grabY(); // the client grabs a rope in mid-air when UP is held beside it
            return (grab ? UP : 0) | airSteer(air - x, e.kind() == BotNav.Kind.JUMP ? onto : null);
        }
        int d = e.x() - x;
        boolean still = Math.abs(phys.hspeedPxPerSec()) < STILL;
        switch (e.kind()) {
            case JUMP -> {
                return jumpKeys(e.x(), e.landX(), from, onto, x, d, still);
            }
            case DROP -> {
                if (e.landX() != e.x()) { // walk off the end
                    return side(e.landX() - x);
                }
                if (Math.abs(d) > ARRIVE) {
                    return approach(d);
                }
                if (Math.abs(phys.hspeedPxPerSec()) > 1) { // he must be at rest: a drift of a few px/s carries him off a narrow floor below
                    downTicks = 0;
                    return 0;
                }
                if (++downTicks > DOWN_TRIES) { // the engine refuses a down-jump on some columns: shift a hair and try again
                    downTicks = 0;
                    return d == 0 ? RIGHT : side(d);
                }
                return phys.state() == BotPhysics.PRONE && (downTicks & 1) == 0 ? DOWN | JUMP : DOWN; // JUMP must be pressed anew each try
            }
            case PORTAL -> { // Bot presses up once he stands on it
                return Math.abs(d) > ARRIVE ? approach(d) : 0;
            }
            default -> { // rope, ladder
                if (e.grabX() != BotNav.Edge.NO_GRAB) {
                    int take = ropeTake(e.x(), e.grabX(), from);
                    return jumpKeys(take, e.grabX(), from, null, x, take - x, still);
                }
                if (Math.abs(d) > ARRIVE) {
                    return approach(d);
                }
                if (!still) {
                    return 0;
                }
                if (e.toY() < y || e.grabY() != Integer.MAX_VALUE) {
                    return UP | JUMP;
                }
                if (d != 0 && ++downTicks > DOWN_TRIES) { // DOWN grabs a rope's top only from at or above it: on a slope a step off its x can stand just under it
                    downTicks = 0;
                    return side(d);
                }
                return DOWN;
            }
        }
    }

    /** The client catches a rope in the air only falling: a running jump from where his own speed and jump (VecCtrlJump.justJump) top out just before it; only when the graph's takeoff would carry him past it still rising. */
    private int ropeTake(int takeX, int ropeX, BotNav.Plat from) {
        int dir = Integer.signum(ropeX - takeX);
        double apex = BotPhysics.WALK_PX_S * Math.min(phys.speedStat(), 140) / 100 * BotPhysics.JUMP_PX_S * Math.max(80, Math.min(123, phys.jumpStat())) / 100 / BotPhysics.GRAVITY_PX_S2;
        if (dir == 0 || from == null || (ropeX - takeX) * dir >= apex) {
            return takeX;
        }
        int t = ropeX - dir * (int) (apex * 1.5); // he crosses it halfway down his fall: a takeoff a tick late or early still catches it
        t = Math.max(from.x1() + ARRIVE, Math.min(from.x2() - ARRIVE, t)); // a short floor: as far back as it goes, while he still tops out before the rope
        return (ropeX - t) * dir > apex ? t : takeX;
    }

    /** In the air: toward the landing; the key against his drift (the client's air brake, CalcFloat) only while his flight would carry him off the far end of the floor he lands on. */
    private int airSteer(int d, BotNav.Plat to) {
        int steer = Math.abs(d) > AIR_DEADBAND ? side(d) : 0;
        double vx = phys.hspeedPxPerSec(), vy = phys.vspeedPxPerSec();
        if (to == null) {
            return steer; // off a rope or a drop: he steers onto the landing spot, against his drift too
        }
        if (vx == 0 || phys.yi() >= to.y()) {
            return vx * d < 0 ? 0 : steer;
        }
        double g = BotPhysics.GRAVITY_PX_S2, t = (-vy + Math.sqrt(vy * vy + 2 * g * (to.y() - phys.y()))) / g; // time left until he falls to its height
        double land = phys.x() + vx * t;
        double slide = Math.min(vx * vx / (2 * phys.brakePxS2()) + AIR_DEADBAND, (to.x2() - to.x1()) / 2.0); // he stops a little past where he lands
        double far = vx > 0 ? to.x2() - slide : to.x1() + slide;
        if (vx > 0 ? land > far : land < far) {
            return side(vx > 0 ? -1 : 1);
        }
        return vx * d < 0 ? 0 : steer; // the opposite key turns him in mid-air: short of the far end a player just lets go
    }

    /** Walk toward a spot, letting go early enough that friction brings him to rest on it. */
    public int approach(int d) {
        double v = phys.hspeedPxPerSec();
        return v * d > 0 && v * v / (2 * phys.brakePxS2()) >= Math.abs(d) - ARRIVE ? 0 : side(d);
    }

    /** Run up from behind the takeoff so he leaves it at walking speed, which is what the platform graph assumed. */
    private int jumpKeys(int takeX, int landX, BotNav.Plat from, BotNav.Plat onto, int x, int d, boolean still) {
        int dir = Integer.signum(landX - takeX);
        if (dir == 0) {
            if (Math.abs(d) > ARRIVE) {
                return approach(d);
            }
            boolean atEnd = from != null && Math.min(takeX - from.x1(), from.x2() - takeX) <= ARRIVE;
            if (atEnd && still && Math.abs(d) > UNDER) { // a ledge beside the end is only a few px wide: go all the way under it
                return side(d);
            }
            return still ? JUMP : 0;
        }
        int start = takeX - dir * RUN_UP;
        if (from != null) {
            start = Math.max(from.x1() + ARRIVE, Math.min(from.x2() - ARRIVE, start));
        }
        int rel = (x - takeX) * dir;
        if (backing && rel > (start - takeX) * dir + ARRIVE) {
            return approach(start - x);
        }
        backing = false;
        boolean atEnd = from != null && (dir > 0 ? from.x2() - takeX : takeX - from.x1()) <= ARRIVE;
        if (rel < -(atEnd ? Math.max(LEAD, (int) Math.ceil(Math.abs(phys.hspeedPxPerSec()) * stepMs / 1000)) : 0)) { // the jump starts at his current x: leave late rather than early
            return side(dir);
        }
        if (phys.hspeedPxPerSec() * dir >= FAST && rel <= 3 * ARRIVE) {
            return JUMP | side(dir);
        }
        if (still && rel >= 0 && from != null && (dir < 0 ? x <= from.x1() + 2 : x >= from.x2() - 2)) {
            return JUMP | side(dir); // a wall at the takeoff stops the run: jump off it and steer over in the air
        }
        if (rel <= (start - takeX) * dir + ARRIVE) { // the ledge ends behind the takeoff: no room to back into, he runs up from here
            return side(dir);
        }
        if (onto != null && rel >= 0 && phys.hspeedPxPerSec() * dir > STILL && lands(onto)) { // a bump or a short run-up slowed him: a jump that still lands beats backing up for another run
            return JUMP | side(dir);
        }
        backing = true;
        return side(-dir);
    }

    /** A jump from here at his speed comes down on `to`, clear of its ends. */
    private boolean lands(BotNav.Plat to) {
        double up = BotPhysics.JUMP_PX_S * Math.max(80, Math.min(123, phys.jumpStat())) / 100, g = BotPhysics.GRAVITY_PX_S2, left = up * up + 2 * g * (to.y() - phys.y());
        double land = left <= 0 ? Double.NaN : phys.x() + phys.hspeedPxPerSec() * (up + Math.sqrt(left)) / g;
        return land >= to.x1() + ARRIVE && land <= to.x2() - ARRIVE;
    }
}
