package server.bot.physics;

import java.util.concurrent.ThreadLocalRandom;

/**
 * v84 CVecCtrlSummoned with move ability 3 (hawks, Summon Dragon, Phoenix, Frostprey, Gaviota; 0xa0fe1e, 0xa1020c): flies with the
 * client's air physics (shoe fly speed and force 1, 0x7c80e6) between random points within 60 / 30 px of its owner.
 */
public final class VecCtrlFlyer extends VecCtrlFollower {
    static final int SNAP_X = 300, SNAP_Y = 200, AT = 10, LOST = 120, SPREAD_X = 60, SPREAD_Y = 30, EDGE = 30;

    private static final class Bird implements Owner {
        final Shoe shoe = new Shoe();

        Bird() {
            shoe.flyAcc = 1;
        }

        @Override public int getType() { return 4; }
        @Override public Shoe getShoe() { return shoe; }
        @Override public void onPageZMassChanged(VecCtrl vc) { }

        /** 0x7cbf10 */
        @Override public int onResolveMoveAction(int ix, int iy, int action, VecCtrl vc) {
            return ix == 0 ? 4 | action & 1 : 12 | (ix < 0 ? 1 : 0);
        }
    }

    private int tx, ty;
    private boolean flying;

    public VecCtrlFlyer(VecSpace space, int x, int y) {
        super(space, new Bird());
        place(x, y);
    }

    /** One 30 ms step; none while it attacks. */
    public void step(int ox, int oy, boolean busy) {
        int x = (int) apX, y = (int) apY;
        if (ox < x - SNAP_X || ox >= x + SNAP_X || oy < y - SNAP_Y || oy >= y + SNAP_Y) {
            apX = ox;
            apY = oy;
            setMovePathAttribute(4);
        }
        if (busy) {
            apVx = apVy = 0;
            return;
        }
        if (flying) {
            int dx = (int) (tx - apX), dy = (int) (ty - apY), up = 0;
            if (Math.abs(dy) < AT) {
                up = -1;
            } else if (dy < 0) {
                jump();
            }
            setInput(Math.abs(dx) < AT ? 0 : dx < 0 ? -1 : 1, up);
            flying = !in((int) apX - tx, (int) apY - ty, AT) && in(ox - tx, oy - ty, LOST);
        }
        if (!flying) {
            tx = ox + ThreadLocalRandom.current().nextInt(-SPREAD_X, SPREAD_X);
            ty = oy + ThreadLocalRandom.current().nextInt(-SPREAD_Y, SPREAD_Y);
            flying = true;
        }
        updateActive();
    }

    private static boolean in(int dx, int dy, int r) {
        return dx >= -r && dx < r && dy >= -r && dy < r;
    }

    @Override protected boolean collisionDetectFloat(double px, double py, double pvx, double pvy, int[] t, boolean flag) {
        double x = Math.max(mbrLeft, Math.min(mbrRight - 1, apX)), y = Math.max(mbrTop, Math.min(mbrBottom - 1, apY));
        if (x != apX) {
            tx = (int) (x == mbrLeft ? x + EDGE : x - EDGE);
        }
        if (y != apY) {
            ty = (int) (y == mbrTop ? y + EDGE : y - EDGE);
        }
        apX = x;
        apY = y;
        return false;
    }
}
