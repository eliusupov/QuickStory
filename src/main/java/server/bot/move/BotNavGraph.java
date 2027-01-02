package server.bot.move;

import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.physics.BotPhysics;
import server.bot.physics.VecCtrlUser;
import server.bot.life.BotTravel;
import server.maps.Foothold;
import server.maps.FootholdTree;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Builds the platform graph of one map from its foothold, rope and portal data: edge types and the engine check that keeps them. */
public abstract class BotNavGraph {
    public static final double WALK_SPEED = BotPhysics.WALK_PX_S;
    public static final double JUMP_SPEED = BotPhysics.JUMP_PX_S;
    public static final double GRAVITY = BotPhysics.GRAVITY_PX_S2;
    private static final int MAX_DOWN_JUMP = VecCtrlUser.DOWN_JUMP_RANGE; // the client refuses a down-jump when the floor below is this far or more
    private static final int OVERSHOOT = 25; // air steering cannot stop faster: speed^2 / (2 * 0.025 px/tick^2) is 20 px, plus the steering deadband
    private static final int CLIFF_BACK = 20; // takeoff this far before a cliff wall: he must be 50 px up when he reaches it
    private static final int CLIFF_OUT = 40;
    private static final int WALK_OFF_RUN = 150; // the walk-off check starts this far in from the end: at walking speed when it leaves
    private static final int[] RUN_OFFSETS = {-310, -190, -110, -37, 0, 37, 110, 190, 310}; // where the engine check starts, from the takeoff (uneven, so bumpy floors vary the phase)
    static final long CARRY_MS = 8000;
    /** The (speed, jump) stats a jump is checked at: a bot with no buff, with Nimble Feet 3 (Skill.wz 0001002 level 3: speed +20), and at the client's caps. A body between two is served by the edges that land at both. */
    static final int[][] LEVELS = {{100, 100}, {100 + DataTool.getIntConvert("skill/0001002/level/3/speed", DataProviderFactory.getDataProvider(WZFiles.SKILL).getData("000.img"), 0), 100}, {BotPhysics.MAX_SPEED_STAT, BotPhysics.MAX_JUMP_STAT}};
    /** One climb step is CLIMB_BASE x LADDER_SPEED per 30 ms tick (VecCtrlUser.climbStep). */
    static final double CLIMB_PX_S = VecCtrlUser.CLIMB_BASE * VecCtrlUser.LADDER_SPEED * 1000 / BotPhysics.TICK_MS;
    private static final int TIGHT_STEP = BotBody.ARRIVE / 2;
    private static final int SETTLE_MS = 800;
    private static final int NARROW = 2 * OVERSHOOT; // a ledge this narrow cannot hold the overshoot margins on both sides: only the engine check decides
    private static final int RUN_ROOM = 16; // floor behind the takeoff he needs to reach walking speed before it
    private static final int MAX_JUMP_UP = (int) (JUMP_SPEED * JUMP_SPEED / (2 * GRAVITY)) + 1; // the apex of a full jump; the engine's 30 ms steps carry him up onto a ledge 78 px higher (Eos Tower's 100th floor)
    private static final double HOP_VY = JUMP_SPEED * 0.5; // JustJump on a rope (0x9f902e): half the jump's vy, 1.3 x walk speed sideways
    private static final double HOP_VX = WALK_SPEED * 1.3;
    private static final int HOP_RISE = (int) (HOP_VY * HOP_VY / (2 * GRAVITY));
    private static final int HOP_DX = (int) (HOP_VX * 2 * HOP_VY / GRAVITY); // a hop back to its own height lands this far out
    private static final int HOP_FALL_MAX = 200; // highest hop above a floor the graph tries; the engine check keeps only the ones that land
    static final int GRAB_X = 10; // the client catches a rope within 10 px sideways (VecSpace.getLadderOrRope)
    private static final int STAND_IN = 3; // stands this far in from a floor end whose rope is a few px past it: coasting to a stop must not carry him off
    private static final int CLIMB_TICK_PX = 10; // a hop is pressed this far above a rope's foot: one 50 ms bot tick of climbing could step him off it first

    enum Kind { DROP, JUMP, ROPE, LADDER, PORTAL } // PORTAL: up at a portal whose target is on this same map

    /** via (a hop from this rope caught in mid-air on a second one): {second rope x, its exit y, exit hop side, exit landX}. Leave `from` at x (walking on it), arrive on `to` at landX / toY. A rope is only grabbed from grabY up: a stub rope below it would catch him first (MAX_VALUE: grabbed by DOWN at its top). hop -1 / 1: leaves the rope sideways at the floor's height, 0: at its top or bottom. grabX: the rope stands off the floor's end, he runs and jumps from x and catches it in the air there (NO_GRAB: it stands over the floor). */
    public record Edge(int from, int to, Kind kind, int x, int landX, int toY, int grabY, int hop, int[] via, int grabX) {
        public static final int NO_GRAB = Integer.MIN_VALUE;

        @Override
        public int hashCode() {
            return ((from * 31 + to) * 31 + kind.ordinal()) * 31 + x;
        }

        public Edge(int from, int to, Kind kind, int x, int landX, int toY) {
            this(from, to, kind, x, landX, toY, Integer.MAX_VALUE, 0);
        }

        public Edge(int from, int to, Kind kind, int x, int landX, int toY, int grabY, int hop, int[] via) {
            this(from, to, kind, x, landX, toY, grabY, hop, via, NO_GRAB);
        }

        public Edge(int from, int to, Kind kind, int x, int landX, int toY, int grabY, int hop) {
            this(from, to, kind, x, landX, toY, grabY, hop, null);
        }

        public Edge(int from, int to, Kind kind, int x, int landX, int toY, int grabY) {
            this(from, to, kind, x, landX, toY, grabY, 0);
        }
    }

    /** A platform's span, plus its centre standing point. */
    public record Plat(int id, int x1, int x2, int cx, int y) {
        public Point centre() {
            return new Point(cx, y);
        }
    }


    final int mapId;
    final FootholdTree tree;
    /** findBelow sorts a list per call and bots stand on the same few points: a direct-mapped cache of x, y and the answer packed in one long, so a read takes no lock and allocates nothing. */
    final java.util.concurrent.atomic.AtomicLongArray platformAtCache = new java.util.concurrent.atomic.AtomicLongArray(1 << 13);
    final java.util.concurrent.atomic.AtomicLongArray floorAtCache = new java.util.concurrent.atomic.AtomicLongArray(1 << 13);
    final BotPhysics.Field field;
    private final List<Foothold> floorList = new ArrayList<>();
    private final Map<Integer, Foothold> wall = new HashMap<>(); // vertical footholds
    final Map<Integer, Integer> platformOf = new HashMap<>(); // foothold id -> platform id
    private final Map<Integer, List<Foothold>> floorsOf = new HashMap<>(); // platform id -> its floors, in floorList order
    final Map<Integer, List<Edge>> graph = new HashMap<>();
    private final Map<Edge, Integer> fits = new java.util.concurrent.ConcurrentHashMap<>(); // edge -> bit per LEVELS entry it lands at, for the ones that do not land at every level
    private final Map<Long, Boolean> slides = new java.util.concurrent.ConcurrentHashMap<>(); // foothold << 32 | x: slidesOff
    private final java.util.Set<Long> tight = new java.util.HashSet<>(); // from << 32 | to: jumps addTightJumps found
    private final java.util.Set<Edge> simulated = new java.util.HashSet<>(); // walk-off falls found by addWalkOffs
    public final Map<Integer, Plat> plats = new HashMap<>();
    final List<int[]> ropes = new ArrayList<>(); // {x, y1, y2, ladder}

    /** Read-only: the map's ropes and ladders, {x, y1, y2, ladder}. */
    public List<int[]> ropes() {
        return java.util.Collections.unmodifiableList(ropes);
    }
    final List<Map<Integer, Integer>> ropeOn = new ArrayList<>(); // per rope: platform -> grabY of the ways on
    final List<Map<Integer, int[]>> ropeTake = new ArrayList<>(); // per rope: platform -> {takeoff x, rope x or NO_GRAB} of the ways on
    private final List<List<int[]>> ropeOff = new ArrayList<>(); // per rope: ways off {platform, landX, y, hop}
    private final Map<Integer, int[]> span = new HashMap<>(); // platform id -> {x1, x2}

    BotNavGraph(MapleMap map) {
        mapId = map.getId();
        tree = map.getFootholds();
        field = BotPhysics.forMap(map);
        Data img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData(name(map.getId()));
        if (DataTool.getIntConvert("info/swim", img, 0) == 1 || DataTool.getIntConvert("info/fly", img, 0) == 1) {
            throw new IllegalStateException("swim or fly map");
        }
        String link = DataTool.getString(img.getChildByPath("info/link"), "");
        if (!link.isEmpty()) {
            img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData(name(Integer.parseInt(link)));
        }
        List<Foothold> floors = new ArrayList<>();
        List<Foothold> all = new ArrayList<>();
        Map<Integer, Integer> parent = new HashMap<>();
        for (Data root : img.getChildByPath("foothold")) {
            for (Data cat : root) {
                for (Data d : cat) {
                    int id = Integer.parseInt(d.getName());
                    Foothold f = new Foothold(new Point(DataTool.getInt(d.getChildByPath("x1")), DataTool.getInt(d.getChildByPath("y1"))),
                            new Point(DataTool.getInt(d.getChildByPath("x2")), DataTool.getInt(d.getChildByPath("y2"))), id);
                    parent.put(id, id);
                    if (f.isWall()) {
                        wall.put(id, f);
                    } else {
                        floors.add(f);
                    }
                    f.setPrev(DataTool.getInt(d.getChildByPath("prev")));
                    f.setNext(DataTool.getInt(d.getChildByPath("next")));
                    all.add(f);
                }
            }
        }
        Map<Integer, Foothold> byId = new HashMap<>();
        all.forEach(f -> byId.put(f.getId(), f));
        for (Foothold f : all) {
            for (int o : new int[]{f.getPrev(), f.getNext()}) { // a wall stops a walker: floors on its two sides are separate platforms
                if (parent.containsKey(o) && !f.isWall() && !wall.containsKey(o) && !forkBranch(byId, f, byId.get(o))) {
                    parent.put(root(parent, f.getId()), root(parent, o));
                }
            }
        }
        for (int id : parent.keySet()) {
            platformOf.put(id, root(parent, id));
        }
        floorList.addAll(floors);
        for (Foothold f : floors) {
            floorsOf.computeIfAbsent(platformOf.get(f.getId()), k -> new ArrayList<>()).add(f);
        }
        for (Foothold f : floors) {
            int[] s = span.computeIfAbsent(platformOf.get(f.getId()), k -> new int[]{Integer.MAX_VALUE, Integer.MIN_VALUE});
            s[0] = Math.min(s[0], Math.min(f.getX1(), f.getX2()));
            s[1] = Math.max(s[1], Math.max(f.getX1(), f.getX2()));
        }
        for (Foothold f : floors) {
            addMoves(f);
        }
        Map<Integer, java.util.Set<Integer>> linked = new HashMap<>(); // platform -> platforms its edges so far lead to
        graph.forEach((p, es) -> es.forEach(e -> linked.computeIfAbsent(p, k -> new java.util.HashSet<>()).add(e.to())));
        for (Foothold f : floors) {
            addFinerJumps(f, linked);
        }
        span.forEach((id, s) -> {
            int cx = (s[0] + s[1]) / 2;
            Foothold at = null;
            for (Foothold f : floors) {
                if (platformOf.get(f.getId()).equals(id) && (at == null || gap(f, cx) < gap(at, cx))) {
                    at = f;
                }
            }
            int x = Math.max(Math.min(at.getX1(), at.getX2()), Math.min(cx, Math.max(at.getX1(), at.getX2())));
            plats.put(id, new Plat(id, s[0], s[1], x, footingY(at, x)));
        });
        Data ropes = img.getChildByPath("ladderRope");
        if (ropes != null) {
            for (Data r : ropes) {
                addRope(DataTool.getInt(r.getChildByPath("x")), DataTool.getInt(r.getChildByPath("y1")),
                        DataTool.getInt(r.getChildByPath("y2")), DataTool.getInt(r.getChildByPath("l")) == 1);
            }
            addCatches();
        }
        Data portals = img.getChildByPath("portal");
        if (portals != null) {
            Map<String, Point> at = new HashMap<>();
            for (Data p : portals) {
                at.put(DataTool.getString(p.getChildByPath("pn"), ""), new Point(DataTool.getInt(p.getChildByPath("x")), DataTool.getInt(p.getChildByPath("y"))));
            }
            for (Data p : portals) {
                Point a = new Point(DataTool.getInt(p.getChildByPath("x")), DataTool.getInt(p.getChildByPath("y"))), b = at.get(DataTool.getString(p.getChildByPath("tn"), ""));
                if (b != null && DataTool.getIntConvert("tm", p, 0) == map.getId()) {
                    addPortal(a, b);
                }
            }
        }
        addWalkOffs();
        Map<Integer, java.util.Set<Integer>> jumps = new HashMap<>(); // platform -> platforms a jump was tried to
        graph.forEach((p, es) -> es.stream().filter(e -> e.kind() == Kind.JUMP).forEach(e -> jumps.computeIfAbsent(p, k -> new java.util.HashSet<>()).add(e.to())));
        graph.values().parallelStream().forEach(es -> keepCarried(es, java.util.Set.of())); // each list is judged alone, on read-only data
        addTightJumps(jumps);
    }

    /** A ledge every tried jump fell off of and nothing else leads to (Eos Tower's 5th floor: only a few px of takeoff land high enough on a steep ramp to stay there): a third look every few px, held to the rule of a hit-or-miss ledge. */
    private void addTightJumps(Map<Integer, java.util.Set<Integer>> jumps) {
        Map<Integer, java.util.Set<Integer>> lost = new HashMap<>();
        jumps.forEach((p, to) -> {
            java.util.Set<Integer> cut = new java.util.HashSet<>();
            for (int l = 0; l < LEVELS.length; l++) { // a hasted body overshoots a small step that a plain one lands on
                int need = 1 << l;
                java.util.Set<Integer> there = BotNav.bfs(graph, p, e -> !usable(e, need)).keySet();
                to.stream().filter(t -> !there.contains(t)).forEach(cut::add);
            }
            cut.remove(p);
            if (!cut.isEmpty()) {
                lost.put(p, cut);
            }
        });
        Map<Integer, List<Edge>> kept = new HashMap<>();
        lost.forEach((p, cut) -> {
            kept.put(p, graph.put(p, new ArrayList<>()));
            cut.forEach(to -> tight.add((long) p << 32 | to));
            for (Foothold f : floorsOf.get(p)) {
                int hi = Math.max(f.getX1(), f.getX2());
                for (int x = Math.min(f.getX1(), f.getX2()); ; x = Math.min(x + TIGHT_STEP, hi)) {
                    for (int dx = -100; dx <= 100; dx += 10) {
                        addJump(p, x, footingY(f, x), dx, cut::contains, OVERSHOOT); // the engine check decides how far he really gets
                    }
                    if (x == hi) {
                        break;
                    }
                }
            }
        });
        lost.keySet().parallelStream().forEach(p -> keepCarried(graph.get(p), kept.get(p).stream().filter(e -> usable(e, 1)).map(Edge::to).collect(java.util.stream.Collectors.toSet())));
        kept.forEach((p, es) -> graph.get(p).addAll(0, es));
    }

    /** Walking off an end at walking speed carries him on while he falls: where a jump was the graph's way to the floor he lands on, the walk-off fall is a DROP (addMoves only probes 12 px out). */
    private void addWalkOffs() {
        for (Plat p : new ArrayList<>(plats.values())) {
            for (int dir : new int[]{-1, 1}) {
                int end = dir < 0 ? p.x1() : p.x2(), sx = Math.max(p.x1() + BotBody.ARRIVE, Math.min(p.x2() - BotBody.ARRIVE, end - dir * WALK_OFF_RUN));
                Foothold f = floorAt(p.id(), sx, p.y());
                if (f == null) {
                    continue;
                }
                BotBody b = new BotBody(field, sx, footingY(f, sx), 0);
                boolean left = false;
                for (long t = 50; t <= CARRY_MS; t += 50) {
                    b.advance(t, dir < 0 ? BotPhysics.LEFT : BotPhysics.RIGHT);
                    left |= b.busy();
                    if (left && !b.busy()) {
                        int to = platformOf(b.phys, new Point(b.phys.xi(), b.phys.yi()));
                        int lx = b.phys.xi();
                        Foothold edge = floorAt(p.id(), end, p.y());
                        boolean fell = edge == null || b.phys.yi() > footingY(edge, end); // a wall at the end and the jump over it (BotBody.WALL_MS) is no fall
                        if (fell && to != p.id() && (lx - end) * dir > 0 && graph.getOrDefault(p.id(), List.of()).stream().anyMatch(e -> e.kind() == Kind.JUMP && e.to() == to) && graph.get(p.id()).stream().noneMatch(e -> walkOff(e) && e.to() == to)) { // only where a jump was the way down
                            Edge fall = new Edge(p.id(), to, Kind.DROP, end, lx, b.phys.yi());
                            simulated.add(fall);
                            add(fall);
                        }
                        break;
                    }
                }
            }
        }
    }

    /** The floor of platform `p` at x whose height is nearest `y`, or null. */
    Foothold floorAt(int p, int x, int y) {
        Foothold best = null;
        for (Foothold f : floorsOf.getOrDefault(p, List.of())) {
            if (Math.min(f.getX1(), f.getX2()) <= x && x <= Math.max(f.getX1(), f.getX2())
                    && (best == null || Math.abs(footingY(f, x) - y) < Math.abs(footingY(best, x) - y))) {
                best = f;
            }
        }
        return best;
    }

    /** Start x and tick ms of the check runs: from both sides of the takeoff, near and far, at the sweep's 16 ms tick and the bot's 50 ms. */
    private static int[][] starts(Edge e, Plat from) {
        int[][] out = new int[2 * RUN_OFFSETS.length][];
        int i = 0;
        for (int ms : new int[]{16, 50}) {
            for (int d : RUN_OFFSETS) {
                out[i++] = new int[]{Math.max(from.x1() + BotBody.ARRIVE, Math.min(from.x2() - BotBody.ARRIVE, e.x() + d)), ms};
            }
        }
        return out;
    }

    /** Drops the edges the engine does not take a body across: every check run must land on the target platform. A jump onto a ledge too narrow for that keeps the takeoffs where most runs land, if at least half of them do (he tries again from the floor below). A jump is checked at every level of LEVELS (`fits`): on a narrow ledge each level keeps its own best takeoffs, which only add ways to a ledge the base stats already reach. */
    private void keepCarried(List<Edge> es, java.util.Set<Integer> atBase) {
        es.removeIf(e -> !plats.containsKey(e.to()));
        Map<Edge, int[]> landed = new HashMap<>();
        List<Map<Integer, Integer>> best = new ArrayList<>();
        for (int l = 0; l < LEVELS.length; l++) {
            best.add(new HashMap<>());
        }
        for (Edge e : es) {
            if (e.kind() != Kind.PORTAL) {
                int[] n = new int[LEVELS.length];
                n[0] = carried(e, 0);
                for (int l = 1; l < n.length && (hitOrMiss(e) || n[0] >= runsNeeded(e)); l++) {
                    n[l] = carried(e, l);
                }
                landed.put(e, n);
                if (hitOrMiss(e)) {
                    for (int l = 0; l < n.length; l++) {
                        best.get(l).merge(e.to(), n[l], Math::max);
                    }
                }
            }
        }
        java.util.Set<Integer> reached = new java.util.HashSet<>(atBase); // targets some edge reaches at the base stats
        es.stream().filter(e -> e.kind() == Kind.PORTAL || lands(e, landed.get(e), 0, best)).forEach(e -> reached.add(e.to()));
        es.removeIf(e -> {
            if (e.kind() == Kind.PORTAL) {
                return false;
            }
            int mask = 0;
            for (int l = 0; l < LEVELS.length; l++) {
                mask |= lands(e, landed.get(e), l, best) ? 1 << l : 0;
            }
            boolean keep = (mask & 1) != 0 || e.kind() == Kind.JUMP && hitOrMiss(e) && mask != 0 && reached.contains(e.to());
            if (keep && mask != (1 << LEVELS.length) - 1) { // usable() reads a missing one as landing at every level
                fits.put(e, mask);
            }
            return !keep;
        });
        java.util.Set<Integer> walked = new java.util.HashSet<>();
        es.stream().filter(BotNavGraph::walkOff).forEach(d -> walked.add(d.to()));
        es.removeIf(e -> e.kind() == Kind.JUMP && walked.contains(e.to()) && e.toY() > takeoffY(e)); // a fall he walks into needs no jump
    }

    /** Check runs of `e` that must land at one level: every one, or (a hit-or-miss ledge) at least half and as many as its best takeoff. */
    private int runsNeeded(Edge e) {
        return simulated.contains(e) ? RUN_OFFSETS.length : 2 * RUN_OFFSETS.length;
    }

    private boolean lands(Edge e, int[] n, int level, List<Map<Integer, Integer>> best) {
        return hitOrMiss(e) ? n[level] >= RUN_OFFSETS.length && n[level] >= best.get(level).get(e.to()) : n[level] >= runsNeeded(e);
    }

    /** The levels (bits of LEVELS) a body with these stats needs an edge to land at: the ones just under and just over its stats. */
    static int need(BotPhysics phys) {
        int lo = 0, hi = -1;
        for (int i = 0; i < LEVELS.length; i++) {
            if (LEVELS[i][0] <= phys.speedStat() && LEVELS[i][1] <= phys.jumpStat()) {
                lo = i;
            }
            if (hi < 0 && LEVELS[i][0] >= phys.speedStat() && LEVELS[i][1] >= phys.jumpStat()) {
                hi = i;
            }
        }
        return 1 << lo | (hi < 0 ? 0 : 1 << hi);
    }

    /** Whether a body that needs these levels (0: any edge) can take `e`. */
    boolean usable(Edge e, int need) {
        return (fits.getOrDefault(e, (1 << LEVELS.length) - 1) & need) == need;
    }

    private int takeoffY(Edge e) {
        Foothold f = floorAt(e.from(), e.x(), e.toY());
        return f == null ? plats.get(e.from()).y() : footingY(f, e.x());
    }

    /** A fall off the end of a floor. */
    private static boolean walkOff(Edge e) {
        return e.kind() == Kind.DROP && e.landX() != e.x();
    }

    private boolean hitOrMiss(Edge e) {
        return e.kind() == Kind.JUMP && (narrow(e.to()) || tight.contains((long) e.from() << 32 | e.to()));
    }

    /** How many of the check runs end on the target platform, for a body with these stats; a run from a spot he cannot stand on counts as one that does. */
    int carried(Edge e, int level) {
        return carried(e, LEVELS[level][0], LEVELS[level][1], starts(e, plats.get(e.from())));
    }

    private record Hop(Edge e, int speed, int jump) {
    }

    private final Map<Hop, Boolean> hops = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether `e` lands for a body with just these stats: LEVELS are only samples of them. Run once per edge and stats, at the bot's own tick. */
    boolean lands(Edge e, BotPhysics phys) {
        if (e.kind() == Kind.PORTAL || hitOrMiss(e) && java.util.Arrays.stream(LEVELS).anyMatch(l -> l[0] == phys.speedStat() && l[1] == phys.jumpStat())) { // need() has asked for that level already
            return true;
        }
        Hop h = new Hop(e, Math.min(phys.speedStat(), BotPhysics.MAX_SPEED_STAT), Math.min(phys.jumpStat(), BotPhysics.MAX_JUMP_STAT));
        Boolean known = hops.get(h);
        if (known == null) {
            int[][] runs = java.util.Arrays.stream(starts(e, plats.get(e.from()))).filter(r -> r[1] == 50 || hitOrMiss(e)).toArray(int[][]::new);
            known = carried(e, h.speed(), h.jump(), runs) >= (hitOrMiss(e) ? (runs.length + 1) / 2 : runs.length);
            hops.put(h, known);
        }
        return known;
    }

    private int carried(Edge e, int speed, int jump, int[][] runs) {
        Plat from = plats.get(e.from());
        Foothold at = floorAt(e.from(), e.x(), e.kind() == Kind.JUMP || e.kind() == Kind.DROP ? e.toY() : from.y()); // stacked floors of one platform: the takeoff is the one nearest its target
        int refY = at == null ? from.y() : footingY(at, e.x());
        int landed = 0, slid = 0;
        long carryMs = CARRY_MS + (e.grabY() == Integer.MAX_VALUE ? 0 : (long) (Math.abs(e.grabY() - e.toY()) * 2000 / WALK_SPEED)) // a long rope climb: at least half walk speed
                + (e.via() == null ? 0 : (long) (viaClimb(e) * 2000 / WALK_SPEED) + e.via().length / 4 * 1000L); // each catch: a hop and a fall
        for (int[] run : runs) {
            int sx = run[0];
            Foothold f = floorAt(e.from(), sx, refY);
            if (f == null) {
                continue;
            }
            BotBody b = new BotBody(field, sx, footingY(f, sx), 0);
            b.phys.setStats(speed, jump);
            boolean left = false, ok = false, jumped = false;
            for (long t = run[1]; t <= carryMs; t += run[1]) {
                int keys = b.keys(e, from, plats.get(e.to()));
                jumped |= (keys & BotPhysics.JUMP) != 0;
                b.advance(t, keys);
                left |= b.busy();
                if (left && !b.busy() && (!jumped || e.grabY() != Integer.MAX_VALUE) && platformOf(b.phys, new Point(b.phys.xi(), b.phys.yi())) == e.from()) { // a step on the run-up, not the hop; or a rope missed: he jumps for it again
                    left = false;
                } else if (left && !b.busy()) {
                    for (int i = 0; i < SETTLE_MS; i += 50) { // a steep landing slides him off
                        b.advance(t + i + 50, 0);
                    }
                    ok = !b.busy() && platformOf(b.phys, new Point(b.phys.xi(), b.phys.yi())) == e.to();
                    break;
                }
            }
            if (ok) {
                landed++;
            } else if (slidesOff(e.from(), f, sx)) {
                slid++;
            }
        }
        return landed == 0 ? 0 : landed + slid;
    }

    /** Nobody starts from here: the floor is so steep that he slides off the platform standing still (a ramp's foot). */
    private boolean slidesOff(int plat, Foothold f, int x) {
        return slides.computeIfAbsent((long) f.getId() << 32 | x & 0xFFFFFFFFL, k -> {
            BotBody b = new BotBody(field, x, footingY(f, x), 0);
            for (int t = 50; t <= SETTLE_MS; t += 50) {
                b.advance(t, 0);
            }
            return b.busy() || platformOf(b.phys, new Point(b.phys.xi(), b.phys.yi())) != plat;
        });
    }

    /** `f` links to `o` but `o` does not link back and continues elsewhere on the side `f` touches: `f` branches off there as its own tier. */
    private static boolean forkBranch(Map<Integer, Foothold> byId, Foothold f, Foothold o) {
        if (o.getPrev() == f.getId() || o.getNext() == f.getId()) {
            return false;
        }
        boolean viaPrev = f.getPrev() == o.getId();
        int fx = viaPrev ? f.getX1() : f.getX2(), fy = viaPrev ? f.getY1() : f.getY2();
        boolean atNext = Math.abs(o.getX2() - fx) + Math.abs(o.getY2() - fy) <= Math.abs(o.getX1() - fx) + Math.abs(o.getY1() - fy);
        Foothold q = byId.get(atNext ? o.getNext() : o.getPrev());
        return q != null && !q.isWall() && (q.getPrev() == o.getId() || q.getNext() == o.getId())
                && Math.abs(slope(f) - slope(q)) > 0.5; // twin chains that merge a step later are one floor
    }

    private static double slope(Foothold f) {
        return f.isWall() ? 0 : (double) (f.getY2() - f.getY1()) / (f.getX2() - f.getX1());
    }

    private static int root(Map<Integer, Integer> parent, int id) {
        while (parent.get(id) != id) {
            parent.put(id, parent.get(parent.get(id)));
            id = parent.get(id);
        }
        return id;
    }

    private static String name(int id) {
        return "Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img";
    }

    private void add(Edge e) {
        graph.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e);
    }

    /** The client refuses some down-jump columns (a same-level floor beside), so every column he may stand on at the spot must work. */
    private boolean downJumps(Foothold f, int x) {
        for (int dx = -BotBody.ARRIVE; dx <= BotBody.ARRIVE; dx += BotBody.ARRIVE) {
            int px = Math.max(Math.min(f.getX1(), f.getX2()), Math.min(Math.max(f.getX1(), f.getX2()), x + dx));
            int py = footingY(f, px);
            if (!VecCtrlUser.downJumpFloor(field.space, field.space.getFoothold(f.getId()), px, py) || field.space.getLadderOrRope(px, py, px, py + 10) != null) { // DOWN beside a rope grabs it
                return false;
            }
        }
        return true;
    }

    // ponytail: samples every 20 px; jump arcs ignore ceilings and walls
    private void addMoves(Foothold f) {
        int from = platformOf.get(f.getId());
        int lo = Math.min(f.getX1(), f.getX2());
        int hi = Math.max(f.getX1(), f.getX2());
        int step = narrow(from) ? BotBody.ARRIVE / 2 : 20;
        for (int x = lo; ; x = Math.min(x + step, hi)) {
            int y = footingY(f, x);
            Foothold below = tree.findBelow(new Point(x, y + 5));
            if (field.reaches(x) && downJumps(f, x) && below != null && platformOf.get(below.getId()) != from && footingY(below, x) - y < MAX_DOWN_JUMP
                    && under(below, x - BotBody.ARRIVE, y + 5) && under(below, x + BotBody.ARRIVE, y + 5)) {
                add(new Edge(from, platformOf.get(below.getId()), Kind.DROP, x, x, footingY(below, x)));
            }
            for (int dx = -100; dx <= 100; dx += 20) {
                addJump(from, x, y, dx, null, 0);
            }
            if (x == hi) {
                break;
            }
        }
        for (int[] end : new int[][]{{lo, -12}, {hi, 12}}) { // walking off either end of the platform
            if (end[0] != span.get(from)[end[1] < 0 ? 0 : 1]) {
                continue;
            }
            int y = footingY(f, end[0]);
            Foothold w = wall.get((f.getX1() < f.getX2()) == (end[1] > 0) ? f.getNext() : f.getPrev());
            if (w != null) { // the floor ends in a wall: a cliff face he can only clear by jumping out, not a barrier rising above the floor
                int dir = Integer.signum(end[1]);
                int lx = end[0] + dir * CLIFF_OUT;
                Foothold land = tree.findBelow(new Point(lx, y + 5));
                if (Math.min(w.getY1(), w.getY2()) >= y - 1 && land != null && platformOf.get(land.getId()) != from && field.reaches(lx)) {
                    add(new Edge(from, platformOf.get(land.getId()), Kind.JUMP, end[0] - dir * CLIFF_BACK, lx, footingY(land, lx)));
                }
                continue;
            }
            Foothold at = tree.findBelow(new Point(end[0] + end[1], y - 30));
            Foothold below = tree.findBelow(new Point(end[0] + end[1], y + 5));
            if (field.reaches(end[0] + end[1]) && (at == null || platformOf.get(at.getId()) != from) && below != null && platformOf.get(below.getId()) != from) {
                add(new Edge(from, platformOf.get(below.getId()), Kind.DROP, end[0], end[0] + end[1], footingY(below, end[0] + end[1])));
            }
        }
    }

    /** A jump from (x, y) landing dx further, if the arc is open and the floor there is one he can reach; `want` (null: any) picks the target platforms, `past` px are allowed over the reach of a plain walking jump. */
    private void addJump(int from, int x, int y, int dx, java.util.function.IntPredicate want, int past) {
        Foothold up = tree.findBelow(new Point(x + dx, y - MAX_JUMP_UP));
        if (!field.reaches(x) || up == null || up.isWall() || platformOf.get(up.getId()) == from || want != null && !want.test(platformOf.get(up.getId()))) {
            return;
        }
        int h = y - footingY(up, x + dx);
        if ((h >= 1 || dx != 0 && h >= -MAX_DOWN_JUMP) && h <= MAX_JUMP_UP && Math.abs(dx) <= WALK_SPEED * airtime(h) + past
                && (narrow(platformOf.get(up.getId())) || under(up, x + dx + Integer.signum(dx) * OVERSHOOT, y - MAX_JUMP_UP)
                && (dx != 0 || past > 0 || under(up, x - BotBody.ARRIVE, y - MAX_JUMP_UP) && under(up, x + BotBody.ARRIVE, y - MAX_JUMP_UP)))
                && (dx == 0 || narrow(from) || (dx < 0 ? span.get(from)[1] - x : x - span.get(from)[0]) >= RUN_ROOM)
                && clearsFloors(x, y, dx, h, platformOf.get(up.getId()))) {
            add(new Edge(from, platformOf.get(up.getId()), Kind.JUMP, x, x + dx, y - h));
        }
    }

    /** The coarse 20 px grid of addMoves steps over a ledge that only a jump from one spot reaches (a step onto the rim of a floor): platforms no jump or drop yet links get a second look every 10 px. */
    private void addFinerJumps(Foothold f, Map<Integer, java.util.Set<Integer>> linked) {
        int from = platformOf.get(f.getId());
        int lo = Math.min(f.getX1(), f.getX2()), hi = Math.max(f.getX1(), f.getX2());
        java.util.Set<Integer> done = linked.getOrDefault(from, java.util.Set.of());
        for (int x = lo; x <= hi; x += 10) {
            for (int dx = -100; dx <= 100; dx += 10) {
                addJump(from, x, footingY(f, x), dx, to -> !done.contains(to), 0);
            }
        }
    }

    private boolean narrow(int platform) {
        int[] s = span.get(platform);
        return s[1] - s[0] <= NARROW;
    }

    /** Whether the falling half of a jump (rise h, then drop to the same height, dx across) clears every floor above the target: one in the way catches him short. */
    private boolean clearsFloors(int x, int y, int dx, int h, int target) {
        double apex = JUMP_SPEED / GRAVITY, end = airtime(h);
        double prev = y - JUMP_SPEED * apex + GRAVITY / 2 * apex * apex;
        for (double t = apex; t <= end + 0.016; t += 0.008) {
            int px = x + (int) (Integer.signum(dx) * Math.min(Math.abs(dx), WALK_SPEED * t));
            double py = y - JUMP_SPEED * t + GRAVITY / 2 * t * t;
            Foothold fl = tree.findBelow(new Point(px, (int) prev));
            if (fl != null && !fl.isWall() && footingY(fl, px) <= py) {
                return footingY(fl, px) >= y - h - 3 || platformOf.get(fl.getId()) == target;
            }
            prev = py;
        }
        return true;
    }

    /** Whether `f`'s platform is the floor first below (x, probeY): a down-jump from anywhere within ARRIVE of the takeoff lands on it. */
    private boolean under(Foothold f, int x, int probeY) {
        Foothold b = tree.findBelow(new Point(x, probeY));
        return b != null && platformOf.get(b.getId()).equals(platformOf.get(f.getId()));
    }

    private void addPortal(Point a, Point b) {
        Foothold from = tree.findBelow(new Point(a.x, a.y - 10)), to = tree.findBelow(new Point(b.x, b.y - 10));
        if (from != null && to != null && !from.isWall() && !to.isWall() && footingY(from, a.x) - a.y <= BotTravel.REACH_Y && !platformOf.get(from.getId()).equals(platformOf.get(to.getId()))) {
            add(new Edge(platformOf.get(from.getId()), platformOf.get(to.getId()), Kind.PORTAL, a.x, b.x, footingY(to, b.x)));
        }
    }

    private static int gapX(Foothold f, int x) {
        return Math.max(0, Math.max(Math.min(f.getX1(), f.getX2()) - x, x - Math.max(f.getX1(), f.getX2())));
    }

    /** Rope top sits on the upper floor (y1 is about 2 px under it); the bottom hangs 30-50 px above the lower one. Every other floor the rope crosses or hangs just above (the client grabs from 10 px above y1 down to 80 px under y2 by a jump) is a way on, and a sideways hop at a floor's height is a way off. A floor under the rope is stood on; one whose end is off the rope's x (up to what a jump reaches) is a running jump that catches the rope in the air. */
    private void addRope(int x, int y1, int y2, boolean ladder) {
        ropes.add(new int[]{x, y1, y2, ladder ? 1 : 0});
        Kind k = ladder ? Kind.LADDER : Kind.ROPE;
        int grab = Math.max(y1, y2) + 5;
        Foothold top = tree.findBelow(new Point(x, y1 - 10)), bottom = tree.findBelow(new Point(x, y2));
        top = top != null && footingY(top, x) <= y1 + 8 ? top : null;
        bottom = bottom != null && footingY(bottom, x) <= y2 + 80 ? bottom : null;
        int t = top == null ? -1 : platformOf.get(top.getId()), b = bottom == null ? -1 : platformOf.get(bottom.getId());
        boolean pair = top != null && bottom != null && t != b;
        Map<Integer, Integer> ways = new HashMap<>();
        List<int[]> offs = new ArrayList<>();
        ropeOn.add(ways);
        ropeOff.add(offs);
        Map<Integer, int[]> take = new HashMap<>();
        ropeTake.add(take);
        if (top != null) {
            offs.add(new int[]{t, x, footingY(top, x), 0});
        }
        if (bottom != null) {
            offs.add(new int[]{b, x, footingY(bottom, x), 0});
        }
        if (pair) {
            ways.put(b, grab);
            take.put(b, new int[]{inside(b, x), Edge.NO_GRAB});
            add(new Edge(b, t, k, inside(b, x), x, footingY(top, x), grab));
            add(new Edge(t, b, k, x, x, footingY(bottom, x)));
        }
        Map<Integer, Foothold> on = new HashMap<>();
        Map<Integer, Foothold> beside = new HashMap<>();
        for (Foothold f : floorList) {
            int gap = gapX(f, x), p = platformOf.get(f.getId());
            int fy = footingY(f, Math.max(Math.min(f.getX1(), f.getX2()), Math.min(x, Math.max(f.getX1(), f.getX2()))));
            if (fy < y1 - 10 || fy > y2 + 80) {
                continue;
            }
            if (gap == 0) {
                if (on.get(p) == null || gapX(on.get(p), x) > gap) {
                    on.put(p, f);
                }
            } else if (!on.containsKey(p) && gap <= sideReach(fy, y2) && (beside.get(p) == null || gapX(beside.get(p), x) > gap)) {
                beside.put(p, f);
            }
        }
        List<Object[]> hops = new ArrayList<>(); // {target platform, landX, hop y, side}
        for (Foothold f : floorList) {
            for (int side = -1; side <= 1; side += 2) {
                for (int h = 0; h <= HOP_FALL_MAX; h += 20) { // off higher up he falls further out: a floor beside the rope but past the level hop
                    int lx = x + side * (int) (HOP_VX * (HOP_VY + Math.sqrt(HOP_VY * HOP_VY + 2 * GRAVITY * h)) / GRAVITY), fy = footingY(f, lx);
                    if (Math.min(f.getX1(), f.getX2()) <= lx && lx <= Math.max(f.getX1(), f.getX2()) && fy - h >= y1 - HOP_RISE && fy - h <= y2 - CLIMB_TICK_PX && under(f, lx, fy - h - HOP_RISE)) {
                        hops.add(new Object[]{platformOf.get(f.getId()), lx, fy - h, side});
                        offs.add(new int[]{platformOf.get(f.getId()), lx, fy - h, side});
                        break;
                    }
                }
            }
        }
        for (Map.Entry<Integer, Foothold> en : on.entrySet()) {
            int g = footingY(en.getValue(), x) <= y1 ? Integer.MAX_VALUE : grab;
            ways.putIfAbsent(en.getKey(), g);
            int tx = g == grab ? inside(en.getKey(), x) : x; // DOWN grabs a rope's top only right at it
            take.put(en.getKey(), new int[]{tx, Edge.NO_GRAB});
            addWays(en.getKey(), tx, Edge.NO_GRAB, g, k, x, top, bottom, pair, t, b, hops);
        }
        for (Map.Entry<Integer, Foothold> en : beside.entrySet()) {
            if (on.containsKey(en.getKey())) {
                continue;
            }
            Foothold f = en.getValue();
            int a = en.getKey(), end = clampX(f, x), dir = Integer.signum(x - end);
            ways.putIfAbsent(a, grab);
            boolean stand = Math.abs(x - end) <= GRAB_X; // a straight jump from a few px in catches it; further out only a running jump does
            for (int back : stand ? new int[]{STAND_IN, 20} : new int[]{0, 20}) {
                int tx = end - dir * back, by = stand && back == STAND_IN ? Edge.NO_GRAB : x;
                if (span.get(a)[0] <= tx && tx <= span.get(a)[1]) {
                    take.putIfAbsent(a, new int[]{tx, by});
                    addWays(a, tx, by, grab, k, x, top, bottom, pair, t, b, hops);
                }
            }
        }
    }

    /** Where to stand under a rope that hangs over a floor's last few px: far enough in that coasting to a stop does not carry him off, near enough to catch it. */
    private int inside(int p, int x) {
        int[] s = span.get(p);
        return s[1] - s[0] < 2 * BotBody.ARRIVE ? x : Math.max(s[0] + BotBody.ARRIVE, Math.min(s[1] - BotBody.ARRIVE, x));
    }

    private static int clampX(Foothold f, int x) {
        return Math.max(Math.min(f.getX1(), f.getX2()), Math.min(x, Math.max(f.getX1(), f.getX2())));
    }

    /** How far out a jump from floor height fy flies before it falls to the rope's bottom reach: the client catches within 10 px sideways while the rope is in reach. */
    private static int sideReach(int fy, int y2) {
        double t = (JUMP_SPEED + Math.sqrt(JUMP_SPEED * JUMP_SPEED + 2 * GRAVITY * Math.max(0, y2 + 20 - fy))) / GRAVITY;
        return (int) (WALK_SPEED * t) + GRAB_X;
    }

    /** The edges off platform `a` onto a rope at x: up to its top, down to its foot, and sideways hops at the floors beside it. */
    private void addWays(int a, int tx, int grabX, int g, Kind k, int x, Foothold top, Foothold bottom, boolean pair, int t, int b, List<Object[]> hops) {
        if (top != null && a != t && !(pair && a == b)) {
            add(new Edge(a, t, k, tx, x, footingY(top, x), g, 0, null, grabX));
        }
        if (bottom != null && a != b && !(pair && a == t)) {
            add(new Edge(a, b, k, tx, x, footingY(bottom, x), g, 0, null, grabX));
        }
        for (Object[] h : hops) {
            if ((int) h[0] != a) {
                add(new Edge(a, (int) h[0], k, tx, (int) h[1], (int) h[2], g, (int) h[3], null, grabX));
            }
        }
    }

    static final int MAX_CATCHES = 8; // ropes caught in mid-air one after another: the Orbis cloud climbs take seven

    /** Rope i to rope j: the height on i of a hop off sideways, UP held, that catches j as he falls past it (the client grabs within 10 px only while falling); MIN_VALUE when j is out of reach. */
    private int catchY(int i, int j) {
        int[] a = ropes.get(i), r = ropes.get(j);
        int dx = Math.max(Math.abs(r[0] - a[0]) - GRAB_X, (int) Math.ceil(HOP_VX * HOP_VY / GRAVITY) + 1); // the first point of the grab window where he is falling
        double t = dx / HOP_VX;
        if (dx > Math.abs(r[0] - a[0]) + GRAB_X || Math.abs(r[0] - a[0]) <= GRAB_X) { // still rising all through the window
            return Integer.MIN_VALUE;
        }
        int fall = (int) (GRAVITY * t * t / 2 - HOP_VY * t);
        int hy = Math.max(a[1] + 5, r[1] + 20 - fall); // as high as both ropes allow
        return hy > a[2] - 5 || hy + fall > r[2] - 20 ? Integer.MIN_VALUE : hy;
    }

    /** From each rope with a way on, the ropes caught in mid-air one after another (fewest catches first), then the last one's ways off that no rope before gives: one edge each, the chain in `via` (4 ints a rope caught: its x, the height he leaves it at, the hop side, where he lands or the next rope's x). */
    private void addCatches() {
        for (int i = 0; i < ropes.size(); i++) {
            if (ropeOn.get(i).isEmpty()) {
                continue;
            }
            Map<Integer, Integer> prev = new HashMap<>();
            prev.put(i, -1);
            java.util.Set<Integer> reached = new java.util.HashSet<>();
            ropeOff.get(i).forEach(o -> reached.add(o[0])); // only what rope i alone does not reach
            List<Integer> frontier = List.of(i);
            for (int depth = 0; depth < MAX_CATCHES && !frontier.isEmpty(); depth++) {
                List<Integer> next = new ArrayList<>();
                for (int a : frontier) {
                    for (int j = 0; j < ropes.size(); j++) {
                        if (!prev.containsKey(j) && catchY(a, j) != Integer.MIN_VALUE) {
                            prev.put(j, a);
                            next.add(j);
                        }
                    }
                }
                java.util.Set<Integer> got = new java.util.HashSet<>();
                for (int f : next) {
                    List<Integer> chain = new ArrayList<>();
                    for (int r = f; r >= 0; r = prev.get(r)) {
                        chain.add(0, r);
                    }
                    for (int[] off : ropeOff.get(f)) {
                        if (!reached.contains(off[0])) {
                            got.add(off[0]);
                            addChain(chain, off);
                        }
                    }
                }
                reached.addAll(got);
                frontier = next;
            }
        }
    }

    private void addChain(List<Integer> chain, int[] off) {
        int i = chain.get(0), n = chain.size() - 1;
        int[] via = new int[4 * n];
        for (int m = 1; m <= n; m++) {
            int[] r = ropes.get(chain.get(m));
            if (m < n) {
                int[] nx = ropes.get(chain.get(m + 1));
                via[4 * m - 4] = r[0];
                via[4 * m - 3] = catchY(chain.get(m), chain.get(m + 1));
                via[4 * m - 2] = nx[0] > r[0] ? 1 : -1;
                via[4 * m - 1] = nx[0];
            } else {
                via[4 * m - 4] = r[0];
                via[4 * m - 3] = off[2];
                via[4 * m - 2] = off[3];
                via[4 * m - 1] = off[1];
            }
        }
        int[] a = ropes.get(i), first = ropes.get(chain.get(1));
        int hy = catchY(i, chain.get(1)), side = first[0] > a[0] ? 1 : -1;
        Kind k = a[3] == 1 ? Kind.LADDER : Kind.ROPE;
        for (Map.Entry<Integer, Integer> on : ropeOn.get(i).entrySet()) {
            int[] take = ropeTake.get(i).get(on.getKey());
            if (off[0] != on.getKey() && take != null) { // no take: a ledge beside the rope with no takeoff on it
                add(new Edge(on.getKey(), off[0], k, take[0], first[0], hy, on.getValue(), side, via, take[1]));
            }
        }
    }

    /** Height climbed on the ropes of a catch chain after the first hop, px. */
    static int viaClimb(Edge e) {
        int[] v = e.via();
        int total = 0, y = e.toY();
        for (int s = 0; v != null && s < v.length; s += 4) {
            total += Math.abs(v[s + 1] - y);
            y = v[s + 1];
        }
        return total;
    }

    /** Where the edge leaves him: the last rope's landing for a catch chain. */
    static int arriveX(Edge e) {
        return e.via() == null ? e.landX() : e.via()[e.via().length - 1];
    }

    abstract int platformOf(BotPhysics phys, Point p);

    /** Seconds to rise h px and come back down to that height. */
    static double airtime(int h) {
        return (JUMP_SPEED + Math.sqrt(Math.max(0, (double) JUMP_SPEED * JUMP_SPEED - 2.0 * GRAVITY * h))) / GRAVITY;
    }

    public static int footingY(Foothold f, int x) {
        return f.getX1() == f.getX2() ? f.getY1()
                : f.getY1() + (f.getY2() - f.getY1()) * (x - f.getX1()) / (f.getX2() - f.getX1());
    }

    private static int gap(Foothold f, int x) {
        return Math.max(0, Math.max(Math.min(f.getX1(), f.getX2()) - x, x - Math.max(f.getX1(), f.getX2())));
    }
}
