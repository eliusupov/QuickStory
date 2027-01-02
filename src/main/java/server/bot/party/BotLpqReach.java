package server.bot.party;

import server.bot.Bot;
import server.bot.move.BotBody;
import server.bot.move.BotNav;
import server.bot.move.BotSkillMove;
import server.bot.physics.BotPhysics;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ways onto Ludi PQ ledges BotNav has no edge to, the way players get there: a running jump off a floor's end, a jump off a rope's top,
 * Teleport straight up (a mage). The jumps are found by running the bot's own physics (his speed and jump) over every floor end and rope,
 * once per map and stats; the same controller then drives him, so what was simulated is what he does.
 */
final class BotLpqReach {
    private static final int RUN_UP = 120, START_SPREAD = 10, TP_STEP = 10; // behaviour: run-up of a running jump; a jump must hold from this far either side of its start
    private static final int[] JUMP_BEFORE = {-1, 0, 6, 12, 20};             // behaviour: jump this far before the floor's end (-1: walk off)
    private static final int SIM_STEPS = 200, ROPE_REACH_PX = 400;           // 6 s of flight at most; a rope this far above a floor is worth a try
    private static final int MAX_RISE_PX = 130;                              // a floor this far up is out of any jump (the apex at 123 % jump is 117 px)
    private static final long HOP_MS = 8000;                                 // behaviour: a hop not done in this time is given up
    static final int WALK = 0, ROPE = 1, TELEPORT = 2, UP = 3, JUMP_TELEPORT = 4, SIDE = 5, GRAB = 6;
    private static final int SLIDE_PX = 24; // a stop from the full 140 % walk slides 17 px, and he stops within ARRIVE of the spot
    private static final int LET_GO_PX = 20, BESIDE_PX = 130, GRAB_STEP = 20; // behaviour: a rope this far beside a floor's end is worth a running jump
    private static final int ROPE_STEP = 10, GRAB_BELOW = 40; // behaviour: the heights tried up a rope, and how far off one a jump must still hold

    /** Leave platform `from` at startX by `kind` toward `dir` (jumpX: where a running jump takes off, MIN_VALUE: walk off; a rope's: the height he jumps off it; back: steers the other way once aloft, to drop onto a ledge under the floor's end), land on `to`. */
    record Hop(int from, int startX, int kind, int dir, int jumpX, boolean back, int to, List<Leg> legs) {
        Hop(int from, int startX, int kind, int dir, int jumpX, boolean back, int to) {
            this(from, startX, kind, dir, jumpX, back, to, List.of());
        }
    }

    /** GRAB: the running jump catches a rope beside the floor; he climbs it to height y and jumps off toward `dir`, onto the next leg's rope or a floor. */
    record Leg(int y, int dir) {
    }

    /** The controller of one hop: the keys for each physics step, from the body's state. */
    static final class Ctl {
        final Hop hop;
        private boolean offRope, held;
        private int leg = -1, ropeX;
        boolean aloft; // he left the ground (or took the rope): the next landing ends the hop

        Ctl(Hop hop) {
            this.hop = hop;
        }

        int keys(BotPhysics p) {
            aloft |= !p.onGround() || p.climbing();
            int side = hop.dir() < 0 ? BotPhysics.LEFT : BotPhysics.RIGHT;
            if (hop.kind() == ROPE) {
                if (p.climbing()) {
                    if (p.atTop() || p.yi() <= hop.jumpX()) {
                        offRope = true;
                        return side | BotPhysics.JUMP;
                    }
                    return BotPhysics.UP;
                }
                return offRope ? 0 : p.onGround() ? BotPhysics.UP | BotPhysics.JUMP : BotPhysics.UP;
            }
            if (hop.kind() == GRAB && aloft) {
                if (p.climbing()) {
                    if (!held) {
                        held = true;
                        leg++;
                        ropeX = p.xi();
                    }
                    Leg l = hop.legs().get(Math.min(leg, hop.legs().size() - 1));
                    return p.atTop() || p.yi() <= l.y() ? (l.dir() < 0 ? BotPhysics.LEFT : BotPhysics.RIGHT) | BotPhysics.JUMP : BotPhysics.UP;
                }
                held = false;
                int way = leg < 0 ? hop.dir() : hop.legs().get(Math.min(leg, hop.legs().size() - 1)).dir();
                boolean catches = leg + 1 < hop.legs().size() && (leg < 0 || Math.abs(p.xi() - ropeX) > LET_GO_PX); // up held at once would take the rope he left again
                return (way < 0 ? BotPhysics.LEFT : BotPhysics.RIGHT) | (catches ? BotPhysics.UP : 0);
            }
            if (hop.kind() == UP || hop.kind() == JUMP_TELEPORT) {
                return aloft ? 0 : BotPhysics.JUMP;
            }
            if (aloft && hop.back()) {
                return hop.dir() < 0 ? BotPhysics.RIGHT : BotPhysics.LEFT;
            }
            boolean jump = hop.jumpX() != Integer.MIN_VALUE && p.onGround() && hop.dir() * (p.xi() - hop.jumpX()) >= 0;
            return side | (jump ? BotPhysics.JUMP : 0);
        }
    }

    private static final Map<String, List<Hop>> LEAPS = new ConcurrentHashMap<>();

    private BotLpqReach() {
    }

    /** The jumps of this map for these stats (cached). */
    static List<Hop> leaps(MapleMap map, BotNav nav, int speed, int jump) {
        return LEAPS.computeIfAbsent(map.getId() + ":" + speed + ":" + jump, k -> find(map, nav, speed, jump));
    }

    private static List<Hop> find(MapleMap map, BotNav nav, int speed, int jump) {
        BotPhysics.Field field = BotPhysics.forMap(map);
        List<Hop> out = new ArrayList<>();
        if (field == null) {
            return out;
        }
        Set<Long> have = new HashSet<>();
        for (BotNav.Plat p : nav.plats.values()) {
            Set<Integer> walks = new HashSet<>(nav.bfs(p.id()).keySet());
            walks.add(p.id());
            for (int dir : new int[]{-1, 1}) {
                int end = dir < 0 ? p.x1() : p.x2();
                int start = runUp(p, dir, end);
                for (int before : JUMP_BEFORE) {
                    for (boolean back : new boolean[]{false, true}) {
                        keep(out, have, walks, field, nav, speed, jump, new Hop(p.id(), start, WALK, dir, before < 0 ? Integer.MIN_VALUE : end - dir * before, back, -1), p);
                    }
                }
            }
            for (BotNav.Plat q : nav.plats.values()) { // straight up through a floor higher than BotNav's plain jump
                int x1 = Math.max(p.x1(), q.x1()), x2 = Math.min(p.x2(), q.x2());
                if (q.y() < p.y() && p.y() - q.y() <= MAX_RISE_PX && x2 - x1 > 2 * START_SPREAD && !walks.contains(q.id())) {
                    for (int x : new int[]{(x1 + x2) / 2, x1 + START_SPREAD + 1, x2 - START_SPREAD - 1}) {
                        keep(out, have, walks, field, nav, speed, jump, new Hop(p.id(), x, UP, 0, 0, false, -1), p);
                    }
                }
            }
            for (int[] r : nav.ropes()) {
                if (r[0] > p.x1() && r[0] < p.x2() && r[1] < p.y() && p.y() - r[2] < ROPE_REACH_PX && grabs(field, nav, speed, jump, p, r[0])) {
                    for (int dir : new int[]{-1, 1}) {
                        for (int y = r[2]; y > r[1] - ROPE_STEP; y = y - ROPE_STEP < r[1] && y != r[1] ? r[1] : y - ROPE_STEP) { // the lowest height that holds (the shortest fall), the top last
                            Hop h = new Hop(p.id(), r[0], ROPE, dir, y, false, -1);
                            int to = landRope(field, nav, speed, jump, r[2], h);
                            if (to >= 0 && !walks.contains(to) && !have.contains((long) p.id() << 32 | to)
                                    && landRope(field, nav, speed, jump, r[2], new Hop(p.id(), r[0], ROPE, dir, y - ROPE_STEP, false, -1)) == to
                                    && (y + ROPE_STEP > r[2] || landRope(field, nav, speed, jump, r[2], new Hop(p.id(), r[0], ROPE, dir, y + ROPE_STEP, false, -1)) == to)) {
                                have.add((long) p.id() << 32 | to);
                                out.add(new Hop(p.id(), r[0], ROPE, dir, y, false, to));
                            }
                        }
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    /** Where the running jump over the floor's end starts: far enough from its other end that the walk there does not slide off it. */
    private static int runUp(BotNav.Plat p, int dir, int end) {
        int mid = (p.x1() + p.x2()) / 2;
        return dir < 0 ? Math.min(Math.max(mid, p.x2() - SLIDE_PX), end + RUN_UP) : Math.max(Math.min(mid, p.x1() + SLIDE_PX), end - RUN_UP);
    }

    /** Adds the hop when it lands on a platform he cannot walk to from `p`, from its start and from START_SPREAD either side of it alike. */
    private static void keep(List<Hop> out, Set<Long> have, Set<Integer> walks, BotPhysics.Field field, BotNav nav, int speed, int jump, Hop h, BotNav.Plat p) {
        int to = land(field, nav, speed, jump, h, h.startX());
        if (to < 0 || walks.contains(to) || have.contains((long) p.id() << 32 | to)) {
            return;
        }
        if (h.kind() != ROPE) {
            for (int dx : new int[]{-START_SPREAD, START_SPREAD}) {
                int x = h.startX() + dx;
                if (x >= p.x1() && x <= p.x2() && land(field, nav, speed, jump, h, x) != to) { // a run-up cut short by the floor's far end is no other start
                    return;
                }
            }
        }
        have.add((long) p.id() << 32 | to);
        out.add(new Hop(h.from(), h.startX(), h.kind(), h.dir(), h.jumpX(), h.back(), to));
    }

    /** Where the hop started at x ends: the platform he stands on once landed, -1 when he never lands. */
    static int land(BotPhysics.Field field, BotNav nav, int speed, int jump, Hop h, int x) {
        Point g = nav.groundNear(x, nav.plats.get(h.from()).y(), 40);
        if (g == null) {
            return -1;
        }
        BotPhysics ph = new BotPhysics(field);
        ph.setStats(speed, jump);
        ph.place(g.x, g.y);
        ph.step(BotPhysics.TICK_MS, 0);
        Ctl ctl = new Ctl(h);
        boolean left = false;
        for (int i = 0; i < SIM_STEPS * (1 + h.legs().size()); i++) {
            ph.step(BotPhysics.TICK_MS, ctl.keys(ph));
            left |= !ph.onGround() || ph.climbing();
            if (left && ph.onGround() && !ph.climbing()) {
                return nav.platformOf(ph, new Point(ph.xi(), ph.yi()));
            }
            if (ph.fellOut()) {
                return -1;
            }
        }
        return -1;
    }

    /** Running jumps onto a rope beside a floor, up it and off onto a floor no walk reaches, over one rope or two (cached). */
    static List<Hop> ropeHops(MapleMap map, BotNav nav, int speed, int jump) {
        return GRABS.computeIfAbsent(map.getId() + ":" + speed + ":" + jump, k -> {
            BotPhysics.Field field = BotPhysics.forMap(map);
            List<Hop> out = new ArrayList<>();
            if (field == null) {
                return out;
            }
            Set<Long> have = new HashSet<>();
            for (BotNav.Plat p : nav.plats.values()) {
                Set<Integer> walks = new HashSet<>(nav.bfs(p.id()).keySet());
                walks.add(p.id());
                for (int dir : new int[]{-1, 1}) {
                    int end = dir < 0 ? p.x1() : p.x2();
                    int start = runUp(p, dir, end);
                    for (int[] r : nav.ropes()) {
                        int off = dir * (r[0] - end);
                        if (off <= 0 || off > BESIDE_PX || r[1] > p.y() || r[2] < p.y() - MAX_RISE_PX) {
                            continue;
                        }
                        for (int before : new int[]{0, 4, 8}) {
                            if (!catches(field, nav, speed, jump, p, start, dir, end - dir * before, r[0])) {
                                continue;
                            }
                            for (int y = Math.min(r[2], p.y()); y >= r[1]; y -= GRAB_STEP) {
                                for (int off1 : new int[]{-1, 1}) {
                                    grab(out, have, walks, field, nav, speed, jump, p, start, dir, end - dir * before, List.of(new Leg(y, off1)));
                                    for (int[] q : nav.ropes()) {
                                        int gap = off1 * (q[0] - r[0]);
                                        if (gap > LET_GO_PX && gap <= BESIDE_PX && q[1] < y && q[2] > y - MAX_RISE_PX) {
                                            for (int y2 = Math.min(q[2], y); y2 >= q[1] - GRAB_STEP; y2 -= GRAB_STEP) {
                                                for (int off2 : new int[]{-1, 1}) {
                                                    grab(out, have, walks, field, nav, speed, jump, p, start, dir, end - dir * before, List.of(new Leg(y, off1), new Leg(y2, off2)));
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            break;
                        }
                    }
                }
            }
            return List.copyOf(out);
        });
    }

    private static void grab(List<Hop> out, Set<Long> have, Set<Integer> walks, BotPhysics.Field field, BotNav nav, int speed, int jump, BotNav.Plat p, int start, int dir, int jumpX, List<Leg> legs) {
        Hop h = new Hop(p.id(), start, GRAB, dir, jumpX, false, -1, legs);
        int to = land(field, nav, speed, jump, h, start);
        if (to >= 0 && !walks.contains(to) && !have.contains((long) p.id() << 32 | to)) {
            have.add((long) p.id() << 32 | to);
            out.add(new Hop(p.id(), start, GRAB, dir, jumpX, false, to, legs));
        }
    }

    /** From this start (and from a few px beside it) the running jump takes the rope at ropeX. */
    private static boolean catches(BotPhysics.Field field, BotNav nav, int speed, int jump, BotNav.Plat p, int start, int dir, int jumpX, int ropeX) {
        for (int dx : new int[]{0, -4, 4}) {
            Point g = nav.groundNear(start + dx, p.y(), 40);
            if (g == null || nav.platformAt(g) != p.id()) {
                continue;
            }
            BotPhysics ph = new BotPhysics(field);
            ph.setStats(speed, jump);
            ph.place(g.x, g.y);
            ph.step(BotPhysics.TICK_MS, 0);
            Ctl ctl = new Ctl(new Hop(p.id(), start, GRAB, dir, jumpX, false, -1, List.of(new Leg(Integer.MIN_VALUE, dir))));
            boolean took = false;
            for (int i = 0; i < SIM_STEPS && !took && !(ctl.aloft && ph.onGround()); i++) {
                ph.step(BotPhysics.TICK_MS, ctl.keys(ph));
                took = ph.climbing() && Math.abs(ph.xi() - ropeX) <= 2;
            }
            if (!took) {
                return false;
            }
        }
        return true;
    }

    private static final Map<String, List<Hop>> GRABS = new ConcurrentHashMap<>();

    /** He takes the rope at x from the floor: a jump with up held (the rope's bottom within his jump). */
    static boolean grabs(BotPhysics.Field field, BotNav nav, int speed, int jump, BotNav.Plat p, int x) {
        Point g = nav.groundNear(x, p.y(), 40);
        if (g == null) {
            return false;
        }
        BotPhysics ph = new BotPhysics(field);
        ph.setStats(speed, jump);
        ph.place(g.x, g.y);
        ph.step(BotPhysics.TICK_MS, 0);
        for (int i = 0; i < SIM_STEPS / 4; i++) {
            ph.step(BotPhysics.TICK_MS, ph.onGround() ? BotPhysics.UP | BotPhysics.JUMP : BotPhysics.UP);
            if (ph.climbing()) {
                return true;
            }
        }
        return false;
    }

    /** Where a jump off the rope at the hop's height ends (he is put on the rope there): -1 when he never takes the rope or never lands. */
    static int landRope(BotPhysics.Field field, BotNav nav, int speed, int jump, int ropeBottom, Hop h) {
        BotPhysics ph = new BotPhysics(field);
        ph.setStats(speed, jump);
        ph.place(h.startX(), Math.min(ropeBottom, h.jumpX() + GRAB_BELOW)); // taken a little below the height and climbed: put right at its top he would stand on the floor there
        Ctl ctl = new Ctl(h);
        for (int i = 0; i < SIM_STEPS; i++) {
            ph.step(BotPhysics.TICK_MS, ctl.keys(ph));
            if (ph.fellOut() || !ctl.offRope && ph.onGround() && !ph.climbing()) {
                return -1;
            }
            if (ctl.offRope && ph.onGround() && !ph.climbing()) {
                return nav.platformOf(ph, new Point(ph.xi(), ph.yi()));
            }
        }
        return -1;
    }

    /** Teleport hops of this reach: straight up from a floor onto the platform over it, else from the top of a jump (`apex` px up), else sideways over a gap. */
    static List<Hop> teleports(BotNav nav, int range, int apex) {
        List<Hop> out = new ArrayList<>();
        if (range <= 0) {
            return out;
        }
        Set<Long> have = new HashSet<>();
        for (int pass = 0; pass < 6; pass++) { // each kind first from where a few px off the spot do as well, then from anywhere
            int kind = new int[]{TELEPORT, JUMP_TELEPORT, SIDE}[pass / 2];
            boolean sure = pass % 2 == 0;
            for (BotNav.Plat p : nav.plats.values()) {
                Set<Integer> walks = kind == TELEPORT ? Set.of() : nav.bfs(p.id()).keySet();
                for (int x = p.x1() + TP_STEP; x < p.x2(); x += TP_STEP) {
                    int mid = (p.x1() + p.x2()) / 2;
                    if (sure && (x < Math.min(mid, p.x1() + SLIDE_PX) || x > Math.max(mid, p.x2() - SLIDE_PX) + TP_STEP)) {
                        continue;
                    }
                    Point g = nav.groundNear(x, p.y(), 40);
                    if (g == null || nav.platformAt(g) != p.id()) {
                        continue;
                    }
                    for (int dir : kind == SIDE ? new int[]{-1, 1} : new int[]{0}) {
                        Point land = kind == SIDE ? BotSkillMove.teleportSideTo(nav, g, dir, range) : nav.floorBelow(x, g.y - range - (kind == TELEPORT ? 0 : apex - APEX_SLACK));
                        int to = land == null ? -1 : nav.platformAt(land);
                        if (to < 0 || to == p.id() || walks.contains(to) || kind != SIDE && land.y >= g.y || have.contains((long) p.id() << 32 | to)
                                || kind == SIDE && !(sideways(nav, g, dir, range, -BotBody.ARRIVE, to) && sideways(nav, g, dir, range, BotBody.ARRIVE, to))
                                || kind != SIDE && sure && !(above(nav, x - BotBody.ARRIVE, g, to) && above(nav, x + BotBody.ARRIVE, g, to))) {
                            continue;
                        }
                        have.add((long) p.id() << 32 | to);
                        out.add(new Hop(p.id(), x, kind, dir, 0, false, to));
                    }
                }
            }
        }
        return out;
    }

    private static boolean above(BotNav nav, int x, Point g, int to) {
        BotNav.Plat d = nav.plats.get(to);
        return x >= d.x1() && x <= d.x2() && nav.groundNear(x, g.y, 40) != null;
    }

    private static boolean sideways(BotNav nav, Point g, int dir, int range, int dx, int to) {
        Point at = BotSkillMove.teleportSideTo(nav, new Point(g.x + dx, g.y), dir, range);
        return at != null && nav.platformAt(at) == to;
    }

    private static final int TOP_PX_S = 120; // behaviour: slower than this upward is the top (under 4 px left to rise)
    private static final int APEX_SLACK = 6; // behaviour: the Teleport at the top of a jump goes off within this of the top

    private static final Map<String, List<Hop>> TELEPORTS = new ConcurrentHashMap<>();

    /** Every hop he can make on this map: the jumps for his stats, and Teleport when he has it. */
    static List<Hop> hops(Bot b, MapleMap map, BotNav nav) {
        List<Hop> out = new ArrayList<>(leaps(map, nav, b.body.phys.speedStat(), b.body.phys.jumpStat()));
        if (BotOpq.pqMap(map.getId())) {
            out.addAll(ropeHops(map, nav, b.body.phys.speedStat(), b.body.phys.jumpStat()));
        }
        int range = BotSkillMove.teleportRange(b.bot);
        if (range > 0) {
            int apex = BotLpq.apex(map, nav, nav.platformOf(b.body.phys, b.bot.getPosition()), b.body.phys.speedStat(), b.body.phys.jumpStat());
            out.addAll(TELEPORTS.computeIfAbsent(map.getId() + ":" + range + ":" + apex, k -> teleports(nav, range, apex)));
        }
        return out;
    }

    /** The hops of the shortest way from `here` to `dest` (walks between them by BotNav); empty when he walks there, null when there is no way. */
    static List<Hop> route(BotNav nav, List<Hop> hops, int here, int dest) {
        Map<Integer, Hop> via = new HashMap<>();
        Map<Integer, Integer> cameFrom = new HashMap<>();
        ArrayDeque<Integer> q = new ArrayDeque<>();
        q.add(here);
        Set<Integer> seen = new HashSet<>(List.of(here));
        while (!q.isEmpty()) {
            int p = q.poll();
            Set<Integer> walk = nav.bfs(p).keySet();
            if (p == dest || walk.contains(dest)) {
                List<Hop> out = new ArrayList<>();
                for (int at = p; at != here; at = cameFrom.get(at)) {
                    out.add(0, via.get(at));
                }
                return out;
            }
            for (Hop h : hops) {
                if ((h.from() == p || walk.contains(h.from())) && seen.add(h.to())) {
                    via.put(h.to(), h);
                    cameFrom.put(h.to(), p);
                    q.add(h.to());
                }
            }
        }
        return null;
    }

    /** Whether he can get onto `dest` from `here` at all (walks and hops). */
    static boolean can(Bot b, MapleMap map, int here, int dest) {
        BotNav nav = BotNav.of(map);
        return nav != null && b.body != null && route(nav, hops(b, map, nav), here, dest) != null;
    }

    /** A hop under way keeps the keys until he lands (whatever else would take the tick: a hunt waits out his flight); false when there is none or it just ended. */
    static boolean hopping(Bot b, long now) {
        BotLpq.Run run = b.lpq;
        if (run.hop == null || b.body == null) {
            return false;
        }
        BotPhysics ph = b.body.phys;
        if (run.hop.aloft && ph.onGround() && !ph.climbing() || now - run.hopAt > HOP_MS && !ph.climbing()) { // the climb to a rope jump's height takes what it takes
            run.hop = null;
            return false;
        }
        Ctl ctl = run.hop;
        if (ctl.hop.kind() == JUMP_TELEPORT && ctl.aloft && ph.vspeedPxPerSec() >= -TOP_PX_S) { // at the top of the jump, once
            BotNav nav = BotNav.of(b.bot.getMap());
            run.hop = null;
            if (nav != null) {
                BotSkillMove.teleportAloft(b.bot, b.body, nav, ctl.hop.to(), b.castMp);
            }
            return true;
        }
        b.move.keys |= ctl.keys(ph);
        b.body.steer = () -> ctl.keys(b.body.phys);
        return true;
    }

    /**
     * One tick toward the floor point `to` (on a platform BotNav may not reach): walks, runs to a hop's start and makes it. True while under way;
     * false when he stands on `to`'s platform or there is no way.
     */
    static boolean toward(Bot b, MapleMap map, Point pos, Point to, long now) {
        BotNav nav = BotNav.of(map);
        BotLpq.Run run = b.lpq;
        if (nav == null || b.body == null) {
            return false;
        }
        BotPhysics ph = b.body.phys;
        if (hopping(b, now)) {
            return true;
        }
        int here = nav.platformOf(ph, pos), dest = nav.platformAt(to);
        if (here < 0 || dest < 0 || here == dest) {
            return false;
        }
        List<Hop> way = route(nav, hops(b, map, nav), here, dest);
        if (way == null) {
            return false;
        }
        if (way.isEmpty()) {
            return b.move.inMotion() || b.move.go(map, pos, to, BotBody.ARRIVE) || !b.move.noWay;
        }
        Hop h = way.get(0);
        Point start = nav.groundNear(h.startX(), nav.plats.get(h.from()).y(), 40);
        if (b.move.inMotion()) {
            return true;
        }
        if (here != h.from() || Math.abs(pos.x - h.startX()) > BotBody.ARRIVE) {
            return start != null && (b.move.go(map, pos, start, BotBody.ARRIVE / 2) || !b.move.noWay);
        }
        if (h.kind() == TELEPORT) {
            BotSkillMove.teleportUp(b.bot, b.body, nav, h.to(), b.castMp);
            return true;
        }
        if (h.kind() == SIDE) {
            BotSkillMove.teleportSide(b.bot, b.body, nav, h.dir(), h.to(), b.castMp);
            return true;
        }
        if (ph.hspeedPxPerSec() != 0) { // the run-up starts from a stand, as simulated
            return true;
        }
        run.hop = new Ctl(h);
        run.hopAt = now;
        b.move.keys |= run.hop.keys(ph);
        Ctl hop = run.hop;
        b.body.steer = () -> hop.keys(b.body.phys);
        return true;
    }
}
