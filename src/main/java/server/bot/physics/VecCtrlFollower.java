package server.bot.physics;

/** A CVecCtrl that follows a character and records its own move path: the pet and the flying summons. */
abstract class VecCtrlFollower extends VecCtrl {
    public final MovePath path = new MovePath();

    VecCtrlFollower(VecSpace space, Owner owner) {
        super(space, owner);
    }

    int fhField() {
        return pfh != null ? pfh.sn : ladder != null ? -ladder.sn : 0;
    }

    private void add(int type, int ms) {
        path.add(type, (int) apX, (int) apY, (int) apVx, (int) apVy, fhField(), moveAction, ms);
    }

    @Override protected void makeContinuousMovePath(int t) {
        add(0, t);
    }

    @Override protected void setMovePathAttribute(int attr) {
        add(attr, 0);
    }

    @Override protected void makeNewMovePathElem() {
        path.cut((int) apX, (int) apY, (int) apVx, (int) apVy, fhField(), moveAction);
    }

    /** Stands it at (x, y), on the floor there or falling to it. */
    public void place(int x, int y) {
        int[] cy = new int[1];
        VecSpace.Fh f = space.getFootholdUnderneath(x, y - 10, cy, y + 10, 1);
        setActive(true, x, f == null ? y : cy[0], 0, 0, 0, shoe().flyAcc > 0 ? null : f);
        path.restart((int) apX, (int) apY, fhField(), moveAction);
    }

    private Shoe shoe() {
        return owner.getShoe();
    }
}
