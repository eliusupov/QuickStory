package server.bot.move;

import client.Character;
import net.server.channel.handlers.MoveDragonHandler;
import server.bot.BotActs;
import server.bot.BotPackets;
import server.maps.Dragon;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/**
 * Mir follows his owner as the v84 client's CVecCtrlDragon does (UpdateActive 0x9feb29, action 0x50753a, CMovePath::Add 0x6a1859, packet 0x9ff057 opcode 0xBA):
 * one 30 ms step at a time, x trails the owner within 5 px at most 7 px a step, y chases the owner once it is 30 px off for 5 steps (100 px at once), snapping
 * to him when he is 360 px / 200 px away; stance 2 / 3 moving, 4 / 5 standing, changed after 5 steps of the same direction; equal fragments merge.
 * A snap adds a type 4 fragment (the client's 0x53b018(4), duration 0) at the owner. The client flushes once 500 ms are queued (CMovePath 0x6a1502, the flag is set for owner type 8 at
 * 0x9f86ed..0x9f8730), a standing dragon too; a bot's sends nothing while he stands, the viewers draw the same. He runs on every tick of the bot, walking or not.
 * Not in any recording (client-truth.log holds no MOVE_DRAGON); every rule is the v84 image's (docs bot-client-formulas.md section M).
 */
public final class BotDragon {
    static final int STEP_MS = 30, MAX_STEPS = 17, SEND_MS = MAX_STEPS * STEP_MS; // the first step count whose queued time reaches 500 ms
    static final int OFF = 5, REACH = 7; // CVecCtrlDragon +0x258 and the step cap
    static final int SNAP_X = 360, SNAP_Y = 200, NEAR_Y = 100, ENGAGE_Y = 30, ENGAGE_STEPS = 5, STANCE_STEPS = 5;
    private static final MoveDragonHandler MOVE = new MoveDragonHandler();

    static final int LEAD_MS = BotBody.QUEUE_MS + BotBody.SEND_MS - SEND_MS; // the viewers see the bot this much later than a packet of the dragon's: he waits it out before he sets off, or he would run ahead of him

    private int mode, count, vy, dir, dirSteps, stance = 4;
    private Dragon mir;
    private Point sent; // where the server has him
    private Point owner; // where the owner was at the last call
    private int x, y, queued;
    private long last, playEnd;
    private final List<int[]> frags = new ArrayList<>();

    /** Steps the dragon along the owner's way since the last call, one step per 30 ms, and sends the path once 500 ms are queued or he stands again. */
    public void follow(Character c, Point at, long now) {
        Dragon d = c.getDragon();
        if (d == null) {
            mir = null;
            return;
        }
        if (d != mir || !d.getPosition().equals(sent)) { // a new dragon, or put elsewhere by a map change
            mir = d;
            x = d.getPosition().x;
            y = d.getPosition().y;
            sent = new Point(d.getPosition());
            stance = d.getStance();
            mode = count = vy = queued = 0;
            frags.clear();
            owner = at;
            last = now;
        }
        int steps = (int) Math.min(MAX_STEPS, (now - last) / STEP_MS);
        if (steps <= 0) {
            return;
        }
        last = now - last > SEND_MS ? now : last + (long) steps * STEP_MS;
        Point from = owner;
        owner = new Point(at);
        for (int i = 1; i <= steps; i++) {
            boolean moved = run(new Point(from.x + (at.x - from.x) * i / steps, from.y + (at.y - from.y) * i / steps));
            if (queued >= SEND_MS || !moved && queued > 0) {
                send(c, now);
            }
        }
    }

    private void send(Character c, long now) {
        if (playEnd <= now) {
            frags.add(0, new int[]{0, mir.getPosition().x, mir.getPosition().y, 0, 0, 0, mir.getStance(), LEAD_MS});
            queued += LEAD_MS;
        }
        playEnd = Math.max(playEnd, now) + queued;
        MOVE.handlePacket(BotPackets.in(BotActs.moveDragon(mir.getPosition().x, mir.getPosition().y, frags)), c.getClient());
        sent = new Point(mir.getPosition());
        frags.clear();
        queued = 0;
    }

    /** One step into the queued path; false, and nothing queued, when he stands at his owner. */
    boolean run(Point o) {
        if (mode == 0 && vy == 0 && Math.abs(o.x - x) <= OFF && Math.abs(o.y - y) <= ENGAGE_Y && (stance & ~1) == 4) {
            count = 0;
            return false;
        }
        int[] s = step(x, y, o);
        x = s[0];
        y = s[1];
        int vx = s[2];
        if (s[3] == 1) {
            frags.add(new int[]{4, o.x, o.y, 0, 0, 0, stance, 0});
        }
        int[] f = frags.isEmpty() ? null : frags.get(frags.size() - 1);
        if (f != null && f[0] == 0 && f[6] == stance && Integer.signum(f[3]) == vx && Integer.signum(f[4]) == vy) {
            f[1] = x;
            f[2] = y;
            f[7] += STEP_MS;
        } else {
            frags.add(new int[]{0, x, y, vx, vy, 0, stance, STEP_MS});
        }
        queued += STEP_MS;
        return true;
    }

    List<int[]> queue() {
        return frags;
    }

    private int[] step(int x, int y, Point o) {
        int snap = 0;
        if (o.x < x - SNAP_X || o.x >= x + SNAP_X || o.y < y - SNAP_Y || o.y >= y + SNAP_Y) {
            x = o.x;
            y = o.y;
            mode = 0;
            count = 0;
            snap = 1;
        }
        int dx = o.x <= x ? -1 : 1;
        int reach = (int) (Math.min(Math.abs(o.y - y) * (double) 0.1f, 17.0) + 1.0);
        int vx = 0;
        if (o.x > x + OFF) {
            x = Math.min(o.x - OFF, x + REACH);
            vx = 1;
        } else if (o.x < x - OFF) {
            x = Math.max(o.x + OFF, x - REACH);
            vx = -1;
        }
        if (mode == 0) {
            count = Math.abs(o.y - y) > ENGAGE_Y ? count + 1 : 0;
            if (count >= ENGAGE_STEPS) {
                mode = 1;
                count = 0;
            }
        } else {
            count = 0;
        }
        boolean below = o.y >= y;
        int dirY = mode == 0 ? (below ? (o.y > y + NEAR_Y ? 1 : 0) : (o.y < y - NEAR_Y ? -1 : 0)) : mode > 0 ? (below ? 1 : -1) : y == o.y ? 2 : below ? 1 : -1; // 2: arrived, the speed stays
        if (dirY == 2) {
            mode = 0;
        } else if (dirY == 0) {
            vy = 0;
        } else {
            y = dirY > 0 ? Math.min(o.y, y + reach) : Math.max(o.y, y - reach);
            if (y == o.y) {
                mode = -1;
            }
            if (mode == 0) {
                mode = 1;
            }
            vy = dirY;
        }
        stance = action(vx != 0 ? dx : 0);
        return new int[]{x, y, vx, snap};
    }

    private int action(int d) {
        if (d == dir) {
            dirSteps++;
        } else {
            dir = d;
            dirSteps = 0;
        }
        if (dirSteps < STANCE_STEPS) {
            return stance;
        }
        dirSteps = STANCE_STEPS;
        return d != 0 ? (d < 0 ? 3 : 2) : 4 | (stance & 1);
    }
}
