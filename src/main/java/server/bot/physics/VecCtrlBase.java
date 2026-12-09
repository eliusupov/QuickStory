package server.bot.physics;

import java.util.List;

/** v84 CVecCtrl state, vtable hooks, predicates, RelPos/AbsPos and setters. */
public abstract class VecCtrlBase {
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

    public VecCtrlBase(VecSpace space, Owner owner) {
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
        moveAction = owner.onResolveMoveAction(ix, iy, moveAction, (VecCtrl) this);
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
        if ((action & ~1) == 0) action = owner.onResolveMoveAction(0, 0, action & 1, (VecCtrl) this);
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
}
