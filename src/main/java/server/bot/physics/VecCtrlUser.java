package server.bot.physics;

/**
 * v84 client CVecCtrlUser (vtable 0xb929e0, size 0x258) on top of the base engine: key sampling, ladder/rope grab and
 * climb, fall damage, jump / down-jump rules, stat to shoe. One updateActive() = one 30 ms step; the caller sets
 * {@link #keys} and {@link #ctx} before it.
 */
public class VecCtrlUser extends VecCtrl {
    public static final int LEFT = 1, RIGHT = 2, UP = 4, DOWN = 8;
    public static final int STEP_MS = 30;
    /** Climb step per tick, px: the client's fmul at 0xa1436c reads 3.0 at 0xb44968 and no speed stat, so haste climbs no faster. */
    public static final double CLIMB_BASE = 3.0;
    /** Owner client's config.ini LadderSpeed. */
    public static final double LADDER_SPEED = 1.3;
    public static final int DOWN_JUMP_RANGE = 600;

    /** Facts the client reads from CUserLocal / avatar / field flags; the bot fills what applies. */
    public static final class Ctx {
        public boolean immovable, attractMove, ridingA, ridingB, reverseKeys, inputBlocked, prone;
        public boolean noFallDamageField, flagJumpBlock, fieldLimitJump, fieldLimitDownJump, limitException;
        public boolean isLocalUser = true;
        /** avatar one-time action (attack, skill), -1 when none */
        public int oneTimeAction = -1;
    }

    public final Ctx ctx = new Ctx();
    public int keys;
    public int freeFallTicks;
    public boolean userFlyingSkill;
    public long lastSwimJumpMs = Long.MIN_VALUE / 2;
    private VecSpace.Fh downJumpFh;
    /** The side he jumped off his last rope to ([user+0x2bbc]); his pet leaves the rope that way. */
    int ropeJump;

    public VecCtrlUser(VecSpace space, Owner owner) {
        super(space, owner);
    }

    protected void setDamaged(int dmg, int vx, int vy) { }

    static int round(double v) { return (int) (v < 0 ? v - 0.499999999 : v + 0.5); }

    @Override public boolean isUserFlying() {
        return field.mapType == 2 && (!field.needSkillForFly || userFlyingSkill);
    }

    /** 0xa13b2b */
    @Override protected int beginUpdateActive() {
        int t = super.beginUpdateActive();
        freeFallTicks = aplVy < c.fallSpeed ? 0 : freeFallTicks + 1;
        return t;
    }

    /** 0xa14459 */
    public boolean isAbleToClimb() {
        return ctx.oneTimeAction <= -1 && !isUserFlying();
    }

    protected VecSpace.Ladder findLadder(int x1, int y1, int x2, int y2) { return space.getLadderOrRope(x1, y1, x2, y2); }

    protected double climbStep() { return CLIMB_BASE * LADDER_SPEED; }

    /** 0xa1429a: one climb tick. */
    void workLadderOrRope() {
        if (jumpNext) {
            jump();
            ropeJump = inputX;
        }
        if (impactNext) impact();
        if (fallDownNext) fallDown();
        if (wingsNext) wings();
        if (ladder != null) {
            apY += inputY * climbStep();
            if (inputY < 0 && apY < ladder.y1) {
                if (ladder.uf != 0) { // Map.wz uf: it leads up onto a floor; without it he hangs at the top
                    apY = ladder.y1 - 5;
                    onAttachedObjectChanged(null, null, 0);
                } else {
                    apY = ladder.y1;
                }
            } else if (inputY > 0 && apY > ladder.y2) {
                apY = ladder.y2 + 1;
                onAttachedObjectChanged(null, null, 0);
            }
        }
        makeContinuousMovePath(STEP_MS);
    }

    /** 0xa13b6e: sample input, run base work, grab ladders. */
    @Override protected boolean workUpdateActive(int t) {
        if (ctx.immovable) {
            setInput(0, 0);
            return super.workUpdateActive(t);
        }
        int ix = 0, iy = 0;
        if (ctx.attractMove) {
            // 0x99b044 supplies the pair; not ported
        } else if (ctx.oneTimeAction > -1) {
            if (ctx.prone ? ctx.oneTimeAction == 0x14 : ctx.oneTimeAction == 0x20) iy = 1;
        } else {
            ix = ((keys & RIGHT) != 0 ? 1 : 0) - ((keys & LEFT) != 0 ? 1 : 0);
            iy = ((keys & DOWN) != 0 ? 1 : 0) - ((keys & UP) != 0 ? 1 : 0);
            if (ctx.reverseKeys) { ix = -ix; iy = -iy; }
            if (ctx.inputBlocked) { ix = 0; iy = 0; }
        }
        setInput(ix, iy);
        if (ladder != null) {
            workLadderOrRope();
            return true;
        }
        super.workUpdateActive(t);
        if (ctx.ridingA && !ctx.ridingB) return true;
        if (inputY == 0 || !isAbleToClimb()) return true;
        if (pfh == null) {
            if (apVy > 0.0 && inputY < 0) {
                VecSpace.Ladder l = findLadder(round(aplX), round(aplY), round(apX), round(apY));
                if (l != null) {
                    apVx = 0;
                    apVy = 0;
                    apX = l.x;
                    onAttachedObjectChanged(null, l, 0);
                }
            }
        } else if (inputY < 0) {
            int x = round(apX), y = round(apY);
            VecSpace.Ladder l = findLadder(x, y - 20, x, y);
            if (l != null) {
                apVx = 0;
                apVy = 0;
                apX = l.x;
                apY = Math.min(l.y2, (int) apY);
                onAttachedObjectChanged(null, l, 0);
            }
        } else {
            int x = round(apX), y = round(apY);
            VecSpace.Ladder l = findLadder(x, y, x, y + 10);
            if (l != null && y <= l.y1 && l.y1 <= y + 10) {
                apVx = 0;
                apVy = 0;
                apX = l.x;
                apY = l.y1;
                onAttachedObjectChanged(null, l, 0);
            }
        }
        return true;
    }

    /** 0xa137f8: fall damage on landing, then the base attach. */
    @Override protected void onAttachedObjectChanged(VecSpace.Fh f, VecSpace.Ladder l, int t) {
        if (f != null && isFreeFalling() && freeFallTicks > fallTickLimit(c.fallSpeed) && !ctx.noFallDamageField && ctx.isLocalUser) {
            setDamaged(fallDamage(freeFallTicks, field.mapType == 2), (moveAction & 1) != 0 ? -270 : 270, -270);
        }
        super.onAttachedObjectChanged(f, l, t);
    }

    public static int fallTickLimit(double fallSpeed) { return (int) (600000.0 / fallSpeed * 0.0333333); }

    public static int fallDamage(int ticks, boolean flyMap) {
        int d = Math.max(1, 36 - 336 / (ticks - 18));
        return flyMap ? d * 200 : d;
    }

    /** Key edge for jump (function key 0x35 handler): down held (after reverse) goes to the down-jump. */
    public boolean onJumpKey(int keys, long nowMs) {
        boolean down = (keys & DOWN) != 0;
        if (ctx.reverseKeys) down = !down;
        return down ? tryDownJump() : tryJump(nowMs);
    }

    /** 0x983f0e */
    public boolean tryJump(long nowMs) {
        if (ctx.immovable || ctx.flagJumpBlock || ctx.oneTimeAction > -1 || ctx.attractMove) return false;
        if (ctx.fieldLimitJump && !ctx.limitException) return false;
        if (isSwimming() || isUserFlying()) {
            if (nowMs - lastSwimJumpMs < 300) return false;
            lastSwimJumpMs = nowMs;
        }
        jumpNext = true;
        return true;
    }

    /** 0x984083; the foothold must exist under him within 600 px and not at his own level. */
    public boolean tryDownJump() {
        if (ctx.fieldLimitDownJump && !ctx.limitException) return false;
        if (ctx.immovable || ctx.flagJumpBlock || ctx.attractMove || ctx.oneTimeAction > -1 || downJumpFh != null) return false;
        if (pfh == null || pfh.forbidFallDown) return false;
        if (!downJumpFloor(space, pfh, round(apX), round(apY))) return false;
        downJumpFh = pfh;
        return true;
    }

    /** Whether a down-jump from foothold pfh at (x, y) finds a floor to fall to. */
    public static boolean downJumpFloor(VecSpace space, VecSpace.Fh pfh, int x, int y) {
        int[] out = new int[1];
        VecSpace.Fh f = space.getFootholdAbove(x, y + 300, out, Integer.MIN_VALUE);
        if (f == null || f == pfh) f = space.getFootholdUnderneath(x, y + 300, out, y + DOWN_JUMP_RANGE, 1);
        return f != null && !(y - 5 < out[0] && out[0] < y + 5);
    }

    /** 0x986406: the pending down-jump becomes FallDownNext once per CUserLocal update. */
    public void flushDownJump() {
        if (downJumpFh != null) {
            setFallDownNext(downJumpFh);
            setMovePathAttribute(0xe);
            downJumpFh = null;
        }
    }

    /** SetShoeAttr 0x984fe3 (not mounted): speed and jump percent to the CAttrShoe walk fields. */
    public static void applyStats(Shoe s, int speedPct, int jumpPct) {
        s.walkSpeed = s.swimSpeedH = s.swimSpeedV = s.flySpeed = Math.min(speedPct, 140) * 0.01;
        s.walkJump = Math.max(80, Math.min(123, jumpPct)) * 0.01;
    }

    /** 0xa1334e is virtualized and unreadable: positions are not truncated here. */
    @Override protected void endUpdateActive() { }
}
