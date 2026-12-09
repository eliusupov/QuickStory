package server.bot.physics;

/** v84 client CVecCtrl base engine (user and mob share it). One updateActive() = one 30 ms client step. */
public class VecCtrl extends VecCtrlCollide {
    public VecCtrl(VecSpace space, Owner owner) { super(space, owner); }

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
}
