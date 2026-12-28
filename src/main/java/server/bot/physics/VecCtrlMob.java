package server.bot.physics;

/**
 * v84 client CVecCtrlMob (vtable 0xb925b0, ctor 0xa030fe): knockback, walk overrides and the mob speed; the AI decision
 * comes in through {@link #step}. Ground mobs only (move class 1 and 2); flyers are not ported.
 */
public class VecCtrlMob extends VecCtrl {
    public static final int STEP_MS = 90;
    public static final int KNOCK_CHUNK_MS = 30;

    /** Chased target (owner of the vec ctrl being followed). */
    public interface Target {
        int y();
        int zmass();
    }

    public interface Sink {
        void attach(VecSpace.Fh fh, int dt);
        void path(int dt);
        void action(int a);
    }

    /** CRand32 (0x41709b): three-word generator, one word triple per CMoveRandMan. */
    public static final class Rand {
        int s0, s1, s2;

        public Rand(int a, int b, int c) {
            s0 = a | 0x100000;
            s1 = b | 0x1000;
            s2 = c | 0x10;
        }

        public int next() {
            int a = s0, b = s1, c = s2;
            int n0 = (((a >>> 13) ^ (a & 0x7ffc0)) >>> 6) ^ ((a & 0xfffffffe) << 12);
            int n1 = (((b & 0x3f800000) ^ (b >>> 2)) >>> 23) ^ ((b & 0xfffffff8) << 4);
            int n2 = (((c & 0x1fffff00) ^ (c >>> 3)) >>> 8) ^ ((c & 0xfffffff0) << 17);
            s0 = n0;
            s1 = n1;
            s2 = n2;
            return n0 ^ n1 ^ n2;
        }
    }

    public Sink sink = new Sink() {
        public void attach(VecSpace.Fh fh, int dt) { }
        public void path(int dt) { }
        public void action(int a) { }
    };
    public Rand rnd = new Rand(1, 1, 1);
    public Target target;

    public int ability;
    public int homeMass;
    public int moveDir;
    public int wantToJumpUp;
    public int yBeforeJump;
    public int chaseDuration;
    private static final class MobOwner implements Owner {
        final Shoe shoe = new Shoe();
        public int getType() { return 2; }
        public int onResolveMoveAction(int ix, int iy, int act, VecCtrl vc) { return act; }
        public void onPageZMassChanged(VecCtrl vc) { }
        public Shoe getShoe() { return shoe; }
    }

    public VecCtrlMob(VecSpace space) {
        super(space, new MobOwner());
        shoe = owner.getShoe();
    }

    @Override protected int beginUpdateActive() {
        super.beginUpdateActive();
        return STEP_MS;
    }

    /** CMob::SetSpeed 0x67a1dd: walk factor = clamp(10..140, speed sum) * 0.01 in the shoe walk slots, 0 speed for a mob that cannot move. */
    public void setSpeed(int speedSum, boolean canMove) {
        double f = Math.min(140, Math.max(10, speedSum)) * 0.01;
        shoe = owner.getShoe();
        shoe.walkAcc = f;
        shoe.walkDrag = f;
        shoe.walkSpeed = canMove ? f : 0.0;
    }

    /** 0xa04a6d. */
    public void setJumpNext(int wantUp) {
        wantToJumpUp = wantUp;
        jumpNext = true;
        yBeforeJump = round(apY);
    }

    static int round(double v) { return (int) (v < 0 ? v - 0.499999999 : v + 0.5); }

    /** One mob update after the AI picked its decision: sets the input, then runs the base update for STEP_MS. */
    public final void step(int dirX, boolean jump) {
        moveDir = dirX;
        setInput(dirX, 0);
        if (jump) setJumpNext(1);
        updateActive();
    }

    private void attachQuiet(VecSpace.Fh f, int dt) {
        pfh = f;
        pfhLast = f;
        page = f.page;
        zmass = f.zMass;
        sink.attach(f, dt);
    }

    /**
     * 0xa0340c: kinds 0, 1 and 2 by {@link #knockbackChunk}, the sweeps to a line (4, 5, 6) by {@link #shift}.
     * Start: the impulse and the hit action; then {@link #knockbackChunk} for each 30 ms until the duration is used.
     */
    public void knockbackStart(int vx, int vy) {
        if (pfh != null) {
            rpV = vx;
            setAbsFromRel(pfh);
        } else {
            apVx = vx;
            apVy = vy;
        }
        sink.action(2);
    }

    public void knockbackChunk(int dt, int param) {
        if (pfh == null) {
            sink.path(dt);
            return;
        }
        VecSpace.Fh fh = pfh;
        double v0 = rpV;
        double dts = dt * 0.001;
        double dec = param / shoe.mass * dts;
        double v1;
        if (v0 > 0) {
            v1 = v0 - dec;
            if (!(v1 >= 0)) v1 = 0;
        } else if (v0 < 0) {
            v1 = v0 + dec;
            if (!(v1 <= 0)) v1 = 0;
        } else {
            v1 = v0;
        }
        rpV = v1;
        rpPos = (v0 + v1) * dt * 0.0005 + rpPos;
        settle(fh, dt);
    }

    /** One chunk of a sweep: `dx` px along x at the speed he has, with the same edges as a knockback. */
    public void shift(double dx, int dt) {
        if (pfh != null) {
            rpPos += dx / pfh.uvx;
            settle(pfh, dt);
        }
    }

    private void settle(VecSpace.Fh fh, int dt) {
        if (rpPos < 0) {
            VecSpace.Fh p = fh.prev;
            if (p != null && p.uvx > 0) {
                rpPos = p.len + rpPos;
                if (rpPos < 0) rpPos = 0;
                setAbsFromRel(p);
                attachQuiet(p, dt);
                return;
            }
            rpV = rpV * (1.0 / 3.0);
            rpPos = 0;
        } else if (rpPos > fh.len) {
            VecSpace.Fh n = fh.next;
            if (n != null && n.uvx > 0) {
                rpPos = rpPos - fh.len;
                if (rpPos > n.len) rpPos = n.len;
                setAbsFromRel(n);
                attachQuiet(n, dt);
                return;
            }
            rpV = rpV * (1.0 / 3.0);
            rpPos = fh.len;
        }
        setAbsFromRel(fh);
        sink.path(dt);
    }

    public void knockback(int duration, int vx, int vy, int param, int kind) {
        knockbackStart(vx, vy);
        for (int rem = duration; rem > 0; ) {
            int dt = Math.min(rem, KNOCK_CHUNK_MS);
            rem -= dt;
            knockbackChunk(dt, param);
        }
    }

    /** 0xa05a16. */
    private void clampChaseDuration() {
        if (target != null) {
            int r = Integer.remainderUnsigned(rnd.next(), 3000) + 3000;
            if (chaseDuration > r) chaseDuration = r;
        }
    }

    private void edgeStop(double d) {
        rpV = 0;
        if (moveDir != 0) setInput(d > 0 ? -1 : 1, 0);
    }

    /** CollisionDetectWalk override 0xa052f4; oldPos/oldV are the RelPos before the walk step. */
    @Override protected boolean collisionDetectWalk(double oldPos, double oldV, int[] t) {
        double d = rpPos - oldPos;
        if (d == 0) return super.collisionDetectWalk(oldPos, oldV, t);
        VecSpace.Fh fh = pfh;
        if (ability == 1) {
            VecSpace.Fh nx = d > 0 ? fh.next : fh.prev;
            if (nx != null && nx.uvx > 0) return super.collisionDetectWalk(oldPos, oldV, t);
            double np;
            if (d > 0 && fh.len - rpPos < 20.0) {
                np = fh.len - 20.0;
            } else if (d < 0 && rpPos < 20.0) {
                np = 20.0;
            } else {
                return super.collisionDetectWalk(oldPos, oldV, t);
            }
            rpPos = np < 0 ? 0 : Math.min(np, fh.len);
            edgeStop(d);
            clampChaseDuration();
            return super.collisionDetectWalk(oldPos, oldV, t);
        }
        if (ability != 2) return super.collisionDetectWalk(oldPos, oldV, t);
        int lo = Math.min(space.massRangeLow(fh.zMass), space.massRangeLow(homeMass));
        int hi = Math.max(space.massRangeHigh(fh.zMass), space.massRangeHigh(homeMass));
        if (hi - lo > 40) {
            lo += 20;
            hi -= 20;
        }
        double x = fh.uvx * rpPos + fh.x1;
        if (x > hi || x < lo) {
            int e = x > hi ? hi : lo;
            rpPos = (double) (e - fh.x1) / fh.uvx;
            edgeStop(d);
            clampChaseDuration();
            return super.collisionDetectWalk(oldPos, oldV, t);
        }
        VecSpace.Fh nx = null;
        boolean wall = false;
        boolean stop = false;
        if (d < 0 && rpPos < 0) {
            nx = fh.prev;
            if (nx == null) stop = true;
            else if (nx.uvx <= 0) wall = true;
        }
        if (!stop && !wall) {
            if (!(d > 0) || !(rpPos > fh.len)) return super.collisionDetectWalk(oldPos, oldV, t);
            nx = fh.next;
            if (nx == null) stop = true;
            else if (nx.uvx > 0) return super.collisionDetectWalk(oldPos, oldV, t);
            else wall = true;
        }
        if (wall && nx.uvy * d > 0) {
            if (target != null && target.zmass() != zmass) {
                stop = true;
            } else if (d < 0 && lo < fh.x1) {
                return super.collisionDetectWalk(oldPos, oldV, t);
            } else if (d > 0 && hi > fh.x2) {
                return super.collisionDetectWalk(oldPos, oldV, t);
            }
        }
        if (target != null && target.y() > apY) {
            if ((rnd.next() & 1) != 0) return super.collisionDetectWalk(oldPos, oldV, t);
        }
        rpPos = oldPos;
        rpV = oldV;
        setJumpNext(0);
        return false;
    }

    /** CollisionDetectFloat override 0xa05796 (ability 2: stay inside the platform window; ability 3 is not ported). */
    @Override protected boolean collisionDetectFloat(double px, double py, double pvx, double pvy, int[] t, boolean flag) {
        if (ability == 2) {
            int lo = Integer.MAX_VALUE;
            int hi = Integer.MIN_VALUE;
            if (pfhLast != null) {
                lo = space.massRangeLow(pfhLast.zMass);
                hi = space.massRangeHigh(pfhLast.zMass);
            }
            lo = Math.min(lo, space.massRangeLow(homeMass));
            hi = Math.max(hi, space.massRangeHigh(homeMass));
            if (hi - lo > 40) {
                lo += 20;
                hi -= 20;
            }
            if (apX < lo) {
                apX = lo;
                if (moveDir != 0) setInput(1, 0);
            } else if (apX > hi) {
                apX = hi;
                if (moveDir != 0) setInput(-1, 0);
            }
        }
        return super.collisionDetectFloat(px, py, pvx, pvy, t, flag);
    }
}
