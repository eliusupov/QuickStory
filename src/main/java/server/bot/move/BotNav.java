package server.bot.move;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.bot.life.BotTravel;
import server.bot.physics.BotPhysics;
import server.maps.Foothold;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Platform graph of one map, linked by fall/drop, jump and rope/ladder edges (built in BotNavGraph); path and spot queries. */
public final class BotNav extends BotNavGraph {
    private static final Logger log = LoggerFactory.getLogger(BotNav.class);
    private static final Map<Integer, Optional<BotNav>> CACHE = new ConcurrentHashMap<>();


    /** Null when the map cannot be walked (swim / fly / unreadable): the bot then only replays the owner's moves. */
    public static BotNav of(MapleMap map) {
        Optional<BotNav> o = CACHE.get(map.getId());
        if (o == null) {
            o = build(map);
        }
        return o.orElse(null);
    }

    private static Optional<BotNav> build(MapleMap map) {
        return CACHE.computeIfAbsent(map.getId(), id -> {
            try {
                return Optional.of(new BotNav(map));
            } catch (Exception e) {
                if (!"swim or fly map".equals(e.getMessage())) { // swim maps are BotSwim's, not a failure
                    log.warn("Bot does not walk map {}: {}", id, e.toString());
                }
                return Optional.empty();
            }
        });
    }

    private static final java.util.concurrent.ExecutorService BUILDER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-nav");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final java.util.Set<Integer> ASKED = ConcurrentHashMap.newKeySet();

    /** Runs on the one low-priority builder thread (BotSwim's graphs). */
    static void background(Runnable r) {
        BUILDER.execute(r);
    }

    /** Built (or known not to walk): `of` answers at once. */
    public static boolean ready(int mapId) {
        return CACHE.containsKey(mapId);
    }

    /** A tick thread that finds the map unbuilt asks for it here and waits in place; one low-priority thread builds them. */
    public static void request(MapleMap map) {
        if (ASKED.add(map.getId())) {
            BUILDER.execute(() -> of(map));
        }
    }

    /** Builds the maps from their WZ data in the background (server start), so no tick meets them cold. */
    public static void warm(java.util.Collection<Integer> mapIds) {
        BUILDER.execute(() -> {
            for (int id : mapIds) {
                if (!CACHE.containsKey(id) && ASKED.add(id)) {
                    try {
                        build(server.maps.MapFactory.loadMapFromWz(id, 0, 1, null));
                    } catch (Exception e) {
                        log.warn("Nav of map {} not warmed: {}", id, e.toString());
                    }
                }
            }
        });
    }

    private BotNav(MapleMap map) {
        super(map);
    }

    /** Horizontal gap to the platform's span plus the height difference. */
    static int distance(Plat p, Point from) {
        return Math.max(0, Math.max(p.x1() - from.x, from.x - p.x2())) + Math.abs(p.y() - from.y);
    }

    /** Platforms reachable from `here` (itself first), nearest first, at most `max`; narrow ledges are left out. */
    public List<Plat> near(int here, Point from, int max) {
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
    public java.util.Set<Integer> mobPlatforms(MapleMap map) {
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
    public Point calmSpot(MapleMap map, int here, Point from) {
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
    public Edge hangRope(int here, Point from) {
        Plat p = plats.get(here);
        Edge best = null;
        for (Edge e : graph.getOrDefault(here, List.of())) {
            if (p != null && (e.kind() == Kind.ROPE || e.kind() == Kind.LADDER) && e.hop() == 0 && e.grabX() == Edge.NO_GRAB && e.toY() < p.y() && hangY(e, p) >= e.toY() + HANG_BELOW_TOP
                    && (best == null || Math.abs(e.x() - from.x) < Math.abs(best.x() - from.x))) {
                best = e;
            }
        }
        return best;
    }

    /** The rope up from platform `here` that a spot hangs on (a portal in the middle of a rope or just above its top, within the portal reach: x within the client's 10 px grab, higher than he can reach from the floor), as an edge to climb, or null. */
    Edge ropeTo(int here, Point spot) {
        for (int i = 0; i < ropes.size(); i++) {
            int[] r = ropes.get(i);
            if (!onRope(r, spot)) {
                continue;
            }
            Foothold f = floorAt(here, r[0], r[2]);
            if (f != null && footingY(f, r[0]) >= r[1] - 10 && footingY(f, r[0]) <= r[2] + 80 && spot.y < footingY(f, r[0]) - BotTravel.REACH_Y) {
                return new Edge(here, here, r[3] == 1 ? Kind.LADDER : Kind.ROPE, r[0], r[0], r[1], r[2] + 5);
            }
            int[] take = ropeTake.get(i).get(here);
            if (take != null && take[1] != Edge.NO_GRAB) { // the rope stands off this floor's end: a running jump catches it
                return new Edge(here, here, r[3] == 1 ? Kind.LADDER : Kind.ROPE, take[0], r[0], r[1], r[2] + 5, 0, null, take[1]);
            }
        }
        return null;
    }

    private static boolean onRope(int[] r, Point spot) {
        return Math.abs(r[0] - spot.x) <= 10 && r[1] - BotTravel.REACH_Y < spot.y && spot.y <= r[2];
    }

    /** A spot on a rope that no floor under it reaches (its foot hangs high over the floor below): the takeoff on the nearest floor he can reach that a running jump catches it from (on that floor: its own takeoff); null when the rope is not that kind. */
    public Point ropeFoot(int here, Point spot) {
        Edge on = ropeTo(here, spot);
        if (on != null) {
            return on.grabX() == Edge.NO_GRAB ? null : new Point(on.x(), plats.get(here).y());
        }
        Point best = null;
        for (int i = 0; i < ropes.size(); i++) {
            if (!onRope(ropes.get(i), spot)) {
                continue;
            }
            for (Map.Entry<Integer, int[]> t : ropeTake.get(i).entrySet()) {
                Plat p = plats.get(t.getKey());
                if (p != null && t.getValue()[1] != Edge.NO_GRAB && (here < 0 || bfs(here).containsKey(p.id())) && (best == null || Math.abs(t.getValue()[0] - spot.x) < Math.abs(best.x - spot.x))) {
                    best = new Point(t.getValue()[0], p.y());
                }
            }
        }
        return best;
    }

    /** The lowest point of the rope that is out of reach of mobs on its foot platform. */
    public static int hangY(Edge e, Plat foot) {
        return Math.min(e.grabY() - 5, foot.y() - HANG_ABOVE);
    }

    /** Where `p` lies from `from`, in words: "above-left, 120px up". */
    public static String relative(Plat p, Point from) {
        int dy = from.y - p.y();
        String v = dy > 50 ? "above" : dy < -50 ? "below" : "";
        String h = from.x < p.x1() ? "right" : from.x > p.x2() ? "left" : "";
        String dir = v.isEmpty() || h.isEmpty() ? v + h : v + "-" + h;
        return (dir.isEmpty() ? "nearby" : dir) + (v.isEmpty() ? "" : ", " + Math.abs(dy) + "px " + (dy > 0 ? "up" : "down"));
    }

    /** The nearest of `ps` lying up / down / left / right of `from`, or null. */
    public static Plat toward(List<Plat> ps, Point from, String dir) {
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
    public Point groundNear(int x, int y, int tol) {
        Foothold f = tree.findBelow(new Point(x, y - tol));
        return f == null || f.isWall() || footingY(f, x) > y + tol ? null : new Point(x, footingY(f, x));
    }

    /** Room to stop at x: a late tick of walking does not carry him off an open end of the platform. */
    public boolean standable(int plat, int x) {
        Plat p = plats.get(plat);
        return p != null && x - p.x1() >= BotRoute.NARROW_PX / 2 && p.x2() - x >= BotRoute.NARROW_PX / 2;
    }

    /** The first floor under (x, y), or null. */
    public Point floorBelow(int x, int y) {
        Foothold f = tree.findBelow(new Point(x, y));
        return f == null || f.isWall() ? null : new Point(x, footingY(f, x));
    }

    /** Whether the floor under `at` is one he can walk to from platform `here` (unknown platforms count as yes). */
    public boolean reaches(int here, Point at) {
        int under = platformAt(at);
        return here < 0 || under < 0 || under == here || bfs(here).containsKey(under);
    }

    /** `at` when the floor under it is one he can reach from platform `here`, else the point on the nearest reachable platform (an island or a closed box under an NPC is no spot). */
    public Point reachable(int here, Point at) {
        int under = platformAt(at);
        if (here < 0 || under == here || bfs(here).containsKey(under)) {
            return at;
        }
        Plat best = null;
        for (Plat p : plats.values()) {
            if ((p.id() == here || bfs(here).containsKey(p.id())) && (best == null || distance(p, at) < distance(best, at))) {
                best = p;
            }
        }
        return best == null ? at : new Point(Math.max(best.x1(), Math.min(best.x2(), at.x)), best.y());
    }

    private static final int COORD_BITS = 22, ID_BITS = 20, COORD_OFF = 1 << (COORD_BITS - 1);

    /** Platform id under p, or -1. */
    public int platformAt(Point p) {
        return platformAt(p.x, p.y);
    }

    /** platformAt(new Point(px, py)); no Point on a cache hit. */
    public int platformAt(int px, int py) {
        long x = (long) px + COORD_OFF, y = (long) py + COORD_OFF;
        if (x < 0 || y < 0 || x >> COORD_BITS != 0 || y >> COORD_BITS != 0) {
            return lookupPlatform(new Point(px, py));
        }
        long key = x << (COORD_BITS + ID_BITS) | y << ID_BITS;
        int slot = (int) (((x * 31 + y) * 0x9E3779B1L) >>> 8) & (platformAtCache.length() - 1);
        long e = platformAtCache.get(slot);
        if (e != 0 && (e & ~((1L << ID_BITS) - 1)) == key) {
            return (int) (e & ((1L << ID_BITS) - 1)) - 1;
        }
        int id = lookupPlatform(new Point(px, py));
        if (id >= -1 && id + 1 < (1 << ID_BITS) - 1) {
            platformAtCache.set(slot, key | (id + 1));
        }
        return id;
    }

    /** How far the floor under (x, y) lies below it; MAX_VALUE with no floor. */
    public int floorGap(int x, int y) {
        long kx = (long) x + COORD_OFF, ky = (long) y + COORD_OFF;
        if (kx < 0 || ky < 0 || kx >> COORD_BITS != 0 || ky >> COORD_BITS != 0) {
            return floorGapAt(x, y);
        }
        long key = kx << (COORD_BITS + ID_BITS) | ky << ID_BITS;
        int slot = (int) (((kx * 31 + ky) * 0x9E3779B1L) >>> 8) & (floorAtCache.length() - 1);
        long e = floorAtCache.get(slot);
        if (e != 0 && (e & ~((1L << ID_BITS) - 1)) == key) {
            long v = e & ((1L << ID_BITS) - 1); // 1: no floor, else floor y + FLOOR_OFF + 2
            return v == 1 ? Integer.MAX_VALUE : (int) (v - FLOOR_OFF - 2) - y;
        }
        Foothold f = tree.findBelow(new Point(x, y - 3));
        if (f == null) {
            floorAtCache.set(slot, key | 1);
            return Integer.MAX_VALUE;
        }
        int floor = footingY(f, x);
        long v = (long) floor + FLOOR_OFF + 2;
        if (v >= 2 && v < (1L << ID_BITS)) {
            floorAtCache.set(slot, key | v);
        }
        return floor - y;
    }

    private static final int FLOOR_OFF = 1 << (ID_BITS - 1);

    int floorGapAt(int x, int y) {
        Foothold f = tree.findBelow(new Point(x, y - 3));
        return f == null ? Integer.MAX_VALUE : footingY(f, x) - y;
    }

    int lookupPlatform(Point p) {
        Foothold f = tree.findBelow(new Point(p.x, p.y - 3));
        if (f == null || footingY(f, p.x) - p.y > BotTravel.REACH_Y) { // a portal sits a few px under its floor: the near floor, not the one far below
            Foothold near = tree.findBelow(new Point(p.x, p.y - 30));
            f = near != null ? near : f;
        }
        return f == null ? -1 : platformOf.getOrDefault(f.getId(), -1);
    }

    /** The platform he stands on: the foothold the physics put him on, which decides over overlapping tiers. */
    public int platformOf(BotPhysics phys, Point p) {
        return phys.onGround() ? platformOf.getOrDefault(phys.foothold(), platformAt(p)) : platformAt(p);
    }

    private final Map<Integer, Map<Integer, Edge>> reachCache = new java.util.concurrent.ConcurrentHashMap<>(); // the graph never changes after construction

    private final Map<Long, Map<Integer, Edge>> reachNeed = new java.util.concurrent.ConcurrentHashMap<>();

    /** Read-only: shared by every caller. */
    public Map<Integer, Edge> bfs(int from) {
        return reachCache.computeIfAbsent(from, f -> bfs(graph, f));
    }

    /** bfs over the edges a body that needs these levels can take (usable). */
    private Map<Integer, Edge> bfs(int from, int need) {
        return reachNeed.computeIfAbsent((long) from << 8 | need, k -> bfs(graph, from, e -> !usable(e, need)));
    }

    /** Edge used to first reach each platform (from itself is absent). */
    public static Map<Integer, Edge> bfs(Map<Integer, List<Edge>> g, int from) {
        return bfs(g, from, e -> false);
    }

    private static Map<Integer, Edge> bfs(Map<Integer, List<Edge>> g, int from, java.util.function.Predicate<Edge> avoid) {
        Map<Integer, Edge> prev = new HashMap<>();
        ArrayDeque<Integer> q = new ArrayDeque<>();
        q.add(from);
        while (!q.isEmpty()) {
            int p = q.poll();
            for (Edge e : g.getOrDefault(p, List.of())) {
                if (e.to() != from && !prev.containsKey(e.to()) && !avoid.test(e)) {
                    prev.put(e.to(), e);
                    q.add(e.to());
                }
            }
        }
        return prev;
    }

    /** Edges from `from` to `to`, empty when equal, null when unreachable. */
    public static List<Edge> path(Map<Integer, Edge> prev, int from, int to) {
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

    /** Missed hops of the same kind as `e`: same platforms, same way across (running left, straight up, running right). */
    private static int alike(Edge e, java.util.Set<Edge> avoid) {
        int n = 0;
        for (Edge f : avoid) {
            if (f.from() == e.from() && f.to() == e.to() && f.kind() == e.kind() && Integer.signum(f.landX() - f.x()) == Integer.signum(e.landX() - e.x())) {
                n++;
            }
        }
        return n;
    }

    /** Next move on the way from `from` to `to` without the edges in `avoid`: after a miss another way across (a straight-up jump for a running one, the other side), else the takeoff nearest to x. Once every hop onto that platform missed, the route goes round by another. A body that needs these levels (need) takes only the jumps that land at its stats; with none such the way is open to every edge. */
    Edge step(int from, int to, int x, java.util.Set<Edge> avoid, int need) {
        List<Edge> route = path(avoid.isEmpty() ? bfs(from, need) : bfs(graph, from, e -> avoid.contains(e) || !usable(e, need)), from, to);
        if (route == null && need != 0) {
            return step(from, to, x, avoid, 0);
        }
        if (route == null || route.isEmpty()) {
            return null;
        }
        int next = route.get(0).to();
        Edge best = null;
        for (Edge e : graph.get(from)) {
            if (e.to() == next && !avoid.contains(e) && usable(e, need) && (best == null || alike(e, avoid) < alike(best, avoid)
                    || alike(e, avoid) == alike(best, avoid) && Math.abs(e.x() - x) < Math.abs(best.x() - x))) {
                best = e;
            }
        }
        return best;
    }

    /** As step, along this bot's own cheapest route (BotPath) instead of the fewest hops. */
    Edge step(BotPath.Profile who, int from, int to, int x, java.util.Set<Edge> avoid, int need) {
        List<Edge> route = BotPath.route(this, who, from, to, x, avoid, need);
        if (route == null && need != 0) {
            return step(who, from, to, x, avoid, 0);
        }
        return route == null || route.isEmpty() ? null : route.get(0);
    }
}
