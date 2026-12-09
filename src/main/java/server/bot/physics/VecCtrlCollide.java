package server.bot.physics;

import java.util.List;

/** v84 CVecCtrl CollisionDetectWalk / CollisionDetectFloat and map-bound clamping. */
public abstract class VecCtrlCollide extends VecCtrlCalc {
    public VecCtrlCollide(VecSpace space, Owner owner) { super(space, owner); }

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
