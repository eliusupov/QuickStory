package server.bot.move;

import client.Character;
import server.bot.physics.BotPhysics;
import server.bot.physics.MovePath;
import server.bot.physics.VecCtrlFlyer;
import server.maps.AbstractAnimatedMapObject;
import server.maps.MapleMap;
import server.maps.Summon;
import server.maps.SummonMovementType;

import java.awt.Point;
import java.util.List;
import java.util.Set;

/**
 * What trails a bot through the air as in the v84 client: Mir (CVecCtrlDragon, UpdateActive 0x9feb29, action 0x50753a) and the summons (CVecCtrlSummoned 0xa0f82a,
 * action 0x7cbf10). One 30 ms step at a time: x trails the owner by `off` px at most 7 px a step, y chases him once it is `engageY` px off for `engageSteps` steps
 * (100 px at once), and it snaps to him when he is out of its box, with a type 4 fragment of no duration. Hawks and dragons of move ability 3 fly instead (VecCtrlFlyer).
 * A packet once 500 ms are queued or it stands again. Every rule is the v84 image's (docs bot-client-formulas.md sections M and O); no summon packet is recorded.
 */
public final class BotFollower {
    static final int STEP_MS = MovePath.STEP_MS, SEND_MS = MovePath.SEND_MS, MAX_STEPS = SEND_MS / STEP_MS;
    static final int REACH = 7, NEAR_Y = 100, SNAP_Y = 200;
    public static final int LEAD_MS = BotBody.QUEUE_MS + BotBody.SEND_MS - SEND_MS; // the viewers see the bot this much later than a packet of the follower's: it waits that out before it sets off, or it would run ahead of him
    private static final Set<Integer> NEAR = Set.of(15001004, 11001004, 12001004, 13001004, 14001005); // the Cygnus Knights' first summons (0xa0f753)

    /** `easeY`: the y step grows with the distance, 1 to 18 px, instead of 7. */
    record Kind(int off, int snapX, int engageY, int engageSteps, int stanceSteps, boolean easeY) {
    }

    static final Kind MIR = new Kind(5, 360, 30, 5, 5, true), CYGNUS = new Kind(42, 300, 20, 30, 0, false), SUMMON = new Kind(70, 300, 20, 30, 0, false);

    interface Sender {
        void send(Point from, List<int[]> frags);
    }

    private final Kind k;
    private final boolean flies;
    private int mode, count, vy, dir, dirSteps, stance = 4;
    private Point owner, put; // where the owner was at the last call, where it left the follower
    private MapleMap map;
    private VecCtrlFlyer bird;
    private int x, y;
    private long last, busyUntil;
    private final MovePath path = new MovePath();

    BotFollower(Kind k, boolean flies) {
        this.k = k;
        this.flies = flies;
        path.restart(0, 0, 0, stance);
    }

    static BotFollower of(Summon s) {
        return new BotFollower(NEAR.contains(s.getSkill()) ? CYGNUS : SUMMON, s.getMovementType() == SummonMovementType.CIRCLE_FOLLOW);
    }

    /** It attacks: it stays where it is until its attack animation ends ([CSummoned+0x148]). */
    void busy(long until) {
        busyUntil = until;
    }

    /** Steps it along the owner's way since the last call, one step per 30 ms. */
    void follow(Character c, AbstractAnimatedMapObject o, Point at, long now, Sender out) {
        if (!o.getPosition().equals(put) || c.getMap() != map) { // new, or put elsewhere by a map change
            map = c.getMap();
            put = new Point(o.getPosition());
            x = put.x;
            y = put.y;
            stance = o.getStance() == 0 ? 4 : o.getStance();
            mode = count = vy = 0;
            BotPhysics.Field f = flies ? BotPhysics.forMap(map) : null;
            bird = f == null ? null : new VecCtrlFlyer(f.space, x, y);
            path().restart(x, y, 0, stance);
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
        boolean busy = now < busyUntil;
        for (int i = 1; i <= steps; i++) {
            Point to = new Point(from.x + (at.x - from.x) * i / steps, from.y + (at.y - from.y) * i / steps);
            boolean moved = true;
            if (bird != null) {
                bird.step(to.x, to.y, busy);
            } else {
                moved = run(busy ? new Point(x, y) : to);
            }
            if (path().queued() >= SEND_MS || !moved && path().queued() > 0) {
                int[] s = path().start();
                List<int[]> frags = path().take(now, LEAD_MS);
                if (frags != null) {
                    out.send(new Point(s[1], s[2]), frags);
                }
            }
        }
        if (bird != null) {
            x = (int) bird.x();
            y = (int) bird.y();
            stance = bird.moveAction;
        }
        put = new Point(x, y);
        o.setPosition(put);
        o.setStance(stance);
    }

    private MovePath path() {
        return bird == null ? path : bird.path;
    }

    /** One step into the queued path; false, and nothing queued, when it stands at its owner. */
    boolean run(Point o) {
        if (mode == 0 && vy == 0 && Math.abs(o.x - x) <= k.off && Math.abs(o.y - y) <= k.engageY && (stance & ~1) == 4) {
            count = 0;
            return false;
        }
        int before = stance, vx = step(o);
        if (snapped) {
            path.add(4, o.x, o.y, 0, 0, 0, before, 0);
        }
        path.add(0, x, y, vx, vy, 0, stance, STEP_MS);
        return true;
    }

    List<int[]> queue() {
        return path.frags();
    }

    private boolean snapped;

    /** Returns the way it moved along x. */
    private int step(Point o) {
        snapped = o.x < x - k.snapX || o.x >= x + k.snapX || o.y < y - SNAP_Y || o.y >= y + SNAP_Y;
        if (snapped) {
            x = o.x;
            y = o.y;
            mode = 0;
            count = 0;
        }
        int dx = o.x <= x ? -1 : 1;
        int reach = k.easeY ? (int) (Math.min(Math.abs(o.y - y) * (double) 0.1f, 17.0) + 1.0) : REACH;
        int vx = 0;
        if (o.x > x + k.off) {
            x = Math.min(o.x - k.off, x + REACH);
            vx = 1;
        } else if (o.x < x - k.off) {
            x = Math.max(o.x + k.off, x - REACH);
            vx = -1;
        }
        if (mode == 0) {
            count = Math.abs(o.y - y) > k.engageY ? count + 1 : 0;
            if (count >= k.engageSteps) {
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
        return vx;
    }

    private int action(int d) {
        if (d == dir) {
            dirSteps++;
        } else {
            dir = d;
            dirSteps = 0;
        }
        if (dirSteps < k.stanceSteps) {
            return stance;
        }
        dirSteps = k.stanceSteps;
        return d != 0 ? (d < 0 ? 3 : 2) : 4 | (stance & 1);
    }
}
