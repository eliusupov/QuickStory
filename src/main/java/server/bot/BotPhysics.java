package server.bot;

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
 * Client movement physics for one bot, ported from HeavenClient (github.com/ryantpayton/HeavenClient, AGPL-3.0):
 * Gameplay/Physics/Physics.cpp (move_normal, move_swimming), FootholdTree.cpp (update_fh, limit_movement, get_wall,
 * get_fhid_below), Foothold.cpp (slope, ground_below), PhysicsObject.h, Character/PlayerStates.cpp and
 * Player.cpp (states, forces, knockback in damage()), Gameplay/Stage.cpp + MapleMap/MapInfo.cpp (ladder grab, felloff).
 * HeavenClient hard-codes its tuning per 8 ms tick; here the speed, gravity, jump and fall values come from
 * Map.wz/Physics.img, and the force/drag shape is kept so the terminal speeds equal the wz ones.
 * Units: px and px per 8 ms tick. Not thread safe; one instance per bot. No allocation per step.
 */
final class BotPhysics {
    static final int LEFT = 1, RIGHT = 2, UP = 4, DOWN = 8, JUMP = 16;
    static final int STAND = 0, WALK = 1, FALL = 2, PRONE = 3, LADDER = 4, ROPE = 5, SWIM = 6;

    static final int TICK_MS = 8;
    private static final double DT = TICK_MS / 1000.0;
    private static final double FRICTION = 0.5, SLOPEFACTOR = 0.1, GROUNDSLIP = 3.0;
    private static final double SWIMFRICTION = 0.08;
    private static final int CLIMB_COOLDOWN_MS = 1000;
    private static final int SPAWN_SNAP = 30;
    private static final double DOWN_JUMP_PX_S = 196; // client-truth.log, 3 down-jumps: a 10 px hop, vy -76 / -16 after 60 / 90 ms
    private static final double WALK_FORCE_RATIO = (FRICTION + SLOPEFACTOR) / GROUNDSLIP;

    private static final Logger log = LoggerFactory.getLogger(BotPhysics.class);
    private static final ConcurrentHashMap<Integer, Optional<Field>> FIELDS = new ConcurrentHashMap<>();

    // Physics.img, in px per tick (speeds) and px per tick^2 (gravity)
    private static final double GRAV, FALL_MAX, JUMP_V, WALK_V, SLIP_V, SWIM_V;
    /** The same values in px/s and px/s^2, for the route planner. */
    static final double WALK_PX_S, JUMP_PX_S, GRAVITY_PX_S2, FALL_PX_S;

    static {
        Data p = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Physics.img");
        GRAV = DataTool.getDouble(p.getChildByPath("gravityAcc")) * DT * DT;
        FALL_MAX = DataTool.getDouble(p.getChildByPath("fallSpeed")) * DT;
        JUMP_V = DataTool.getDouble(p.getChildByPath("jumpSpeed")) * DT;
        WALK_V = DataTool.getDouble(p.getChildByPath("walkSpeed")) * DT;
        SLIP_V = DataTool.getDouble(p.getChildByPath("slipSpeed")) * DT;
        SWIM_V = DataTool.getDouble(p.getChildByPath("swimSpeed")) * DT;
        WALK_PX_S = DataTool.getDouble(p.getChildByPath("walkSpeed"));
        JUMP_PX_S = DataTool.getDouble(p.getChildByPath("jumpSpeed"));
        GRAVITY_PX_S2 = DataTool.getDouble(p.getChildByPath("gravityAcc"));
        FALL_PX_S = DataTool.getDouble(p.getChildByPath("fallSpeed"));
    }

    /** Immutable foothold + ladder data of one map, shared by all bots on it. Arrays are indexed by foothold id; id 0 = none. */
    static final class Field {
        private static final int BUCKET_SHIFT = 6;
        final boolean swim;
        final double slip; // info/fs: ground friction factor, 1 = normal, 0.2 = ice
        private final boolean[] wall;
        private final int[] x1, y1, x2, y2, l, r, prev, next;
        private final double[] slope;
        private final int[][] buckets;
        private final int minX, wallL, wallR, borderTop, borderBottom;
        private final int[] lx, ly1, ly2;
        private final boolean[] lIsLadder;

        /** fh rows: id, x1, y1, x2, y2, prev, next. ladder rows: x, y1, y2, isLadder(1/0). vr: VRLeft, VRRight or null. */
        static Field of(int[][] fhs, int[][] ladders, boolean swim, double slip, int[] vr) {
            return new Field(fhs, ladders, swim, slip, vr);
        }

        private Field(int[][] fhs, int[][] ladders, boolean swim, double slip, int[] vr) {
            this.swim = swim;
            this.slip = slip;
            int max = 0;
            for (int[] f : fhs) {
                max = Math.max(max, f[0]);
            }
            int n = max + 1;
            wall = new boolean[n];
            x1 = new int[n]; y1 = new int[n]; x2 = new int[n]; y2 = new int[n];
            l = new int[n]; r = new int[n]; prev = new int[n]; next = new int[n];
            slope = new double[n];
            int leftw = 30000, rightw = -30000, botb = -30000, topb = 30000, lowX = 30000, highX = -30000;
            for (int[] f : fhs) {
                int id = f[0];
                x1[id] = f[1]; y1[id] = f[2]; x2[id] = f[3]; y2[id] = f[4]; prev[id] = f[5]; next[id] = f[6];
                l[id] = Math.min(f[1], f[3]);
                r[id] = Math.max(f[1], f[3]);
                wall[id] = f[1] == f[3];
                slope[id] = wall[id] ? 0.0 : (double) (f[4] - f[2]) / (f[3] - f[1]);
                leftw = Math.min(leftw, l[id]);
                rightw = Math.max(rightw, r[id]);
                botb = Math.max(botb, Math.max(f[2], f[4]));
                topb = Math.min(topb, Math.min(f[2], f[4]));
                if (!wall[id]) {
                    lowX = Math.min(lowX, l[id]);
                    highX = Math.max(highX, r[id]);
                }
            }
            minX = lowX;
            int count = fhs.length == 0 ? 1 : ((highX - lowX) >> BUCKET_SHIFT) + 1;
            List<List<Integer>> tmp = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                tmp.add(new ArrayList<>());
            }
            for (int[] f : fhs) {
                if (!wall[f[0]]) {
                    for (int b = (l[f[0]] - minX) >> BUCKET_SHIFT; b <= (r[f[0]] - minX) >> BUCKET_SHIFT; b++) {
                        tmp.get(b).add(f[0]);
                    }
                }
            }
            buckets = new int[count][];
            for (int i = 0; i < count; i++) {
                buckets[i] = tmp.get(i).stream().mapToInt(Integer::intValue).toArray();
            }
            int wl = leftw + 25, wr = rightw - 25;
            if (vr != null) {
                wl = Math.max(wl, vr[0]);
                wr = Math.min(wr, vr[1]);
            }
            wallL = wl;
            wallR = wr;
            borderTop = topb - 300;
            borderBottom = botb + 100;
            lx = new int[ladders.length]; ly1 = new int[ladders.length]; ly2 = new int[ladders.length];
            lIsLadder = new boolean[ladders.length];
            for (int i = 0; i < ladders.length; i++) {
                lx[i] = ladders[i][0]; ly1[i] = ladders[i][1]; ly2[i] = ladders[i][2]; lIsLadder[i] = ladders[i][3] == 1;
            }
        }

        /** Whether a walker can stand at x, short of the map's side walls. */
        boolean reaches(int x) {
            return x > wallL && x < wallR;
        }

        double groundBelow(int id, double x) {
            if (id == 0) {
                return Double.NaN;
            }
            return wall[id] || y1[id] == y2[id] ? y1[id] : slope[id] * (x - x1[id]) + y1[id];
        }

        /** Nearest foothold under (fx, fy), 0 when none. */
        int fhBelow(double fx, double fy) {
            int b = ((int) fx - minX) >> BUCKET_SHIFT;
            if (fx < minX || b >= buckets.length) {
                return 0;
            }
            int ret = 0;
            double comp = borderBottom;
            int x = (int) fx;
            for (int id : buckets[b]) {
                if (l[id] <= x && x <= r[id]) {
                    double yc = groundBelow(id, fx);
                    if (comp >= yc && yc >= fy) {
                        comp = yc;
                        ret = id;
                    }
                }
            }
            return ret;
        }

        private boolean blocking(int id, int lo, int hi) {
            return id != 0 && wall[id] && Math.min(y1[id], y2[id]) <= hi && lo <= Math.max(y1[id], y2[id]);
        }

        double wallAt(int cur, boolean left, double fy) {
            int lo = (int) fy - 50, hi = (int) fy - 1;
            if (left) {
                int p = prev[cur];
                if (blocking(p, lo, hi)) {
                    return l[cur];
                }
                int pp = prev[p];
                return blocking(pp, lo, hi) ? l[p] : wallL;
            }
            int nx = next[cur];
            if (blocking(nx, lo, hi)) {
                return r[cur];
            }
            int nn = next[nx];
            return blocking(nn, lo, hi) ? r[nx] : wallR;
        }
    }

    /** Null when the map cannot be simulated: fly maps and unreadable ones (the bot then replays the owner's moves). */
    static Field forMap(MapleMap map) {
        return FIELDS.computeIfAbsent(map.getId(), id -> {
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
        boolean swim = DataTool.getIntConvert("info/swim", img, 0) == 1;
        Data fsData = img.getChildByPath("info/fs");
        // every fs in Map.wz is 0.2, but the server's number parser reads "0.2" as 0 with USE_UNITPRICE_WITH_COMMA
        double fs = fsData == null ? 1.0 : ((Number) fsData.getData()).doubleValue();
        double slip = fsData == null ? 1.0 : fs > 0 && fs < 1 ? fs : 0.2;
        int[] vr = img.getChildByPath("info/VRLeft") == null || img.getChildByPath("info/VRRight") == null ? null
                : new int[]{DataTool.getInt("info/VRLeft", img), DataTool.getInt("info/VRRight", img)};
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
                            DataTool.getInt(d.getChildByPath("next"))});
                }
            }
        }
        List<int[]> ropes = new ArrayList<>();
        Data ropeData = img.getChildByPath("ladderRope");
        if (ropeData != null) {
            for (Data rp : ropeData) {
                ropes.add(new int[]{DataTool.getInt(rp.getChildByPath("x")), DataTool.getInt(rp.getChildByPath("y1")),
                        DataTool.getInt(rp.getChildByPath("y2")), DataTool.getInt(rp.getChildByPath("l"))});
            }
        }
        return Field.of(fhs.toArray(new int[0][]), ropes.toArray(new int[0][]), swim, slip, vr);
    }

    private static String name(int id) {
        return "Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img";
    }

    private final Field f;
    private double x, y, hspeed, vspeed, hforce, vforce, fhslope, groundBelowY;
    private int fallTicks, landedFallMs, fh, state = STAND, ladder = -1, climbCooldownMs, prevInput, input, speedStat = 100, jumpStat = 100, acc;
    private int jumpVy;
    private double hopY = Double.NEGATIVE_INFINITY;
    private boolean downJumped;
    private boolean onGround = true, enableJd, checkBelow, facingRight = true, immobile, hurt, fixated, swimming;

    BotPhysics(Field field) {
        f = field;
    }

    /** Puts the bot at (px, py); he falls if that is above a foothold, and is set on the foothold if it is up to SPAWN_SNAP px under one. */
    void place(double px, double py) {
        x = px;
        y = py;
        hspeed = vspeed = hforce = vforce = 0;
        fallTicks = landedFallMs = 0;
        fh = f.fhBelow(x, y);
        for (int up = 1; fh == 0 && up <= SPAWN_SNAP; up++) { // a portal a few px under the floor still stands on it
            fh = f.fhBelow(x, y - up);
            if (fh != 0) {
                y = f.groundBelow(fh, x);
            }
        }
        onGround = true;
        ladder = -1;
        hopY = Double.NEGATIVE_INFINITY;
        hurt = false;
        setState(STAND);
        updateFh();
        updateState(STAND);
    }

    /** Speed / jump stat in percent (100 = base; client caps 140 / 123). Slow debuffs and mounts just change these. */
    void setStats(int speed, int jump) {
        speedStat = Math.max(0, Math.min(140, speed));
        jumpStat = Math.max(0, Math.min(123, jump));
    }

    /** Stunned / seized / frozen: input is ignored, the body still falls and slides. */
    void setImmobile(boolean immobile) {
        this.immobile = immobile;
    }

    /** CVecCtrl::ApplyImpact (v84 0x9f9527): the impulse in px/s adds to the velocity and he leaves the foothold. False, nothing moved, on a rope or ladder. */
    boolean knockback(double vxPxS, double vyPxS) {
        if (fixated || vxPxS == 0 && vyPxS == 0) {
            return false;
        }
        hspeed += vxPxS * DT;
        vspeed += vyPxS * DT;
        if (onGround) {
            y = Math.nextDown(y);
            onGround = false;
        }
        hurt = true;
        setState(FALL);
        return true;
    }

    /** Ms spent at terminal fall speed before the last landing on a foothold (0 if none); cleared by the call. */
    int takeFallMs() {
        int ms = landedFallMs;
        landedFallMs = 0;
        return ms;
    }

    /** Advances the simulation by dtMs (whole 8 ms ticks are simulated, the rest carries over). */
    void step(int dtMs, int keys) {
        input = immobile ? 0 : keys;
        if ((input & JUMP) != 0 && (prevInput & JUMP) == 0) {
            jumpPressed();
        }
        prevInput = input;
        acc += dtMs;
        while (acc >= TICK_MS) {
            acc -= TICK_MS;
            tick();
        }
    }

    double x() { return x; }
    double y() { return y; }
    int xi() { return (int) Math.round(x); }
    int yi() { return (int) Math.round(y); }
    double hspeedPxPerSec() { return hspeed / DT; }
    double vspeedPxPerSec() { return vspeed / DT; }
    int state() { return state; }
    int foothold() { return fh; }
    /** Map.wz ladderRope child name (1-based) of the rope or ladder he hangs on, 0 when off it. */
    int ladderSn() { return climbing() && ladder >= 0 ? ladder + 1 : 0; }
    boolean onGround() { return onGround; }
    boolean facingRight() { return facingRight; }
    boolean climbing() { return state == LADDER || state == ROPE; }
    boolean hurt() { return hurt; }

    /** Fell to the bottom border: the caller sends him to the map's return point, as the client does. */
    boolean fellOut() { return y >= f.borderBottom; }

    private boolean key(int k) { return (input & k) != 0; }
    private boolean leftOnly() { return key(LEFT) && !key(RIGHT); }
    private boolean rightOnly() { return key(RIGHT) && !key(LEFT); }
    private boolean walkInput() { return key(LEFT) || key(RIGHT); }
    private double walkForce() { return WALK_FORCE_RATIO * (f.slip < 1 ? SLIP_V : WALK_V) * f.slip * speedStat / 100; }
    private double jumpForce() { return JUMP_V * jumpStat / 100; }
    private double climbForce() { return WALK_V * speedStat / 100; }
    private double flyForce() { return SWIMFRICTION * SWIM_V * speedStat / 100; }

    private void setState(int s) {
        state = s;
        fixated = s == LADDER || s == ROPE;
        swimming = s == SWIM;
        if (fixated || swimming) {
            fallTicks = 0;
        }
    }

    private void jumpPressed() {
        switch (state) {
            case STAND -> startJump();
            case WALK -> {
                if (key(DOWN) && enableJd) {
                    downJump();
                } else {
                    startJump();
                }
            }
            case PRONE -> {
                if (key(DOWN) && enableJd) {
                    downJump();
                }
            }
            default -> { }
        }
    }

    private void startJump() {
        vforce = -jumpForce();
        jumpVy = (int) Math.round(-jumpForce() / DT);
    }

    /** The jump speed (px/s, negative) of a jump that started since the last call, else 0. */
    int takeJump() {
        int v = jumpVy;
        jumpVy = 0;
        return v;
    }

    /** True once after a down-jump started. */
    boolean takeDownJump() {
        boolean d = downJumped;
        downJumped = false;
        return d;
    }

    private void downJump() {
        y = groundBelowY;
        vspeed = -DOWN_JUMP_PX_S * DT;
        hopY = y;
        downJumped = true;
        setState(FALL);
    }

    private void tick() {
        int entry = state; // the client runs update_state of the state it entered the frame in
        switch (entry) {
            case STAND -> {
                checkBelow |= !enableJd;
                if (rightOnly()) {
                    facingRight = true;
                    setState(WALK);
                } else if (leftOnly()) {
                    facingRight = false;
                    setState(WALK);
                }
                if (key(DOWN) && !key(UP) && !walkInput()) {
                    setState(PRONE);
                }
            }
            case WALK -> {
                checkBelow |= !enableJd;
                if (walkInput()) {
                    if (rightOnly()) {
                        facingRight = true;
                        hforce += walkForce();
                    } else if (leftOnly()) {
                        facingRight = false;
                        hforce -= walkForce();
                    }
                } else if (key(DOWN)) {
                    setState(PRONE);
                }
            }
            case FALL -> {
                if (leftOnly() && hspeed > 0.0) {
                    hspeed -= 0.025;
                } else if (rightOnly() && hspeed < 0.0) {
                    hspeed += 0.025;
                }
                if (leftOnly()) {
                    facingRight = false;
                } else if (rightOnly()) {
                    facingRight = true;
                }
            }
            case PRONE -> {
                checkBelow |= !enableJd;
                if (key(UP) || !key(DOWN)) {
                    setState(STAND);
                }
                if (key(LEFT)) {
                    facingRight = false;
                    setState(WALK);
                }
                if (key(RIGHT)) {
                    facingRight = true;
                    setState(WALK);
                }
            }
            case SWIM -> {
                if (key(LEFT)) {
                    hforce = -flyForce();
                    facingRight = false;
                } else if (key(RIGHT)) {
                    hforce = flyForce();
                    facingRight = true;
                }
                if (key(UP)) {
                    vforce = -flyForce();
                } else if (key(DOWN)) {
                    vforce = flyForce();
                }
            }
            default -> climbUpdate();
        }
        moveObject();
        updateState(entry);
        if (climbCooldownMs > 0) {
            climbCooldownMs -= TICK_MS;
        }
        if (!climbing() && state != SWIM) {
            if (key(UP) && !key(DOWN)) {
                grabLadder(true);
            }
            if (key(DOWN)) {
                grabLadder(false);
            }
        }
    }

    private void climbUpdate() {
        if (key(UP) && !key(DOWN)) {
            vspeed = -climbForce();
        } else if (key(DOWN) && !key(UP)) {
            vspeed = climbForce();
        } else {
            vspeed = 0.0;
        }
        if (key(JUMP) && walkInput()) {
            facingRight = key(RIGHT);
            hspeed = key(LEFT) ? -walkForce() * 8.0 : walkForce() * 8.0;
            vspeed = -jumpForce() / 1.5;
            leaveLadder();
        }
    }

    private void leaveLadder() {
        setState(FALL);
        ladder = -1;
        climbCooldownMs = CLIMB_COOLDOWN_MS;
    }

    private void grabLadder(boolean up) {
        if (climbCooldownMs > 0) {
            return;
        }
        int px = xi(), py = yi() + (up ? -5 : 5);
        for (int i = 0; i < f.lx.length; i++) {
            if (Math.abs(px - f.lx[i]) <= 10 && py >= Math.min(f.ly1[i], f.ly2[i]) && py <= Math.max(f.ly1[i], f.ly2[i])) {
                ladder = i;
                hopY = Double.NEGATIVE_INFINITY;
                x = f.lx[i];
                hspeed = vspeed = 0;
                onGround = false;
                setState(f.lIsLadder[i] ? LADDER : ROPE);
                return;
            }
        }
    }

    private void updateState(int s) {
        switch (s) {
            case STAND -> {
                if (!onGround) {
                    setState(FALL);
                }
            }
            case WALK -> {
                if (!onGround) {
                    setState(FALL);
                } else if (!walkInput() || hspeed == 0.0) {
                    setState(STAND);
                }
            }
            case FALL -> {
                if (onGround) {
                    hurt = false;
                    hopY = Double.NEGATIVE_INFINITY;
                    landedFallMs = fallTicks * TICK_MS;
                    fallTicks = 0;
                    setState(key(DOWN) && !walkInput() ? PRONE : STAND);
                } else if (f.swim) {
                    setState(SWIM);
                }
            }
            case SWIM -> {
                if (onGround) {
                    hurt = false;
                    if (leftOnly()) {
                        facingRight = false;
                        setState(WALK);
                    } else if (rightOnly()) {
                        facingRight = true;
                        setState(WALK);
                    } else {
                        setState(key(DOWN) ? PRONE : STAND);
                    }
                }
            }
            case LADDER, ROPE -> {
                if (ladder < 0) {
                    return;
                }
                int y1 = Math.min(f.ly1[ladder], f.ly2[ladder]), y2 = Math.max(f.ly1[ladder], f.ly2[ladder]);
                int dy = key(DOWN) ? yi() + 5 : yi() - 5;
                if (dy > y2 || yi() + 5 < y1) {
                    leaveLadder();
                }
            }
            default -> { }
        }
    }

    // Physics::move_object
    private void moveObject() {
        if (!(fixated && fh > 0)) {
            updateFh();
        }
        if (fixated) {
            // no gravity or limits on a rope
        } else if (swimming) {
            moveSwimming();
            limitMovement();
        } else {
            moveNormal();
            limitMovement();
        }
        x += hspeed;
        y += vspeed;
    }

    private void moveNormal() {
        double vacc = 0, hacc = 0;
        if (onGround) {
            vacc += vforce;
            hacc += hforce;
            if (hacc == 0.0 && hspeed < 0.1 && hspeed > -0.1) {
                hspeed = 0.0;
            } else {
                double inertia = hspeed / GROUNDSLIP;
                double slopef = Math.max(-0.5, Math.min(0.5, fhslope));
                hacc -= f.slip * (FRICTION + SLOPEFACTOR * (1.0 + slopef * -inertia)) * inertia;
            }
        } else {
            vacc += GRAV;
        }
        hforce = 0.0;
        vforce = 0.0;
        hspeed += hacc;
        vspeed = Math.min(vspeed + vacc, FALL_MAX);
        if (vspeed >= FALL_MAX) {
            fallTicks++;
        } else if (!onGround || state != FALL) {
            fallTicks = 0;
        }
    }

    private void moveSwimming() {
        double hacc = hforce - SWIMFRICTION * hspeed;
        double vacc = vforce - SWIMFRICTION * vspeed + 0.03 * GRAV / 0.14; // swim gravity, same ratio to gravity as the client
        double hf = hforce, vf = vforce;
        hforce = 0.0;
        vforce = 0.0;
        hspeed += hacc;
        vspeed += vacc;
        if (hf == 0.0 && hspeed < 0.1 && hspeed > -0.1) {
            hspeed = 0.0;
        }
        if (vf == 0.0 && vspeed < 0.1 && vspeed > -0.1) {
            vspeed = 0.0;
        }
    }

    // FootholdTree::limit_movement
    private void limitMovement() {
        if (hspeed != 0.0) {
            double cx = x, nx = x + hspeed;
            boolean left = hspeed < 0.0;
            double wall = f.wallAt(fh, left, y + vspeed);
            if (left ? nx <= wall : nx >= wall) { // already past it (placed there): no further out
                if (left ? cx >= wall : cx <= wall) {
                    x = wall;
                }
                hspeed = 0.0;
            }
        }
        if (vspeed != 0.0) {
            double cy = y, ny = y + vspeed;
            double g1 = f.groundBelow(fh, x), g2 = f.groundBelow(fh, x + hspeed);
            if (cy <= g1 && ny >= g2) {
                y = g2;
                vspeed = 0.0;
                limitMovement();
            } else if (ny < f.borderTop) {
                y = f.borderTop;
                vspeed = 0.0;
            } else if (ny > f.borderBottom) {
                y = f.borderBottom;
                vspeed = 0.0;
            }
        }
    }

    // FootholdTree::update_fh
    private void updateFh() {
        int cur = fh;
        boolean checkslope = false;
        if (onGround) {
            if (cur != 0 && Math.floor(x) > f.r[cur]) {
                fh = f.next[cur];
            } else if (cur != 0 && Math.ceil(x) < f.l[cur]) {
                fh = f.prev[cur];
            }
            if (fh == 0) {
                fh = f.fhBelow(x, y);
            } else {
                checkslope = true;
            }
        } else {
            if (vspeed > 0.0 && y > hopY) {
                hopY = Double.NEGATIVE_INFINITY; // the hop is over and he is under the floor he left
            }
            fh = f.fhBelow(x, Math.max(y, hopY));
            if (fh == 0 && vspeed > 0.0) { // just went under a foothold (steep slope joint, landing on a line extension): land on it
                fh = f.fhBelow(x, Math.max(y - vspeed - 4.0, hopY));
                if (fh != 0) {
                    y = f.groundBelow(fh, x);
                }
            }
            if (fh == 0) {
                return;
            }
        }
        int nf = fh;
        if (nf == 0) {
            // nothing below him at an edge: stay on the foothold he was on, never teleport or fall forever
            if (cur != 0) {
                fh = cur;
                x = Math.max(f.l[cur], Math.min(f.r[cur], x));
                hspeed = 0.0;
            } else {
                onGround = false;
            }
            return;
        }
        fhslope = f.slope[nf];
        double ground = f.groundBelow(nf, x);
        if (vspeed == 0.0 && checkslope) {
            double vdelta = Math.abs(fhslope);
            if (fhslope < 0.0) {
                vdelta *= ground - y;
            } else if (fhslope > 0.0) {
                vdelta *= y - ground;
            }
            if (f.slope[cur] != 0.0 || f.slope[nf] != 0.0) {
                if (hspeed > 0.0 && vdelta <= hspeed) {
                    y = ground;
                } else if (hspeed < 0.0 && vdelta >= hspeed) {
                    y = ground;
                } else if (false && Math.abs(y - ground) <= Math.abs(fhslope) * 4.0 + 0.5) { // stopped mid-slope: y still trails the line by one step
                    y = ground;
                }
            }
        }
        onGround = y == ground;
        if (enableJd || checkBelow) {
            int below = f.fhBelow(x, ground + 1.0);
            if (below > 0) {
                enableJd = f.groundBelow(below, x) - ground < 600.0;
                groundBelowY = ground + 1.0;
            } else {
                enableJd = false;
            }
            checkBelow = false;
        }
    }
}
