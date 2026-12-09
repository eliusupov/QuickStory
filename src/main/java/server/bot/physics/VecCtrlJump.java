package server.bot.physics;

/** v84 CVecCtrl jump / impact / fall-down and attach-change steps. */
public abstract class VecCtrlJump extends VecCtrlBase {
    public VecCtrlJump(VecSpace space, Owner owner) { super(space, owner); }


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

    public boolean justJump() {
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

    public void impact() {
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

    public void fallDown() {
        pfhFallStart = fallDownNextFh;
        fallDownNext = false;
        if (ladder != null) onAttachedObjectChanged(null, null, 0);
        else if (pfh != null) detachFromFoothold();
        else return;
        apVy = (c.jumpSpeed * -0.35355339) / field.g;
        apVx = 0.0;
    }

    public void detachFromFoothold() {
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
            owner.onPageZMassChanged((VecCtrl) this);
        }
        pfh = newFh;
        ladder = newLadder;
        moveAction = owner.onResolveMoveAction(inputX, inputY, moveAction, (VecCtrl) this);
        makeNewMovePathElem();
    }
}
