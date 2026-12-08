package server.bot;

import java.util.List;

/** v84 client CVecCtrl base engine (user and mob share it). One updateActive() = one 30 ms client step. */
public class VecCtrl {
    public static final class Shoe {
        public double mass = 100, walkAcc = 1, walkSpeed = 1, walkDrag = 1, walkSlant = 0.9, walkJump = 1,
                swimAcc = 1, swimSpeedH = 1, swimSpeedV = 1, flyAcc = 0, flySpeed = 1;
    }

    public interface Owner {
        int getType();
        int onResolveMoveAction(int inputX, int inputY, int action, VecCtrl vc);
        void onPageZMassChanged(VecCtrl vc);
        Shoe getShoe();
    }

    public final VecSpace space;
    public final Owner owner;
    public VecSpace.Constants c;
    public VecSpace.FieldAttr field;
    public Shoe shoe;

    public boolean active;
    public double apX, apY, apVx, apVy;
    public double aplX, aplY, aplVx, aplVy;
    public double rpPos, rpV;
    public VecSpace.Fh pfh, pfhLast, pfhFallStart, pfhLandingNext;
    public VecSpace.Ladder ladder;
    public int page, zmass, moveAction;
    public int inputX, inputY;
    public boolean jumpNext, tryJumpedInFly;
    public boolean fallDownNext;
    public VecSpace.Fh fallDownNextFh;
    public boolean wingsNext, wingsNow, wingsPrev;
    public int wingsParam;
    public boolean impactNext;
    public double impactVx, impactVy;
    public boolean beginUpdateActivePassed;
    public boolean shortUpdate;
    public int mbrLeft, mbrTop, mbrRight, mbrBottom;

    public VecCtrl(VecSpace space, Owner owner) {
        this.space = space;
        this.owner = owner;
        this.c = space.constants;
        this.field = space.attr;
        mbrLeft = space.mbrLeft;
        mbrTop = space.mbrTop;
        mbrRight = space.mbrRight;
        mbrBottom = space.mbrBottom;
    }

    public double x() { return apX; }
    public double y() { return apY; }
    public double vx() { return apVx; }
    public double vy() { return apVy; }
    public VecSpace.Fh fh() { return pfh; }
    public boolean onGround() { return pfh != null; }

    static int ftol(double v) { return (int) (long) v; }

    static double accSpeed(double v, double f, double m, double vMax, double t) {
        if (vMax < 0) return v;
        if (f > 0) {
            if (v >= vMax) return v;
            v = f / m * t + v;
            if (v > vMax) v = vMax;
        } else {
            if (-vMax >= v) return v;
            v = f / m * t + v;
            if (v < -vMax) v = -vMax;
        }
        return v;
    }

    // ---- hooks (vtable slots) ----

    protected int baseZMass() { return space.baseZMass; }

    /** Foothold candidates crossing the segment, in the client's list order. */
    protected List<VecSpace.Fh> crossCandidates(int x, int y, int ax, int ay) {
        return space.getCrossCandidate(x, y, ax, ay);
    }

    protected boolean inSwimArea(int x, int y) {
        for (int[] r : field.swimRects) {
            if (x >= r[0] && x <= r[2] && y >= r[1] && y <= r[3]) return true;
        }
        return false;
    }

    public boolean isUserFlying() { return false; }

    protected void saveFloatStateBeforeCollision() { }

    protected void saveFloatStateAfterCollision() { }

    protected void makeContinuousMovePath(int t) { }

    protected void setMovePathAttribute(int attr) { }

    protected void makeNewMovePathElem() { }

    protected int beginUpdateActive() {
        aplX = apX; aplY = apY; aplVx = apVx; aplVy = apVy;
        field = space.attr;
        shoe = owner.getShoe();
        return 30;
    }

    protected void inspectUpdateActive() { }

    protected void endUpdateActive() { }

    // ---- update loop ----

    /** Runs one client step; returns the tick the client advanced (ms), 0 if it did nothing. */
    public int updateActive() {
        int rpl = beginUpdateActive();
        if (rpl == 0) return 0;
        beginUpdateActivePassed = true;
        inspectUpdateActive();
        if (workUpdateActive(rpl)) endUpdateActive();
        return rpl;
    }

    protected boolean workUpdateActive(int rpl) {
        int[] t = {rpl};
        wingsPrev = wingsNow;
        if (jumpNext) jump();
        if (impactNext) impact();
        if (fallDownNext) fallDown();
        if (wingsNext) wings();
        if (pfh != null) {
            double cPos = rpPos, cV = rpV;
            calcWalk(t[0]);
            if (collisionDetectWalk(cPos, cV, t) && t[0] > 0) {
                double ts = t[0] * 0.001;
                if (pfh != null) {
                    cPos = rpPos;
                    cV = rpV;
                    rpPos = rpPos + rpV * ts;
                    collisionDetectWalk(cPos, cV, t);
                } else {
                    double px = apX, py = apY, pvx = apVx, pvy = apVy;
                    apX = px + pvx * ts;
                    apY = py + pvy * ts;
                    collisionDetectFloat(px, py, pvx, pvy, t, false);
                }
            }
        } else {
            double px = apX, py = apY, pvx = apVx, pvy = apVy;
            calcFloat(t[0]);
            saveFloatStateBeforeCollision();
            if (collisionDetectFloat(px, py, pvx, pvy, t, true) && t[0] > 0) {
                double ts = t[0] * 0.001;
                if (pfh != null) {
                    double cPos = rpPos, cV = rpV;
                    rpPos = rpPos + rpV * ts;
                    collisionDetectWalk(cPos, cV, t);
                } else {
                    collisionDetectFloat(px, py, pvx, pvy, t, false);
                }
            }
            saveFloatStateAfterCollision();
        }
        makeContinuousMovePath(t[0]);
        return true;
    }

    // ---- predicates ----

    boolean isSwimmingMap() { return field != null && field.mapType == 1; }

    boolean isUserFlyMap() { return field != null && field.mapType == 2; }

    public boolean isSwimming() {
        if (isSwimmingMap()) return true;
        return field != null && inSwimArea(ftol(apX), ftol(apY));
    }

    boolean isFreeFalling() {
        return pfh == null && !isSwimming() && !isUserFlying() && shoe.flyAcc <= 0;
    }

    boolean flyOrSwim() {
        return isUserFlying() || isSwimming() || (shoe != null && shoe.flyAcc > 0);
    }

    // ---- RelPos / AbsPos ----

    void setRelFromAbs(VecSpace.Fh f) {
        double pos = Math.abs(f.uvx) > 0.5 ? (apX - f.x1) / f.uvx : (apY - f.y1) / f.uvy;
        rpV = apVx * f.uvx + apVy * f.uvy;
        rpPos = pos < 0 ? 0 : Math.min(pos, f.len);
    }

    void setAbsFromRel(VecSpace.Fh f) {
        apX = rpPos * f.uvx + f.x1;
        apY = rpPos * f.uvy + f.y1;
        apVx = rpV * f.uvx;
        apVy = rpV * f.uvy;
    }

    // ---- setters ----

    public void setInput(int ix, int iy) {
        inputX = ix;
        inputY = iy;
        moveAction = owner.onResolveMoveAction(ix, iy, moveAction, this);
    }

    public void setJumpNext() { jumpNext = true; }

    public void setFallDownNext(VecSpace.Fh f) {
        fallDownNext = true;
        fallDownNextFh = f;
    }

    public void setWingsNext(int param) {
        wingsNext = true;
        wingsParam = param;
    }

    public void setImpactNext(double vx, double vy) {
        wingsNow = false;
        if (!impactNext) { impactVx = 0; impactVy = 0; }
        impactNext = true;
        if (vx < 0 && vx < impactVx) impactVx = Math.max(vx + impactVx, vx);
        else if (vx > 0 && vx > impactVx) impactVx = Math.min(vx + impactVx, vx);
        if (vy < 0 && vy < impactVy) impactVy = Math.max(vy + impactVy, vy);
        else if (vy > 0 && vy > impactVy) impactVy = Math.min(vy + impactVy, vy);
    }

    public void setActive(boolean act, int x, int y, int vx, int vy, int action, VecSpace.Fh f) {
        active = act;
        if (x < mbrLeft) x = mbrLeft;
        if (x > mbrRight) x = mbrRight;
        if (y < mbrTop) y = mbrTop;
        if (y > mbrBottom) y = mbrBottom;
        apX = x; apY = y; apVx = vx; apVy = vy;
        pfhLast = f;
        if (owner.getType() != 7) pfh = f;
        pfhFallStart = null;
        if (f != null) {
            page = f.page;
            zmass = f.zMass;
            double pos = Math.abs(f.uvx) > 0.5 ? (apX - f.x1) / f.uvx : (apY - f.y1) / f.uvy;
            rpV = apVx * f.uvx + apVy * f.uvy;
            rpPos = pos < 0 ? 0 : Math.min(pos, f.len);
            setAbsFromRel(f);
        } else {
            page = 0;
            zmass = 0;
        }
        aplX = apX; aplY = apY; aplVx = apVx; aplVy = apVy;
        if ((action & ~1) == 0) action = owner.onResolveMoveAction(0, 0, action & 1, this);
        moveAction = action;
        int ty = owner.getType();
        shortUpdate = ty == 0 || ty == 3 || ty == 4 || ty == 8;
        inputX = 0;
        inputY = 0;
        field = null;
        if (act) {
            field = space.attr;
            shoe = owner.getShoe();
        }
    }

    // ---- jump / impact / fall ----

    void jump() {
        jumpNext = false;
        tryJumpedInFly = true;
        if (justJump()) setMovePathAttribute(1);
    }

    void wings() {
        wingsNext = false;
        if (justJump()) {
            wingsNow = true;
            setMovePathAttribute(0x10);
        }
    }

    double maxWalkSpeed(VecSpace.Fh f, Shoe s, int dir) {
        double v = f.attrWalk * c.walkSpeed * s.walkSpeed;
        if (dir != 0) v = v * (f.uvy * f.uvy * dir + 1.0);
        return v;
    }

    boolean justJump() {
        boolean fly = flyOrSwim();
        if (ladder != null) {
            if (inputX == 0) return true;
            onAttachedObjectChanged(null, null, 0);
            double g = fly ? 0.3 : 0.5;
            apVy = -(shoe.walkJump * c.jumpSpeed / field.g * g);
            apVx = shoe.walkSpeed * c.walkSpeed * inputX * 1.3;
            return true;
        }
        if (pfh != null) {
            VecSpace.Fh f = pfh;
            detachFromFoothold();
            apVy = -(shoe.walkJump * c.jumpSpeed / field.g);
            if (fly) apVy = apVy * 0.7;
            if (inputX != 0) {
                double lim = maxWalkSpeed(f, shoe, inputX * f.uvy < 0 ? -1 : 1);
                if (inputX * apVx < lim * 0.8) apVx = inputX * lim * 0.8 + apVx;
                if (inputX * apVx > lim) apVx = inputX * lim;
            }
            return true;
        }
        if (!fly) return false;
        double fa = Math.abs(field.fly);
        double vy;
        if (isSwimming()) {
            vy = shoe.swimSpeedV * c.swimSpeed * fa * 5.0;
        } else if (isUserFlying()) {
            vy = shoe.flySpeed * (c.flyJumpDec * c.flySpeed) * fa * 5.0;
            if (inputX != 0) apVx = apVx * 2;
        } else {
            vy = shoe.flySpeed * c.flySpeed * fa;
        }
        apVy = -vy;
        return true;
    }

    void impact() {
        double ivx = impactVx, ivy = impactVy;
        impactNext = false;
        if (pfh != null) detachFromFoothold();
        else if (ladder != null) onAttachedObjectChanged(null, null, 0);
        if (ivx < 0) {
            if (apVx > ivx) apVx = Math.max(apVx + ivx, ivx);
        } else if (ivx > 0) {
            if (apVx < ivx) apVx = Math.min(apVx + ivx, ivx);
        }
        if (ivy < 0) {
            if (apVy > ivy) apVy = Math.max(apVy + ivy, ivy);
        } else if (ivy > 0) {
            if (apVy < ivy) apVy = Math.min(apVy + ivy, ivy);
        }
        apVx = ftol(apVx);
        apVy = ftol(apVy);
        setMovePathAttribute(2);
    }

    void fallDown() {
        pfhFallStart = fallDownNextFh;
        fallDownNext = false;
        if (ladder != null) onAttachedObjectChanged(null, null, 0);
        else if (pfh != null) detachFromFoothold();
        else return;
        apVy = (c.jumpSpeed * -0.35355339) / field.g;
        apVx = 0.0;
    }

    void detachFromFoothold() {
        VecSpace.Fh f = pfh;
        if (f == null) return;
        double pos = rpPos;
        if (pos < 0) pos = 0;
        else if (pos > f.len) pos = f.len;
        rpPos = pos;
        setAbsFromRel(f);
        double lo = f.x2, hi = f.x1;
        double x = apX;
        if (x < hi) x = hi;
        else if (x > lo) x = lo;
        apX = x;
        apY = Math.floor(apY - 1.0);
        onAttachedObjectChanged(null, null, 0);
    }

    protected void onAttachedObjectChanged(VecSpace.Fh newFh, VecSpace.Ladder newLadder, int tElapse) {
        makeContinuousMovePath(tElapse);
        int pg = page, zm = zmass;
        if (newFh != null) {
            zm = newFh.zMass;
            pg = newFh.page;
            pfhLast = newFh;
            pfhFallStart = null;
            pfhLandingNext = null;
        } else if (newLadder != null) {
            pfhFallStart = null;
            pg = newLadder.page;
            zm = 0;
        }
        if (newFh != null || newLadder != null) wingsNow = false;
        if (pg != page || zm != zmass) {
            page = pg;
            zmass = zm;
            owner.onPageZMassChanged(this);
        }
        pfh = newFh;
        ladder = newLadder;
        moveAction = owner.onResolveMoveAction(inputX, inputY, moveAction, this);
        makeNewMovePathElem();
    }

    // ---- ground ----

    void calcWalk(int rpl) {
        VecSpace.Fh f = pfh;
        double mass = shoe.mass;
        double s1 = Math.abs(f.uvy), s1sq = s1 * s1;
        int dir = f.uvy < 0 ? 1 : -1;
        double v = rpV;
        boolean def = f.attrDrag == 1.0 && f.attrForce == 0.0;
        double accSrc = def ? shoe.walkAcc : 1.0;
        double F1 = f.attrWalk * c.walkForce * accSrc * field.walk;
        double F = inputX * F1;
        boolean swim = isSwimming();
        if (swim) F *= c.swimSpeedDec;
        double fa = f.attrForce;
        double m = 0;
        if (fa != 0) {
            if (inputX != 0) {
                m = (inputX * fa > 0) ? 2 * Math.abs((int) fa) : 0.2 / Math.abs((int) fa);
                F = F * m;
            } else {
                F = fa * F1;
            }
        } else {
            F = (inputX * F > 0) ? F : 0;
        }
        F = F * (dir > 0 ? 1 - s1sq : s1sq + 1);
        double V = maxWalkSpeed(f, shoe, 0);
        if (swim) V *= c.swimSpeedDec;
        if (fa != 0) V = V * (inputX != 0 ? m : Math.abs((int) fa));
        double dragSrc = def ? shoe.walkDrag : 1.0;
        double D = f.attrDrag * dragSrc * field.drag;
        D = Math.min(D, c.maxFriction);
        D = Math.max(D, c.minFriction);
        if (D < 1.0) D *= 0.5;
        double Fd = D * c.walkDrag;
        double Fd2 = D == 0 ? c.walkDrag * 0.2 : Fd;
        double t = rpl * 0.001;
        if (s1 == 0) {
            if (V >= 0) v = damp(v, V, Fd2, mass, t);
            if (inputX == 0 && fa == 0) v = friction(v, Fd, mass, t);
            else v = accSpeed(v, F, mass, V, t);
        } else {
            double V1 = Math.max(V, 0);
            double W = Math.max((s1sq + 1) * V, 0);
            double lim = (dir * v > 0) ? V1 : W;
            v = damp(v, lim, Fd2, mass, t);
            if (shoe.walkSlant >= s1) {
                if (D == 0) F -= s1 * c.slipForce * dir;
                if (inputX == 0 && D != 0 && fa == 0) {
                    v = friction(v, Fd, mass, t);
                } else {
                    double vMax = (dir * F > 0) ? V1 : W;
                    v = accSpeed(v, F, mass, vMax, t);
                }
            } else {
                double sf = s1 * c.slipForce * (-dir);
                double vl = s1 * c.slipSpeed;
                if (inputX * dir > 0) {
                    sf *= 0.5;
                    vl *= 0.5;
                } else if (inputX != 0 || fa != 0) {
                    sf += F;
                    vl += W;
                }
                if (dir * v > 0) v = friction(v, Fd2, mass, t);
                v = accSpeed(v, sf, mass, vl, t);
            }
        }
        rpPos = (rpV + v) * t * 0.5 + rpPos;
        rpV = v;
    }

    static double damp(double v, double lim, double fd, double m, double t) {
        if (v > lim) {
            v = v - fd / m * t;
            if (v < lim) v = lim;
        } else if (v < -lim) {
            v = v + fd / m * t;
            if (v > -lim) v = -lim;
        }
        return v;
    }

    static double friction(double v, double fd, double m, double t) {
        if (v > 0) {
            v = v - fd / m * t;
            if (v < 0) v = 0;
        } else if (v < 0) {
            v = v + fd / m * t;
            if (v > 0) v = 0;
        }
        return v;
    }

    // ---- air ----

    void calcFloat(int rpl) {
        double mass = shoe.mass;
        double vx = apVx, vy = apVy;
        double fd1 = field.drag * c.floatDrag1;
        double fd2 = field.drag * c.floatDrag2;
        double t = rpl * 0.001;
        if (isFreeFalling()) {
            double T = field.g * c.fallSpeed;
            double vxMax = c.walkSpeed / c.walkForce * fd2;
            boolean gravity = true;
            if (wingsNow) {
                if (vy > 0) {
                    vy = wingsParam * c.jumpSpeed * 0.001;
                    gravity = false;
                }
            } else if (vy > 0 && T >= 0) {
                if (vy > T) {
                    vy = vy - fd2 / mass * t;
                    if (vy < T) vy = T;
                } else if (vy < -T) {
                    vy = vy + fd2 / mass * t;
                    if (vy > -T) vy = -T;
                }
            }
            if (gravity) vy = accSpeed(vy, field.g * c.gravityAcc * mass, mass, T, t);
            if (inputX == 0) {
                if (vy >= T) vx = friction(vx, fd2, mass, t);
                else vx = friction(vx, fd2 * c.floatCoefficient, mass, t);
            } else {
                vx = accSpeed(vx, inputX * fd2 * 2, mass, vxMax, t);
            }
        } else {
            double[] r = calcFloatFlySwim(vx, vy, mass, t, fd1, fd2);
            vx = r[0];
            vy = r[1];
        }
        double nx = (apVx + vx) * t * 0.5 + apX;
        double ny = (apVy + vy) * t * 0.5 + apY;
        apX = nx;
        apY = ny;
        apVx = vx;
        apVy = vy;
    }

    /** Swim / user-fly / flyAcc branches of CalcFloat (0x9fa1eb..0x9fa7a8) are not ported; velocity is kept. */
    protected double[] calcFloatFlySwim(double vx, double vy, double mass, double t, double fd1, double fd2) {
        return new double[] {vx, vy};
    }

    // ---- collision ----

    int boundPosMapRangeRel(double cPos, int tElapse) {
        int t = tElapse;
        VecSpace.Fh f = pfh;
        double d = rpPos - cPos;
        double x = rpPos * f.uvx + f.x1;
        boolean hit = false;
        if (x < mbrLeft) {
            rpPos = (double) (mbrLeft - f.x1) / f.uvx;
            hit = true;
        } else if (x > mbrRight) {
            rpPos = (double) (mbrRight - f.x1) / f.uvx;
            hit = true;
        }
        if (!hit) return t;
        rpV = 0;
        if (d != 0) t = ftol(((rpPos - cPos) / d) * tElapse);
        if (t < 0) t = 0;
        else if (t > tElapse) t = tElapse;
        return t;
    }

    int boundPosMapRangeAbs(double px, double py, int tElapse) {
        int t = tElapse;
        double dx = apX - px, dy = apY - py;
        boolean hit = false;
        if (apX < mbrLeft) {
            apX = mbrLeft;
            hit = true;
        } else if (apX > mbrRight) {
            apX = mbrRight;
            hit = true;
        }
        if (hit) {
            apVx = 0;
            if (dx != 0) t = ftol(((apX - px) / dx) * tElapse);
            if (t < 0) t = 0;
            else if (t > tElapse) t = tElapse;
        }
        if (apY < mbrTop) {
            apY = mbrTop;
            apVy = 0;
            if (dy != 0) {
                int t2 = ftol(((apY - py) / dy) * tElapse);
                if (t2 <= 0) t2 = 0;
                if (t2 < t) t = t2;
            }
        }
        return t;
    }

    protected boolean collisionDetectWalk(double cPos, double cV, int[] t) {
        int tMax = boundPosMapRangeRel(cPos, t[0]);
        VecSpace.Fh f = pfh;
        if (cPos <= 0 && rpPos > 0) {
            VecSpace.Fh link = f.prev;
            if (link != null && link.next != null && link.next != f) {
                VecSpace.Fh e = link.next;
                if (e.uvx > 0) {
                    rpPos = 0;
                    setAbsFromRel(e);
                    onAttachedObjectChanged(e, null, 0);
                    tMax = 0;
                } else {
                    rpV = 0;
                    rpPos = 0;
                }
            }
        }
        f = pfh;
        if (cPos >= f.len && rpPos < f.len) {
            VecSpace.Fh link = f.next;
            if (link != null && link.prev != null && link.prev != f) {
                VecSpace.Fh e = link.prev;
                if (e.uvx > 0) {
                    rpPos = e.len;
                    setAbsFromRel(e);
                    onAttachedObjectChanged(e, null, 0);
                    tMax = 0;
                } else {
                    rpPos = f.len;
                    rpV = 0;
                }
            }
        }
        f = pfh;
        if (rpPos >= 0 && rpPos <= f.len) {
            setAbsFromRel(f);
            t[0] -= tMax;
            makeContinuousMovePath(tMax);
            return false;
        }
        double xPos = rpPos, xV = rpV;
        boolean left = xPos < 0;
        double frac = left ? cPos / (cPos - xPos) : (f.len - cPos) / (xPos - cPos);
        VecSpace.Fh link = left ? f.prev : f.next;
        int collideT = ftol(tMax * frac);
        t[0] -= collideT;
        double vI = (xV - cV) * frac + cV;
        if (link == null) {
            rpPos = left ? 0 : f.len;
            rpV = vI;
            setAbsFromRel(f);
            onAttachedObjectChanged(null, null, collideT);
            return true;
        }
        if (link.uvx > 0) {
            rpPos = left ? link.len : 0;
            rpV = vI;
            if ((left && rpV > 0) || (!left && rpV < 0)) rpV = 0;
            setAbsFromRel(link);
            onAttachedObjectChanged(link, null, collideT);
            return true;
        }
        boolean fall = left ? link.uvy < 0 : link.uvy > 0;
        rpPos = left ? 0 : f.len;
        if (fall) {
            rpV = vI;
            setAbsFromRel(f);
            onAttachedObjectChanged(null, null, collideT);
        } else {
            rpV = 0;
            setAbsFromRel(f);
            makeContinuousMovePath(collideT);
        }
        return true;
    }

    static int roundHalfAway(double v) {
        return v >= 0 ? ftol(v + 0.5) : ftol(v - 0.499999999);
    }

    protected boolean collisionDetectFloat(double px, double py, double pvx, double pvy, int[] t, boolean flag) {
        int tb = boundPosMapRangeAbs(px, py, t[0]);
        int p0x = roundHalfAway(px), p0y = roundHalfAway(py);
        int p1x = roundHalfAway(apX), p1y = roundHalfAway(apY);
        int dx = p1x - p0x, dy = p1y - p0y;
        if (dx == 0 && dy == 0) {
            t[0] -= tb;
            makeContinuousMovePath(tb);
            return false;
        }
        List<VecSpace.Fh> cands = crossCandidates(p0x, p0y, p1x, p1y);
        int bestD1 = 1, bestD2 = 2;
        VecSpace.Fh bestA = null, bestB = null;
        boolean landFlag = false;
        double hitX = 0, hitY = 0;
        for (VecSpace.Fh f : cands) {
            if (pfhLandingNext != null) {
                if (pfhLandingNext != f) continue;
                if (apVy > 0) landFlag = true;
            }
            if (!(f.uvx > 0) && f.zMass != baseZMass() && f.zMass != zmass) {
                if (owner.getType() != 7) continue;
                if (pfhLast != null && pfhLast.page != f.page) continue;
            }
            int ex = f.x2 - f.x1, ey = f.y2 - f.y1;
            int s0 = (p0y - f.y1) * ex - (p0x - f.x1) * ey;
            int s1 = (p1y - f.y1) * ex - (p1x - f.x1) * ey;
            if (s0 > 0 || s1 < 0 || (s0 == 0 && s1 == 0)) continue;
            int t1 = (f.y1 - p0y) * dx - (f.x1 - p0x) * dy;
            int t2 = (f.y2 - p0y) * dx - (f.x2 - p0x) * dy;
            if ((t1 < 0 && t2 < 0) || (t1 > 0 && t2 > 0)) continue;
            VecSpace.Fh ca, cb;
            if (pfhLandingNext == f && apVy > 0) {
                landFlag = false;
                ca = f;
                cb = f;
            } else if (t1 == 0) {
                VecSpace.Fh pv = f.prev;
                if (pv == null || !VecSpace.isBlockedArea(pv, f, p1x, p1y)) continue;
                ca = f;
                cb = pv;
            } else if (t2 == 0) {
                VecSpace.Fh nx = f.next;
                if (nx == null || !VecSpace.isBlockedArea(f, nx, p1x, p1y)) continue;
                ca = nx;
                cb = f;
            } else {
                ca = f;
                cb = f;
            }
            int d1 = Math.abs(ey * dx - ex * dy);
            int d2 = Math.abs(ex * p0y - ey * p0x - f.x2 * f.y1 + f.y2 * f.x1);
            long diff = (long) d1 * bestD2 - (long) (d2 * bestD1);
            if (diff > 0) {
                bestD1 = d1;
                bestD2 = d2;
                bestA = ca;
                bestB = cb;
                long num = (long) (p1y * p0x - p1x * p0y) * ex + (long) (f.x2 * f.y1 - f.x1 * f.y2) * dx;
                long den = (long) (ex * dy - ey * dx);
                hitX = (double) (num / den);
                if (dx != 0) hitY = (hitX - p0x) * dy / dx + p0y;
                else hitY = (hitX - f.x1) * ey / ex + f.y1;
            } else if (diff == 0 && bestA != null) {
                int c = (bestA.x2 - bestA.x1) * (ca.y1 - bestA.y1) - (ca.x1 - bestA.x1) * (bestA.y2 - bestA.y1);
                if (c < 0) bestA = ca;
                c = (bestB.x2 - bestB.x1) * (cb.y2 - bestB.y1) - (cb.x2 - bestB.x1) * (bestB.y2 - bestB.y1);
                if (c < 0) bestB = cb;
            }
        }
        if (bestA == null || bestB == null) {
            if (!landFlag) {
                t[0] -= tb;
                makeContinuousMovePath(tb);
                return false;
            }
            VecSpace.Fh l = pfhLandingNext;
            double p = (apX - l.x1) / l.uvx;
            rpPos = p < 0 ? 0 : (p > l.len ? l.len : p);
            rpV = 0;
            setAbsFromRel(l);
            onAttachedObjectChanged(l, null, tb);
            t[0] -= tb;
            return true;
        }
        double r = (double) bestD2 / bestD1;
        int tc = ftol(tb * r);
        double vxI = (apVx - pvx) * r + pvx;
        double vyI = (apVy - pvy) * r + pvy;
        double oldV = rpV;
        VecSpace.Fh chosen;
        double dotA = bestA.uvy * vyI + bestA.uvx * vxI;
        if (bestA == bestB) {
            rpV = dotA;
            chosen = bestA;
        } else {
            double dotB = bestB.uvy * vyI + bestB.uvx * vxI;
            if (dotA > 0.001 && dotB > 0.001) {
                rpV = dotA;
                chosen = bestA;
            } else if (dotA < -0.001 && dotB < -0.001) {
                rpV = dotB;
                chosen = bestB;
            } else {
                chosen = bestA.x1 < bestA.x2 ? bestA : bestB;
                rpV = 0;
            }
        }
        if (pfhFallStart != null && pfhFallStart == chosen) {
            rpV = oldV;
            t[0] -= tb;
            makeContinuousMovePath(tb);
            return false;
        }
        t[0] -= tc;
        VecSpace.Fh f = chosen;
        double pos = Math.abs(f.uvx) > 0.5 ? (hitX - f.x1) / f.uvx : (hitY - f.y1) / f.uvy;
        rpPos = pos < 0 ? 0 : (pos > f.len ? f.len : pos);
        if (f.uvx > 0) {
            double v = rpV;
            rpV = inputX * v < 0 ? 0 : v * 0.5;
            setAbsFromRel(f);
            onAttachedObjectChanged(f, null, tc);
            return true;
        }
        if (!flag) {
            setAbsFromRel(f);
            makeContinuousMovePath(tc);
            return true;
        }
        double dotV = f.uvy * apVy + f.uvx * apVx;
        double ts = t[0] * 0.001;
        apVx = dotV * f.uvx;
        apVy = f.uvy * dotV;
        apX = (f.uvx * rpV + apVx) * ts * 0.5 + (f.uvx * rpPos + f.x1);
        apY = (f.uvy * rpV + apVy) * ts * 0.5 + (f.uvy * rpPos + f.y1);
        makeContinuousMovePath(tc);
        return true;
    }
}
