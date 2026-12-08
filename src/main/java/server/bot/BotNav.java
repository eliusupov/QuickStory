package server.bot;

import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.maps.Foothold;
import server.maps.FootholdTree;
import server.maps.Portal;
import server.maps.MapleMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Platform graph of one map: connected foothold chains, linked by fall/drop, jump and rope/ladder edges. */
final class BotNav {
    static final double WALK_SPEED = BotPhysics.WALK_PX_S;
    static final double JUMP_SPEED = BotPhysics.JUMP_PX_S;
    static final double GRAVITY = BotPhysics.GRAVITY_PX_S2;
    private static final int MAX_DOWN_JUMP = VecCtrlUser.DOWN_JUMP_RANGE; // the client refuses a down-jump when the floor below is this far or more
    private static final int OVERSHOOT = 25; // air steering cannot stop faster: speed^2 / (2 * 0.025 px/tick^2) is 20 px, plus the steering deadband
    private static final int CLIFF_BACK = 20; // takeoff this far before a cliff wall: he must be 50 px up when he reaches it
    private static final int CLIFF_OUT = 40;
    private static final int[] RUN_OFFSETS = {-310, -190, -110, -37, 0, 37, 110, 190, 310}; // where the engine check starts, from the takeoff (uneven, so bumpy floors vary the phase)
    private static final long CARRY_MS = 8000;
    private static final int SETTLE_MS = 800;
    private static final int NARROW = 2 * OVERSHOOT; // a ledge this narrow cannot hold the overshoot margins on both sides: only the engine check decides
    private static final int RUN_ROOM = 16; // floor behind the takeoff he needs to reach walking speed before it
    private static final int MAX_JUMP_UP = (int) (JUMP_SPEED * JUMP_SPEED / (2 * GRAVITY)); // the apex of a full jump
    private static final double HOP_VY = JUMP_SPEED * 0.5; // JustJump on a rope (0x9f902e): half the jump's vy, 1.3 x walk speed sideways
    private static final double HOP_VX = WALK_SPEED * 1.3;
    private static final int HOP_RISE = (int) (HOP_VY * HOP_VY / (2 * GRAVITY));
    private static final int HOP_DX = (int) (HOP_VX * 2 * HOP_VY / GRAVITY); // a hop back to its own height lands this far out

    enum Kind { DROP, JUMP, ROPE, LADDER, PORTAL } // PORTAL: up at a portal whose target is on this same map

    /** Leave `from` at x (walking on it), arrive on `to` at landX / toY. A rope is only grabbed from grabY up: a stub rope below it would catch him first (MAX_VALUE: grabbed by DOWN at its top). hop -1 / 1: leaves the rope sideways at the floor's height, 0: at its top or bottom. */
    record Edge(int from, int to, Kind kind, int x, int landX, int toY, int grabY, int hop) {
        Edge(int from, int to, Kind kind, int x, int landX, int toY) {
            this(from, to, kind, x, landX, toY, Integer.MAX_VALUE, 0);
        }

        Edge(int from, int to, Kind kind, int x, int landX, int toY, int grabY) {
            this(from, to, kind, x, landX, toY, grabY, 0);
        }
    }

    /** A platform's span, plus its centre standing point. */
    record Plat(int id, int x1, int x2, int cx, int y) {
        Point centre() {
            return new Point(cx, y);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(BotNav.class);
    private static final Map<Integer, Optional<BotNav>> CACHE = new ConcurrentHashMap<>();

    private final FootholdTree tree;
    private final BotPhysics.Field field;
    private final Map<Long, Integer> platformAtCache = new java.util.concurrent.ConcurrentHashMap<>(); // findBelow sorts a list per call; bots stand on the same few points
    private static final int PLATFORM_CACHE_MAX = 50_000;
    private final List<Foothold> floorList = new ArrayList<>();
    private final Map<Integer, Foothold> wall = new HashMap<>(); // vertical footholds
    private final Map<Integer, Integer> platformOf = new HashMap<>(); // foothold id -> platform id
    final Map<Integer, List<Edge>> graph = new HashMap<>();
    final Map<Integer, Plat> plats = new HashMap<>();
    private final List<int[]> ropes = new ArrayList<>(); // {x, y1, y2, ladder}
    private final Map<Integer, int[]> span = new HashMap<>(); // platform id -> {x1, x2}

    /** Null when the map cannot be walked (swim / fly / unreadable): the bot then only replays the owner's moves. */
    static BotNav of(MapleMap map) {
        return CACHE.computeIfAbsent(map.getId(), id -> {
            try {
                return Optional.of(new BotNav(map));
            } catch (Exception e) {
                log.warn("Bot does not walk map {}: {}", id, e.toString());
                return Optional.empty();
            }
        }).orElse(null);
    }

    private BotNav(MapleMap map) {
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
            int[] s = span.computeIfAbsent(platformOf.get(f.getId()), k -> new int[]{Integer.MAX_VALUE, Integer.MIN_VALUE});
            s[0] = Math.min(s[0], Math.min(f.getX1(), f.getX2()));
            s[1] = Math.max(s[1], Math.max(f.getX1(), f.getX2()));
        }
        for (Foothold f : floors) {
            addMoves(f);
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
        graph.values().forEach(this::keepCarried);
    }

    /** The floor of platform `p` at x whose height is nearest `y`, or null. */
    private Foothold floorAt(int p, int x, int y) {
        Foothold best = null;
        for (Foothold f : floorList) {
            if (platformOf.get(f.getId()) == p && Math.min(f.getX1(), f.getX2()) <= x && x <= Math.max(f.getX1(), f.getX2())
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

    /** Drops the edges the engine does not take a body across: every check run must land on the target platform. A jump onto a ledge too narrow for that keeps the takeoffs where most runs land, if at least half of them do (he tries again from the floor below). */
    private void keepCarried(List<Edge> es) {
        es.removeIf(e -> !plats.containsKey(e.to()));
        Map<Edge, Integer> landed = new HashMap<>();
        Map<Integer, Integer> best = new HashMap<>();
        for (Edge e : es) {
            if (e.kind() != Kind.PORTAL) {
                int n = carried(e);
                landed.put(e, n);
                if (hitOrMiss(e)) {
                    best.merge(e.to(), n, Math::max);
                }
            }
        }
        es.removeIf(e -> e.kind() != Kind.PORTAL && (hitOrMiss(e) ? landed.get(e) < RUN_OFFSETS.length || landed.get(e) < best.get(e.to()) : landed.get(e) < 2 * RUN_OFFSETS.length));
    }

    private boolean hitOrMiss(Edge e) {
        return e.kind() == Kind.JUMP && narrow(e.to());
    }

    /** How many of the check runs end on the target platform. */
    int carried(Edge e) {
        Plat from = plats.get(e.from());
        Foothold at = floorAt(e.from(), e.x(), from.y());
        int refY = at == null ? from.y() : footingY(at, e.x());
        int landed = 0;
        for (int[] run : starts(e, from)) {
            int sx = run[0];
            Foothold f = floorAt(e.from(), sx, refY);
            if (f == null) {
                continue;
            }
            BotBody b = new BotBody(field, sx, footingY(f, sx), 0);
            boolean left = false, ok = false, jumped = false;
            for (long t = run[1]; t <= CARRY_MS; t += run[1]) {
                int keys = b.keys(e, from);
                jumped |= (keys & BotPhysics.JUMP) != 0;
                b.advance(t, keys);
                left |= b.busy();
                if (left && !b.busy() && !jumped && platformOf(b.phys, new Point(b.phys.xi(), b.phys.yi())) == e.from()) { // a step on the run-up, not the hop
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
            }
        }
        return landed;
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
                Foothold up = tree.findBelow(new Point(x + dx, y - MAX_JUMP_UP));
                if (!field.reaches(x) || up == null || up.isWall() || platformOf.get(up.getId()) == from) {
                    continue;
                }
                int h = y - footingY(up, x + dx);
                if ((h >= 1 || dx != 0 && h >= -MAX_DOWN_JUMP) && h <= MAX_JUMP_UP && Math.abs(dx) <= WALK_SPEED * airtime(h)
                        && (narrow(platformOf.get(up.getId())) || under(up, x + dx + Integer.signum(dx) * OVERSHOOT, y - MAX_JUMP_UP)
                        && (dx != 0 || under(up, x - BotBody.ARRIVE, y - MAX_JUMP_UP) && under(up, x + BotBody.ARRIVE, y - MAX_JUMP_UP)))
                        && (dx == 0 || narrow(from) || (dx < 0 ? span.get(from)[1] - x : x - span.get(from)[0]) >= RUN_ROOM)
                        && clearsFloors(x, y, dx, h, platformOf.get(up.getId()))) {
                    add(new Edge(from, platformOf.get(up.getId()), Kind.JUMP, x, x + dx, y - h));
                }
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
        if (from != null && to != null && !from.isWall() && !to.isWall() && !platformOf.get(from.getId()).equals(platformOf.get(to.getId()))) {
            add(new Edge(platformOf.get(from.getId()), platformOf.get(to.getId()), Kind.PORTAL, a.x, b.x, footingY(to, b.x)));
        }
    }

    /** Rope top sits on the upper floor (y1 is about 2 px under it); the bottom hangs 30-50 px above the lower one. Every other floor the rope crosses or hangs just above (the client grabs from 10 px above y1 down to 80 px under y2 by a jump) is a way on, and a sideways hop at a floor's height is a way off. */
    private void addRope(int x, int y1, int y2, boolean ladder) {
        ropes.add(new int[]{x, y1, y2, ladder ? 1 : 0});
        Kind k = ladder ? Kind.LADDER : Kind.ROPE;
        int grab = Math.max(y1, y2) + 5;
        Foothold top = tree.findBelow(new Point(x, y1 - 10));
        Foothold bottom = tree.findBelow(new Point(x, y2));
        top = top != null && footingY(top, x) <= y1 + 8 ? top : null;
        bottom = bottom != null && footingY(bottom, x) <= y2 + 80 ? bottom : null;
        int t = top == null ? -1 : platformOf.get(top.getId()), b = bottom == null ? -1 : platformOf.get(bottom.getId());
        boolean pair = top != null && bottom != null && t != b;
        if (pair) {
            add(new Edge(b, t, k, x, x, footingY(top, x), grab));
            add(new Edge(t, b, k, x, x, footingY(bottom, x)));
        }
        Map<Integer, Foothold> on = new HashMap<>();
        for (Foothold f : floorList) {
            int fy = footingY(f, x);
            if (Math.min(f.getX1(), f.getX2()) <= x && x <= Math.max(f.getX1(), f.getX2()) && fy >= y1 - 10 && fy <= y2 + 80) {
                on.putIfAbsent(platformOf.get(f.getId()), f);
            }
        }
        List<Object[]> hops = new ArrayList<>(); // {target platform, landX, floor y, side}
        for (Foothold f : floorList) {
            for (int side = -1; side <= 1; side += 2) {
                int lx = x + side * HOP_DX, fy = footingY(f, lx);
                if (Math.min(f.getX1(), f.getX2()) <= lx && lx <= Math.max(f.getX1(), f.getX2()) && fy >= y1 - HOP_RISE && fy <= y2 && under(f, lx, fy - HOP_RISE)) {
                    hops.add(new Object[]{platformOf.get(f.getId()), lx, fy, side});
                }
            }
        }
        for (Map.Entry<Integer, Foothold> en : on.entrySet()) {
            int a = en.getKey();
            int g = footingY(en.getValue(), x) <= y1 ? Integer.MAX_VALUE : grab;
            if (top != null && a != t && !(pair && a == b)) {
                add(new Edge(a, t, k, x, x, footingY(top, x), g));
            }
            if (bottom != null && a != b && !(pair && a == t)) {
                add(new Edge(a, b, k, x, x, footingY(bottom, x), g));
            }
            for (Object[] h : hops) {
                if ((int) h[0] != a) {
                    add(new Edge(a, (int) h[0], k, x, (int) h[1], (int) h[2], g, (int) h[3]));
                }
            }
        }
    }

    /** Seconds to rise h px and come back down to that height. */
    static double airtime(int h) {
        return (JUMP_SPEED + Math.sqrt((double) JUMP_SPEED * JUMP_SPEED - 2.0 * GRAVITY * h)) / GRAVITY;
    }

    static int footingY(Foothold f, int x) {
        return f.getX1() == f.getX2() ? f.getY1()
                : f.getY1() + (f.getY2() - f.getY1()) * (x - f.getX1()) / (f.getX2() - f.getX1());
    }

    private static int gap(Foothold f, int x) {
        return Math.max(0, Math.max(Math.min(f.getX1(), f.getX2()) - x, x - Math.max(f.getX1(), f.getX2())));
    }

    /** Horizontal gap to the platform's span plus the height difference. */
    static int distance(Plat p, Point from) {
        return Math.max(0, Math.max(p.x1() - from.x, from.x - p.x2())) + Math.abs(p.y() - from.y);
    }

    /** Platforms reachable from `here` (itself first), nearest first, at most `max`; narrow ledges are left out. */
    List<Plat> near(int here, Point from, int max) {
        Map<Integer, Edge> reach = bfs(here);
        List<Plat> out = new ArrayList<>();
        for (Plat p : plats.values()) {
            if (p.id() != here && reach.containsKey(p.id()) && p.x2() - p.x1() >= 60) {
                out.add(p);
            }
        }
        out.sort(java.util.Comparator.comparingInt(p -> distance(p, from)));
        out = new ArrayList<>(out.subList(0, Math.min(max, out.size())));
        if (plats.containsKey(here)) {
            out.add(0, plats.get(here));
        }
        return out;
    }

    private volatile java.util.Set<Integer> spawnPlats;

    /** Platforms a mob can be on: one with a spawn point of the map (a walker never leaves its platform) or with a mob standing on it now. */
    java.util.Set<Integer> mobPlatforms(MapleMap map) {
        java.util.Set<Integer> spawns = spawnPlats;
        if (spawns == null) {
            spawns = new java.util.HashSet<>();
            for (java.awt.Point sp : map.getMonsterSpawnPoints()) {
                spawns.add(platformAt(sp));
            }
            spawnPlats = spawns;
        }
        java.util.Set<Integer> out = new java.util.HashSet<>(spawns);
        for (server.life.Monster m : map.getAllMonsters()) {
            out.add(platformAt(m.getPosition()));
        }
        return out;
    }

    /** Centre of the nearest reachable platform no mob can be on (his own first, then by distance), or null. */
    Point calmSpot(MapleMap map, int here, Point from) {
        java.util.Set<Integer> mobs = mobPlatforms(map);
        for (Plat p : near(here, from, Integer.MAX_VALUE)) {
            if (!mobs.contains(p.id())) {
                return p.id() == here ? from : p.centre();
            }
        }
        return null;
    }

    static final int HANG_ABOVE = 110; // a mob on the floor reaches about this far up
    static final int HANG_BELOW_TOP = 30; // under the upper floor, mobs on it cannot touch him

    /** The nearest rope or ladder up from platform `here` with a stretch out of every mob's reach, or null. */
    Edge hangRope(int here, Point from) {
        Plat p = plats.get(here);
        Edge best = null;
        for (Edge e : graph.getOrDefault(here, List.of())) {
            if (p != null && (e.kind() == Kind.ROPE || e.kind() == Kind.LADDER) && e.hop() == 0 && e.toY() < p.y() && hangY(e, p) >= e.toY() + HANG_BELOW_TOP
                    && (best == null || Math.abs(e.x() - from.x) < Math.abs(best.x() - from.x))) {
                best = e;
            }
        }
        return best;
    }

    /** The rope up from platform `here` that a spot hangs on (a portal in the middle of a rope: x within the client's 10 px grab, higher than he can reach from the floor), as an edge to climb, or null. */
    Edge ropeTo(int here, Point spot) {
        for (int[] r : ropes) {
            Foothold f = Math.abs(r[0] - spot.x) <= 10 && r[1] < spot.y && spot.y <= r[2] ? floorAt(here, r[0], r[2]) : null;
            if (f != null && footingY(f, r[0]) >= r[1] - 10 && footingY(f, r[0]) <= r[2] + 80 && spot.y < footingY(f, r[0]) - BotTravel.REACH_Y) {
                return new Edge(here, here, r[3] == 1 ? Kind.LADDER : Kind.ROPE, r[0], r[0], r[1], r[2] + 5);
            }
        }
        return null;
    }

    /** The lowest point of the rope that is out of reach of mobs on its foot platform. */
    static int hangY(Edge e, Plat foot) {
        return Math.min(e.grabY() - 5, foot.y() - HANG_ABOVE);
    }

    /** Where `p` lies from `from`, in words: "above-left, 120px up". */
    static String relative(Plat p, Point from) {
        int dy = from.y - p.y();
        String v = dy > 50 ? "above" : dy < -50 ? "below" : "";
        String h = from.x < p.x1() ? "right" : from.x > p.x2() ? "left" : "";
        String dir = v.isEmpty() || h.isEmpty() ? v + h : v + "-" + h;
        return (dir.isEmpty() ? "nearby" : dir) + (v.isEmpty() ? "" : ", " + Math.abs(dy) + "px " + (dy > 0 ? "up" : "down"));
    }

    /** The nearest of `ps` lying up / down / left / right of `from`, or null. */
    static Plat toward(List<Plat> ps, Point from, String dir) {
        Plat best = null;
        for (Plat p : ps) {
            boolean ok = switch (dir) {
                case "up" -> from.y - p.y() > 50;
                case "down" -> p.y() - from.y > 50;
                case "left" -> p.x2() < from.x;
                case "right" -> p.x1() > from.x;
                default -> false;
            };
            if (ok && (best == null || distance(p, from) < distance(best, from))) {
                best = p;
            }
        }
        return best;
    }

    /** The floor point under (x, y - tol) if it is at most tol below y (the client's Teleport lands within 80 px, v84 0x995fe0), else null. */
    Point groundNear(int x, int y, int tol) {
        Foothold f = tree.findBelow(new Point(x, y - tol));
        return f == null || f.isWall() || footingY(f, x) > y + tol ? null : new Point(x, footingY(f, x));
    }

    /** Platform id under p, or -1. */
    int platformAt(Point p) {
        long key = ((long) p.x << 32) ^ (p.y & 0xffffffffL);
        Integer hit = platformAtCache.get(key);
        if (hit == null) {
            if (platformAtCache.size() > PLATFORM_CACHE_MAX) {
                platformAtCache.clear();
            }
            hit = lookupPlatform(p);
            platformAtCache.put(key, hit);
        }
        return hit;
    }

    private int lookupPlatform(Point p) {
        Foothold f = tree.findBelow(new Point(p.x, p.y - 3));
        if (f == null) {
            f = tree.findBelow(new Point(p.x, p.y - 30));
        }
        return f == null ? -1 : platformOf.getOrDefault(f.getId(), -1);
    }

    /** The platform he stands on: the foothold the physics put him on, which decides over overlapping tiers. */
    int platformOf(BotPhysics phys, Point p) {
        return phys.onGround() ? platformOf.getOrDefault(phys.foothold(), platformAt(p)) : platformAt(p);
    }

    private final Map<Integer, Map<Integer, Edge>> reachCache = new java.util.concurrent.ConcurrentHashMap<>(); // the graph never changes after construction

    /** Read-only: shared by every caller. */
    Map<Integer, Edge> bfs(int from) {
        return reachCache.computeIfAbsent(from, f -> bfs(graph, f));
    }

    /** Edge used to first reach each platform (from itself is absent). */
    static Map<Integer, Edge> bfs(Map<Integer, List<Edge>> g, int from) {
        Map<Integer, Edge> prev = new HashMap<>();
        ArrayDeque<Integer> q = new ArrayDeque<>();
        q.add(from);
        while (!q.isEmpty()) {
            int p = q.poll();
            for (Edge e : g.getOrDefault(p, List.of())) {
                if (e.to() != from && !prev.containsKey(e.to())) {
                    prev.put(e.to(), e);
                    q.add(e.to());
                }
            }
        }
        return prev;
    }

    /** Edges from `from` to `to`, empty when equal, null when unreachable. */
    static List<Edge> path(Map<Integer, Edge> prev, int from, int to) {
        ArrayDeque<Edge> out = new ArrayDeque<>();
        for (int p = to; p != from; p = out.peekFirst().from()) {
            Edge e = prev.get(p);
            if (e == null) {
                return null;
            }
            out.addFirst(e);
        }
        return new ArrayList<>(out);
    }

    /** Next move on the way from `from` to `to`: the takeoff of that hop nearest to x. */
    Edge step(int from, int to, int x) {
        List<Edge> route = path(bfs(from), from, to);
        if (route == null || route.isEmpty()) {
            return null;
        }
        int next = route.get(0).to();
        Edge best = null;
        for (Edge e : graph.get(from)) {
            if (e.to() == next && (best == null || Math.abs(e.x() - x) < Math.abs(best.x() - x))) {
                best = e;
            }
        }
        return best;
    }
}
