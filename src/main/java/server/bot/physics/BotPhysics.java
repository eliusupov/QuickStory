package server.bot.physics;

import server.bot.BotCache;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.maps.MapleMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client movement physics for one bot: the v84 client's CVecCtrlUser (VecCtrlUser on VecSpace, one 30 ms step per tick)
 * behind the key / state API the bot uses.
 * Not thread safe; one instance per bot.
 */
public final class BotPhysics {
    public static final int LEFT = 1, RIGHT = 2, UP = 4, DOWN = 8, JUMP = 16;
    public static final int STAND = 0, WALK = 1, FALL = 2, PRONE = 3, LADDER = 4, ROPE = 5, SWIM = 6;

    public static final int TICK_MS = VecCtrlUser.STEP_MS;
    private static final int SPAWN_SNAP = 30;
    private static final int KNOCK_SETTLE_MS = 600; // a knockback's 270 ms flight and the slide after it are over by then

    private static final Logger log = LoggerFactory.getLogger(BotPhysics.class);
    private static final ConcurrentHashMap<Integer, Optional<Field>> FIELDS = new ConcurrentHashMap<>();
    private static final VecSpace.Constants CONSTANTS = constants();

    /** Physics.img in px/s and px/s^2, for the route planner. */
    public static final double WALK_PX_S = CONSTANTS.walkSpeed, JUMP_PX_S = CONSTANTS.jumpSpeed, GRAVITY_PX_S2 = CONSTANTS.gravityAcc, FALL_PX_S = CONSTANTS.fallSpeed;
    /** Deceleration of a walker with no key held on flat ground (walkDrag / shoe mass), px/s^2. */
    public static final double BRAKE_PX_S2 = CONSTANTS.walkDrag / new VecCtrl.Shoe().mass;
    /** A key against his drift in the air slows him by 2 x floatDrag2 / shoe mass (CalcFloat), px/s^2. */
    public static final double AIR_BRAKE_PX_S2 = 2 * CONSTANTS.floatDrag2 / new VecCtrl.Shoe().mass;

    // the whole-number constants come from Physics.img, the decimal ones (written with commas in the wz xml) keep the Constants defaults
    private static VecSpace.Constants constants() {
        VecSpace.Constants c = new VecSpace.Constants();
        Data p = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Physics.img");
        c.walkForce = DataTool.getDouble(p.getChildByPath("walkForce"));
        c.walkSpeed = DataTool.getDouble(p.getChildByPath("walkSpeed"));
        c.walkDrag = DataTool.getDouble(p.getChildByPath("walkDrag"));
        c.gravityAcc = DataTool.getDouble(p.getChildByPath("gravityAcc"));
        c.fallSpeed = DataTool.getDouble(p.getChildByPath("fallSpeed"));
        c.jumpSpeed = DataTool.getDouble(p.getChildByPath("jumpSpeed"));
        return c;
    }

    /** Immutable physical space of one map, shared by all bots on it. */
    public static final class Field {
        public final VecSpace space;
        public final boolean swim;
        final double slip; // info/fs: ground friction factor, 1 = normal, 0.2 = ice

        /** fh rows: id, x1, y1, x2, y2, prev, next. ladder rows: x, y1, y2, isLadder(1/0). vr: VRLeft, VRRight or null. */
        public static Field of(int[][] fhs, int[][] ladders, boolean swim, double slip, int[] vr) {
            int[][] rows = new int[fhs.length][];
            for (int i = 0; i < fhs.length; i++) {
                int[] f = fhs[i];
                rows[i] = new int[]{f[0], f[1], f[2], f[3], f[4], f[5], f[6], 0, 0, 0, 0, 0, 0};
            }
            int[][] lr = new int[ladders.length][];
            for (int i = 0; i < ladders.length; i++) {
                lr[i] = new int[]{ladders[i][3], ladders[i][3], ladders[i][0], ladders[i][1], ladders[i][2], 0};
            }
            VecSpace.Info info = new VecSpace.Info();
            info.swim = swim;
            info.fs = slip == 1.0 ? 0 : slip;
            if (vr != null) {
                info.vrLimit = true;
                info.vrLeft = vr[0];
                info.vrRight = vr[1];
            }
            return new Field(new VecSpace(rows, lr, info, CONSTANTS, null), swim, slip);
        }

        private Field(VecSpace space, boolean swim, double slip) {
            this.space = space;
            this.swim = swim;
            this.slip = slip;
        }

        /** Whether a walker can stand at x, short of the map's side walls. */
        public boolean reaches(int x) {
            return x > space.mbrLeft && x < space.mbrRight;
        }
    }

    /** Null when the map cannot be simulated: fly maps and unreadable ones (the bot then replays the owner's moves). */
    public static Field forMap(MapleMap map) {
        return BotCache.get(FIELDS, map.getId(), id -> {
            try {
                return Optional.ofNullable(load(id));
            } catch (Exception e) {
                log.warn("Bot physics cannot read map {}: {}", id, e.toString());
                return Optional.empty();
            }
        }).orElse(null);
    }

    static Field load(int mapId) {
        Data img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData(name(mapId));
        if (DataTool.getIntConvert("info/fly", img, 0) == 1) {
            return null;
        }
        VecSpace.Info info = new VecSpace.Info();
        info.swim = DataTool.getIntConvert("info/swim", img, 0) == 1;
        Data fsData = img.getChildByPath("info/fs");
        // every fs in Map.wz is 0.2, but the server's number parser reads "0.2" as 0 with USE_UNITPRICE_WITH_COMMA
        double fs = fsData == null ? 0 : ((Number) fsData.getData()).doubleValue();
        info.fs = fsData == null ? 0 : fs > 0 && fs < 1 ? fs : 0.2;
        info.vrLimit = DataTool.getIntConvert("info/VRLimit", img, 0) != 0;
        info.vrLeft = DataTool.getIntConvert("info/VRLeft", img, 0);
        info.vrRight = DataTool.getIntConvert("info/VRRight", img, 0);
        info.vrTop = DataTool.getIntConvert("info/VRTop", img, 0);
        info.vrBottom = DataTool.getIntConvert("info/VRBottom", img, 0);
        String link = DataTool.getString(img.getChildByPath("info/link"), "");
        if (!link.isEmpty()) {
            img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData(name(Integer.parseInt(link)));
        }
        List<int[]> fhs = new ArrayList<>();
        for (Data root : img.getChildByPath("foothold")) {
            for (Data cat : root) {
                for (Data d : cat) {
                    fhs.add(new int[]{Integer.parseInt(d.getName()), DataTool.getInt(d.getChildByPath("x1")),
                            DataTool.getInt(d.getChildByPath("y1")), DataTool.getInt(d.getChildByPath("x2")),
                            DataTool.getInt(d.getChildByPath("y2")), DataTool.getInt(d.getChildByPath("prev")),
                            DataTool.getInt(d.getChildByPath("next")), Integer.parseInt(root.getName()), Integer.parseInt(cat.getName()),
                            DataTool.getIntConvert("drag", d, 0), DataTool.getIntConvert("force", d, 0),
                            DataTool.getIntConvert("forbidFallDown", d, 0), DataTool.getIntConvert("cantThrough", d, 0)});
                }
            }
        }
        List<int[]> ropes = new ArrayList<>();
        Data ropeData = img.getChildByPath("ladderRope");
        if (ropeData != null) {
            for (Data rp : ropeData) {
                int sn = Integer.parseInt(rp.getName());
                while (ropes.size() < sn) {
                    ropes.add(new int[6]);
                }
                ropes.set(sn - 1, new int[]{DataTool.getIntConvert("l", rp, 0), DataTool.getIntConvert("uf", rp, 0), DataTool.getInt(rp.getChildByPath("x")),
                        DataTool.getInt(rp.getChildByPath("y1")), DataTool.getInt(rp.getChildByPath("y2")), DataTool.getIntConvert("page", rp, 0)});
            }
        }
        return new Field(new VecSpace(fhs.toArray(new int[0][]), ropes.toArray(new int[0][]), info, CONSTANTS, null), info.swim, info.fs == 0 ? 1.0 : info.fs);
    }

    private static String name(int id) {
        return "Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img";
    }

    private static final class ShoeOwner implements VecCtrl.Owner {
        final VecCtrl.Shoe shoe = new VecCtrl.Shoe();

        @Override
        public int getType() {
            return 1;
        }

        @Override
        public int onResolveMoveAction(int inputX, int inputY, int action, VecCtrl vc) {
            return action;
        }

        @Override
        public void onPageZMassChanged(VecCtrl vc) {
        }

        @Override
        public VecCtrl.Shoe getShoe() {
            return shoe;
        }
    }

    static final class User extends VecCtrlUser {
        final VecCtrl.Shoe ownShoe;
        int landedFallMs, jumpVy;
        boolean downJumped;

        User(VecSpace space, ShoeOwner owner) {
            super(space, owner);
            ownShoe = owner.shoe;
        }

        @Override
        protected void setMovePathAttribute(int attr) {
            if (attr == 1) {
                jumpVy = (int) Math.round(apVy);
            } else if (attr == 0xe) {
                downJumped = true;
            }
        }

        @Override
        protected void onAttachedObjectChanged(VecSpace.Fh f, VecSpace.Ladder l, int t) {
            if (f != null && isFreeFalling()) {
                landedFallMs = freeFallTicks * TICK_MS;
            }
            super.onAttachedObjectChanged(f, l, t);
        }

    }

    private final Field f;
    private final User u;
    private boolean facingRight = true, hurt;
    public static final int MAX_SPEED_STAT = 140, MAX_JUMP_STAT = 123; // the client's caps
    private int acc, prevInput, input, speedStat = 100, jumpStat = 100;
    private long clockMs;

    public BotPhysics(Field field) {
        f = field;
        u = new User(field.space, new ShoeOwner());
        u.ctx.isLocalUser = false;
        VecCtrlUser.applyStats(u.ownShoe, speedStat, jumpStat);
    }

    private static final java.util.Map<Double, Double> BRAKE_ON = new java.util.concurrent.ConcurrentHashMap<>();

    /** What a walker with no key held loses per second on this map's floor: BRAKE_PX_S2 on a normal floor, the engine's own coast measured on a flat floor of the same friction on ice. */
    public double brakePxS2() {
        return f.slip == 1.0 ? BRAKE_PX_S2 : BRAKE_ON.computeIfAbsent(f.slip, BotPhysics::measureBrake);
    }

    private static double measureBrake(double slip) {
        BotPhysics p = new BotPhysics(Field.of(new int[][]{{1, -3000, 0, 3000, 0, 0, 0}}, new int[0][], false, slip, null));
        p.place(0, 0);
        for (int i = 0; i < 100; i++) {
            p.step(TICK_MS, RIGHT);
        }
        double v = p.hspeedPxPerSec();
        int x0 = p.xi();
        for (int i = 0; i < 4000 && Math.abs(p.hspeedPxPerSec()) > 1; i++) {
            p.step(TICK_MS, 0);
        }
        int dist = p.xi() - x0;
        return dist > 0 ? v * v / (2 * dist) : BRAKE_PX_S2;
    }

    /** Puts the bot at (px, py); he falls if that is above a foothold, and is set on the foothold if it is up to SPAWN_SNAP px under one. */
    public void place(double px, double py) {
        int xi = (int) Math.round(px), yi = (int) Math.round(py);
        int[] cy = new int[1];
        VecSpace.Fh under = f.space.getFootholdUnderneath(xi, yi, cy, f.space.mbrBottom, 1);
        int y = yi;
        boolean ground = under != null && cy[0] - y < 1;
        for (int up = 1; !ground && up <= SPAWN_SNAP; up++) { // a portal a few px under the floor still stands on it, even with another floor far below
            int[] sy = new int[1];
            VecSpace.Fh snap = f.space.getFootholdUnderneath(xi, yi - up, sy, yi, 1);
            if (snap != null) {
                under = snap;
                y = cy[0] = sy[0];
                ground = true;
            }
        }
        u.ladder = null;
        u.impactNext = false;
        u.jumpNext = false;
        u.fallDownNext = false;
        u.flushDownJump();
        u.setActive(true, xi, ground ? cy[0] : yi, 0, 0, 0, ground ? under : null);
        u.landedFallMs = u.jumpVy = 0;
        u.downJumped = false;
        u.freeFallTicks = 0;
        hurt = false;
        acc = 0;
    }

    /** The client's own-attack step (0x986447): `dx` px along the ground he stands on, onto a floor within 30 px up or down; false when there is none. */
    public boolean nudge(int dx) {
        int reach = Math.max(NUDGE_Y, Math.abs(dx)), x = xi() + dx, y = yi();
        int[] cy = new int[1];
        if (!onGround() || f.space.getFootholdUnderneath(x, y - reach, cy, y + reach, 1) == null) {
            return false;
        }
        place(x, cy[0]);
        return true;
    }

    private static final int NUDGE_Y = 30;

    /** Speed / jump stat in percent (100 = base; client caps 140 / 123). Slow debuffs and mounts just change these. */
    public void setStats(int speed, int jump) {
        speedStat = Math.max(0, Math.min(MAX_SPEED_STAT, speed));
        jumpStat = Math.max(0, Math.min(MAX_JUMP_STAT, jump));
        VecCtrlUser.applyStats(u.ownShoe, speedStat, jumpStat);
    }

    /** Stunned / seized / frozen: input is ignored, the body still falls and slides. */
    public void setImmobile(boolean immobile) {
        u.ctx.immovable = immobile;
    }

    /** SetDamaged's impulse in px/s through the client's Impact. False, nothing moved, on a rope or ladder. */
    public boolean knockback(double vxPxS, double vyPxS) {
        if (u.ladder != null || vxPxS == 0 && vyPxS == 0) {
            return false;
        }
        u.setImpactNext(vxPxS, vyPxS);
        u.impact();
        hurt = true;
        return true;
    }

    /** Where a knockback of (vx, vy) px/s would leave him: a copy of him takes it where he stands, holding `keys`; null while that copy is still in the air. */
    public java.awt.Point knockLanding(double vxPxS, double vyPxS, int keys) {
        BotPhysics p = new BotPhysics(f);
        p.setStats(speedStat, jumpStat);
        p.place(u.apX, u.apY);
        p.knockback(vxPxS, vyPxS);
        p.step(KNOCK_SETTLE_MS, keys);
        return p.onGround() ? new java.awt.Point(p.xi(), p.yi()) : null;
    }

    /** A skill's impulse in px/s through the client's Impact (Flash Jump); unlike a knockback it is no hurt state. */
    public void impulse(double vxPxS, double vyPxS) {
        u.setImpactNext(vxPxS, vyPxS);
        u.impact();
    }

    /** Ms spent at terminal fall speed before the last landing on a foothold (0 if none); cleared by the call. */
    public int takeFallMs() {
        int ms = u.landedFallMs;
        u.landedFallMs = 0;
        return ms;
    }

    /** Advances the simulation by dtMs (whole 30 ms client ticks are simulated, the rest carries over). */
    public void step(int dtMs, int keys) {
        input = u.ctx.immovable ? 0 : keys;
        if ((input & JUMP) != 0 && (prevInput & JUMP) == 0) {
            u.onJumpKey(input, clockMs);
        }
        prevInput = input;
        acc += dtMs;
        while (acc >= TICK_MS) {
            acc -= TICK_MS;
            clockMs += TICK_MS;
            tick();
        }
    }

    private void tick() {
        u.keys = input;
        if ((input & (LEFT | RIGHT)) == LEFT) {
            facingRight = false;
        } else if ((input & (LEFT | RIGHT)) == RIGHT) {
            facingRight = true;
        }
        u.flushDownJump();
        u.updateActive();
        if (u.pfh != null || u.ladder != null) {
            hurt = false;
        }
    }

    /** His controller, for what follows him. */
    User ctrl() { return u; }
    public int speedStat() { return speedStat; }
    public int jumpStat() { return jumpStat; }
    public double x() { return u.apX; }
    public double y() { return u.apY; }
    public int xi() { return (int) Math.round(u.apX); }
    public int yi() { return (int) Math.round(u.apY); }
    public double hspeedPxPerSec() { return u.ladder != null ? 0 : u.apVx; }
    public double vspeedPxPerSec() { return u.ladder != null ? (u.apY - u.aplY) * 1000.0 / TICK_MS : u.apVy; }
    public int foothold() { return u.pfh == null ? 0 : u.pfh.sn; }
    /** Map.wz ladderRope child name (1-based) of the rope or ladder he hangs on, 0 when off it. */
    public int ladderSn() { return u.ladder == null ? 0 : u.ladder.sn; }
    public boolean onGround() { return u.pfh != null; }
    public boolean facingRight() { return facingRight; }
    /** The keys of his last physics step. */
    public int input() { return input; }
    public boolean climbing() { return u.ladder != null; }
    public boolean hurt() { return hurt; }

    /** At the top end of a rope or ladder. */
    public boolean atTop() { return u.ladder != null && u.apY <= u.ladder.y1; }

    /** At a top end that leads onto no floor: only a hop gets him off. */
    public boolean heldAtTop() { return atTop() && u.ladder.uf == 0; }

    /** Floor to walk on dx px beside him, up or down a slope. */
    public boolean floorAt(int dx) {
        int x = xi() + dx, y = yi(), reach = 5 * Math.abs(dx);
        return f.reaches(x) && f.space.getFootholdUnderneath(x, y - reach, new int[1], y + reach, 1) != null;
    }

    /** Side key toward the side with more floor near the rope top (RIGHT on a tie): the hop flies about 50 px. */
    public int hopSide() {
        int x = xi(), y = yi(), left = 0, right = 0;
        int[] cy = new int[1];
        for (int d = 10; d <= 90; d += 20) {
            right += f.space.getFootholdUnderneath(x + d, y - 40, cy, y + 10, 1) != null ? 1 : 0;
            left += f.space.getFootholdUnderneath(x - d, y - 40, cy, y + 10, 1) != null ? 1 : 0;
        }
        return left > right ? LEFT : RIGHT;
    }

    public int state() {
        if (u.ladder != null) {
            return u.ladder.l != 0 ? LADDER : ROPE;
        }
        if (u.pfh == null) {
            return u.isSwimming() ? SWIM : FALL;
        }
        if (u.inputX != 0 && u.apVx != 0) {
            return WALK;
        }
        return u.inputX == 0 && u.inputY > 0 ? PRONE : STAND;
    }

    /** Fell below the map's bottom: the caller sends him to the map's return point, as the client does. */
    public boolean fellOut() { return u.apY > f.space.mbrBottom; }

    /** The jump speed (px/s, negative) of a jump that started since the last call, else 0. */
    public int takeJump() {
        int v = u.jumpVy;
        u.jumpVy = 0;
        return v;
    }

    /** True once after a down-jump started. */
    public boolean takeDownJump() {
        boolean d = u.downJumped;
        u.downJumped = false;
        return d;
    }
}
