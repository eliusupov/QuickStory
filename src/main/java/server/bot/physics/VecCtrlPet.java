package server.bot.physics;

import java.util.concurrent.ThreadLocalRandom;

/**
 * v84 CVecCtrlPet (UpdateActive 0xa0b8bd, CollisionDetectWalk 0xa0c68f) and the pet's stances (0x720caf) for a single pet: it walks, jumps and
 * falls with the same physics and the same speed and jump as its owner (0x71fe52 copies his shoe), toward him until it is 80 px off.
 */
public final class VecCtrlPet extends VecCtrlFollower {
    static final int STOP = 80, LEASH_X = 450, LEASH_Y = 200, LEASH_DROP = 10, LEASH_FLOOR = 50, ROPE_MS = 200, SWIM_UP = 50, HUNGRY = 50;
    static final double WALL_AHEAD = 40;
    private static final int STEP_MS = MovePath.STEP_MS;

    private static final class Animal implements Owner {
        BotPhysics master;
        boolean hungry;
        int pose = 1;

        @Override public int getType() { return 3; }
        @Override public Shoe getShoe() { return master.ctrl().ownShoe; }
        @Override public void onPageZMassChanged(VecCtrl vc) { }

        @Override public int onResolveMoveAction(int ix, int iy, int action, VecCtrl vc) {
            int left = ix != 0 ? ix < 0 ? 1 : 0 : action & 1;
            if (vc.ladder != null && master.climbing()) {
                return 30 | (master.facingRight() ? 0 : 1);
            }
            if (vc.pfh == null) {
                return (vc.flyOrSwim() ? 12 : 6) | left;
            }
            return (ix != 0 ? 2 : hungry ? 24 : pose == 1 ? 4 : 22) | left;
        }
    }

    private final Animal pet;
    private final int[] standMs;
    private int animMs, animStance = -1;
    private int ropeMs, want, lastX;
    private boolean rest;
    private double ownerX, ownerY;
    public int sweep; // the side of the drop it goes for, 0: none

    /** `standMs`: the length of the pet's stand0 and stand1 animations; a new one is drawn when one ends. */
    public VecCtrlPet(VecSpace space, BotPhysics master, int[] standMs, int x, int y) {
        super(space, new Animal());
        pet = (Animal) owner;
        pet.master = master;
        this.standMs = standMs;
        place(x, y);
        lastX = (int) apX;
    }

    public void master(BotPhysics m) {
        pet.master = m;
    }

    public void hungry(int fullness) {
        pet.hungry = fullness <= HUNGRY;
    }

    /** One 30 ms step. */
    public void step() {
        VecCtrlUser m = pet.master.ctrl();
        if (rest && sweep == 0 && m.apX == ownerX && m.apY == ownerY && m.ladder == null) { // nothing changed since a step that left it standing
            makeContinuousMovePath(STEP_MS);
        } else {
            ownerX = m.apX;
            ownerY = m.apY;
            if (decide(m)) {
                updateActive();
            }
            rest = pfh != null && rpV == 0 && inputX == 0 && !jumpNext;
        }
        animate();
    }

    /** The client's stand animation ran out: one of the two stands at random (0x720839). */
    private void animate() {
        int a = moveAction >> 1;
        if (a != 2 && a != 11) {
            animStance = -1;
            return;
        }
        if (a != animStance) {
            animStance = a;
            animMs = standMs[a == 2 ? 0 : 1];
        }
        animMs -= STEP_MS;
        if (animMs <= 0) {
            pet.pose = 1 + ThreadLocalRandom.current().nextInt(2);
            moveAction = pet.onResolveMoveAction(0, 0, moveAction, this);
            animStance = -1;
        }
    }

    /** The keys of this step; false when it climbs, which is the whole step. */
    private boolean decide(VecCtrlUser m) {
        if (m.ladder != null && ladder != null) {
            apVx = apVy = 0;
            climb(m);
            return false;
        }
        if (m.ladder != null) { // onto his back, wherever it was
            apX = m.apX;
            apY = m.apY;
            apVx = m.apVx;
            apVy = m.apVy;
            setMovePathAttribute(5);
            onAttachedObjectChanged(null, m.ladder, 0);
            ropeMs = 0;
            return true;
        }
        if (ladder != null) {
            ropeMs += STEP_MS;
            if (ropeMs < ROPE_MS) {
                climb(m);
                return false;
            }
            setInput(m.ropeJump, 0); // 0: it falls along the rope, still on it, until a floor
            jumpNext = true;
            return true;
        }
        boolean swim = isSwimming();
        if (pfh == null && !swim) {
            return true;
        }
        int ox = (int) m.apX, oy = (int) m.apY, x = (int) apX, y = (int) apY;
        if (ox < x - LEASH_X || ox >= x + LEASH_X || oy < y - LEASH_Y || oy >= y + LEASH_Y) {
            leash(ox, oy, swim);
            return true;
        }
        if (!swim && inputX != 0) {
            VecSpace.Fh wall = ahead(pfh, inputX, rpPos, WALL_AHEAD);
            if (wall != null && wall.uvx <= 0 && wall.uvy * inputX < 0) {
                VecSpace.Fh n = inputX < 0 ? pfh.prev : pfh.next;
                boolean atWall = n != null && n.uvx <= 0 && n.uvy * inputX < 0 && (inputX < 0 ? rpPos < 1 : rpPos > pfh.len - 1);
                if (!atWall) {
                    jumpNext = true;
                    return true;
                }
                setInput(-inputX, 0);
            }
        }
        if (swim && apY - oy > SWIM_UP) {
            jumpNext = true;
        } else if (pfh != null && pfh.zMass != m.zmass && oy < apY && m.zmass < space.massCount() && apX > space.massRangeLow(m.zmass) && apX < space.massRangeHigh(m.zmass)) {
            if (want == 0) { // he is on a platform above: it jumps for it
                setInput(ox == apX ? pet.master.facingRight() ? 1 : -1 : ox > apX ? 1 : -1, 0);
            }
            want = 0;
            jumpNext = true;
            return true;
        }
        int d = Math.abs((int) (ox - apX));
        want = d < STOP ? 0 : d > STOP ? ox < apX ? -1 : 1 : want;
        if (sweep != 0) {
            want = sweep;
        }
        setInput(want, 0);
        return true;
    }

    /** Too far: 10 px over his spot, if there is a floor within 50 px of him there. */
    private void leash(int ox, int oy, boolean swim) {
        int[] cy = {oy - LEASH_DROP};
        if (!swim) {
            space.getFootholdUnderneath(ox, oy - LEASH_DROP, cy, Integer.MAX_VALUE, 1);
        }
        if (oy < cy[0] - LEASH_FLOOR || oy >= cy[0] + LEASH_FLOOR) {
            return;
        }
        pfh = null;
        apX = ox;
        apY = oy - LEASH_DROP;
        apVx = apVy = 0;
        setMovePathAttribute(3);
        setMovePathAttribute(4);
    }

    /** 0xa0c4bd: the owner's keys on the same rope, at the speed the client ships with (the recorded pets lag behind the faster owner). */
    private void climb(VecCtrlUser m) {
        inputX = m.inputX;
        inputY = m.inputY;
        moveAction = pet.onResolveMoveAction(0, 0, moveAction, this);
        apY += inputY * VecCtrlUser.CLIMB_BASE;
        if (inputY < 0 && apY < ladder.y1) {
            apY = ladder.uf != 0 ? ladder.y1 - 5 : ladder.y1;
            if (ladder.uf != 0) {
                onAttachedObjectChanged(null, null, 0);
            }
        } else if (inputY > 0 && apY > ladder.y2) {
            apY = ladder.y2 + 1;
            onAttachedObjectChanged(null, null, 0);
        }
        makeContinuousMovePath(STEP_MS);
    }

    /** 0xa8f050: the foothold `dist` px along the way, or the wall or end (null) before it. */
    private static VecSpace.Fh ahead(VecSpace.Fh f, int dir, double pos, double dist) {
        double left = dist - (dir > 0 ? f.len - pos : pos);
        while (left > 0) {
            f = dir > 0 ? f.next : f.prev;
            if (f == null || f.uvx <= 0) {
                return f;
            }
            left -= f.len;
        }
        return f;
    }

    /** At a wall, or a drop that is not the edge of his own platform: it jumps, or half the time walks off when he is below. */
    @Override protected boolean collisionDetectWalk(double cPos, double cV, int[] t) {
        double d = rpPos - cPos;
        VecSpace.Fh f = pfh;
        boolean off = d < 0 && rpPos < 0 || d > 0 && rpPos > f.len;
        if (!off) {
            return super.collisionDetectWalk(cPos, cV, t);
        }
        VecSpace.Fh n = d < 0 ? f.prev : f.next;
        if (n != null && n.uvx > 0) {
            return super.collisionDetectWalk(cPos, cV, t);
        }
        VecCtrlUser m = pet.master.ctrl();
        if (n != null && n.uvy * d > 0 && m.zmass == zmass) {
            int lo = space.massRangeLow(f.zMass), hi = space.massRangeHigh(f.zMass), in = hi - lo > 40 ? 20 : 0;
            if (d < 0 ? lo + in < f.x1 : hi - in > f.x2) {
                return super.collisionDetectWalk(cPos, cV, t);
            }
        }
        if (m.apY > apY && ThreadLocalRandom.current().nextBoolean()) {
            return super.collisionDetectWalk(cPos, cV, t);
        }
        rpPos = cPos;
        rpV = cV;
        jumpNext = true;
        return false;
    }
}
