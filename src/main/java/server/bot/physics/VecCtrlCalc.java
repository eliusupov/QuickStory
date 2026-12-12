package server.bot.physics;

/** v84 CVecCtrl CalcWalk / CalcFloat velocity integration. */
public abstract class VecCtrlCalc extends VecCtrlJump {
    public VecCtrlCalc(VecSpace space, Owner owner) { super(space, owner); }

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

    // ---- ground ----

    public void calcWalk(int rpl) {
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

    public void calcFloat(int rpl) {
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

    /**
     * Swim / shoe-fly branch of CalcFloat (0x9fa4c0..0x9fa7a8). vMax = swimSpeedH x swimSpeed x |fly| on both axes; over it
     * fd1 slows him back. Side keys accelerate by swimForce, none brakes by fd1. Up eases the sink to 0.3 vMax, down snaps it
     * to 1.5 vMax (both of the client's tails end on the limit), no key sinks toward vMax. The user-fly branch (0x9fa1eb) is
     * not ported: no fly map is simulated.
     */
    protected double[] calcFloatFlySwim(double vx, double vy, double mass, double t, double fd1, double fd2) {
        if (isUserFlying()) {
            return new double[] {vx, vy};
        }
        double a = Math.abs(field.fly);
        boolean swim = isSwimming();
        double acc = swim ? shoe.swimAcc : shoe.flyAcc;
        double vMax = (swim ? shoe.swimSpeedH * c.swimSpeed : shoe.flySpeed * c.flySpeed) * a;
        double force = swim ? c.swimForce : c.flyForce;
        double brake = fd1 / mass * t;
        if (vMax >= 0) vx = overSpeed(vx, vMax, brake);
        if (inputX != 0) vx = accSpeed(vx, inputX * force * acc * a, mass, vMax, t);
        else vx = friction(vx, fd1, mass, t);
        if (vMax >= 0) vy = overSpeed(vy, vMax, brake);
        double up = force / mass / a * acc;
        if (inputY < 0) {
            double lim = vMax * 0.3;
            if (vy > lim) vy = Math.max(vy - up * t, lim);
            else if (vy < lim) vy = Math.min(vy + up * t * 0.5, lim);
        } else if (inputY > 0) {
            vy = vMax * 1.5;
        } else {
            vy = accSpeed(vy, up * mass, mass, vMax, t);
        }
        return new double[] {vx, vy};
    }

    static double overSpeed(double v, double max, double dec) {
        if (v > max) {
            v -= dec;
            if (v < max) v = max;
        } else if (v < -max) {
            v += dec;
            if (v > -max) v = -max;
        }
        return v;
    }
}
