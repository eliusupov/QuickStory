package server.bot.move;

import server.bot.physics.BotPhysics;
import server.maps.MapleMap;
import server.maps.Portal;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static server.bot.physics.BotPhysics.*;

/**
 * Ways through a swim map, which BotNav (a walker's platform graph) does not cover. The map is cut into CELL px cells; from
 * the first spot the body reached in a cell, each key set is held in the engine until he is in another cell, and that is a
 * link. Only cells the body reaches from the portals exist, so a cell behind a wall or under a floor is never a goal.
 */
public final class BotSwim {
    static final int CELL = 30;
    static final int HOLD_MAX_TICKS = 25; // 750 ms: a key set that moves him out of no cell in that time is no link
    static final int MAX_CELLS = 40_000;
    static final int[] ACTS = {LEFT, RIGHT, UP | JUMP, DOWN, LEFT | UP | JUMP, RIGHT | UP | JUMP, LEFT | DOWN, RIGHT | DOWN, DOWN | JUMP,
            LEFT | JUMP, RIGHT | JUMP};
    private static final Map<Integer, Optional<BotSwim>> CACHE = new ConcurrentHashMap<>();
    private static final java.util.Set<Integer> ASKED = ConcurrentHashMap.newKeySet();

    final int left, top, cols, rows;
    final Map<Integer, Point> rep = new HashMap<>(); // cell -> the spot the body first reached in it
    final Map<Integer, int[]> to = new HashMap<>(); // cell -> neighbour cell per ACTS index, -1 none

    /** The graph of a swim map, null while it is built (then it is asked for) or when the map is no swim map. */
    public static BotSwim of(MapleMap map) {
        Optional<BotSwim> g = CACHE.get(map.getId());
        if (g != null) {
            return g.orElse(null);
        }
        BotPhysics.Field f = BotPhysics.forMap(map);
        if (f == null || !f.swim) {
            CACHE.put(map.getId(), Optional.empty());
            return null;
        }
        if (ASKED.add(map.getId())) {
            List<Point> seeds = new ArrayList<>();
            for (Portal p : map.getPortals()) {
                seeds.add(p.getPosition());
            }
            BotNav.background(() -> CACHE.put(map.getId(), Optional.of(new BotSwim(f, seeds))));
        }
        return null;
    }

    /** A reached node within 3 cells of the spot (as Pilot finds a goal): he can swim there. False while the graph builds. */
    public static boolean reaches(MapleMap map, int x, int y) {
        BotSwim g = of(map);
        return g != null && g.near(x, y, true, 3) >= 0;
    }

    /** A swim map whose graph may still be building. */
    public static boolean swimMap(MapleMap map) {
        BotPhysics.Field f = BotPhysics.forMap(map);
        return f != null && f.swim;
    }

    BotSwim(BotPhysics.Field f, List<Point> seeds) {
        left = f.space.mbrLeft;
        top = f.space.mbrTop;
        cols = (f.space.mbrRight - left) / CELL + 1;
        rows = (f.space.mbrBottom - top) / CELL + 1;
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (Point s : seeds) {
            BotPhysics p = new BotPhysics(f);
            p.place(s.x, s.y);
            for (int t = 0; t < 20 && !p.onGround(); t++) { // a portal over the sea floor: he settles first
                p.step(TICK_MS, 0);
            }
            int c = node(p);
            if (c >= 0 && rep.putIfAbsent(c, new Point(p.xi(), p.yi())) == null) {
                q.add(c);
            }
        }
        while (!q.isEmpty() && rep.size() < MAX_CELLS) {
            int c = q.poll();
            Point r = rep.get(c);
            int[] links = new int[ACTS.length];
            for (int a = 0; a < ACTS.length; a++) {
                BotPhysics p = new BotPhysics(f);
                p.place(r.x, r.y);
                int n = -1;
                for (int t = 0; t < HOLD_MAX_TICKS && !p.fellOut(); t++) {
                    p.step(TICK_MS, pulse(ACTS[a], p.input()));
                    int d = node(p);
                    if (d != c) {
                        n = d;
                        break;
                    }
                }
                links[a] = n;
                if (n >= 0 && rep.putIfAbsent(n, new Point(p.xi(), p.yi())) == null) {
                    q.add(n);
                }
            }
            to.put(c, links);
        }
        for (Map.Entry<Integer, int[]> e : to.entrySet()) {
            for (int n : e.getValue()) {
                if (n >= 0) {
                    from.computeIfAbsent(n, k -> new ArrayList<>()).add(e.getKey());
                }
            }
        }
        idx = new int[cols * rows * 2];
        Arrays.fill(idx, -1);
        int n = 0;
        for (int node : rep.keySet()) {
            idx[node] = n++;
        }
    }

    /** JUMP only on a fresh press, as a held key jumps once: every other step it is let go. */
    static int pulse(int keys, int last) {
        return (last & JUMP) != 0 ? keys & ~JUMP : keys;
    }

    int cell(int x, int y) {
        int cx = Math.floorDiv(x - left, CELL), cy = Math.floorDiv(y - top, CELL);
        return cx < 0 || cy < 0 || cx >= cols || cy >= rows ? -1 : cy * cols + cx;
    }

    /** A node is a cell and whether he stands on a floor in it: the same keys do other things standing and afloat. */
    int node(BotPhysics p) {
        int c = cell(p.xi(), p.yi());
        return c < 0 ? -1 : c * 2 + (p.onGround() ? 1 : 0);
    }

    /** The reached node nearest (x, y) within `radius` cells, his own footing first in his own cell; -1 none. */
    int near(int x, int y, boolean ground, int radius) {
        int c = cell(Math.max(left, x), Math.max(top, y));
        if (c >= 0 && rep.containsKey(c * 2 + (ground ? 1 : 0))) {
            return c * 2 + (ground ? 1 : 0);
        }
        int best = -1;
        long bestD = Long.MAX_VALUE;
        int cx = Math.floorDiv(x - left, CELL), cy = Math.floorDiv(y - top, CELL);
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                int nx = cx + dx, ny = cy + dy;
                if (nx < 0 || ny < 0 || nx >= cols || ny >= rows) {
                    continue;
                }
                for (int g = 0; g < 2; g++) {
                    int n = (ny * cols + nx) * 2 + g;
                    Point r = rep.get(n);
                    long d = r == null ? Long.MAX_VALUE : (long) (r.x - x) * (r.x - x) + (long) (r.y - y) * (r.y - y);
                    if (d < bestD) {
                        bestD = d;
                        best = n;
                    }
                }
            }
        }
        return best;
    }

    private final Map<Integer, List<Integer>> from = new HashMap<>(); // node -> nodes linking to it
    private final int[] idx; // node -> its place in a dist array, -1 never reached
    private final Map<Integer, int[]> dists = new ConcurrentHashMap<>();

    /** Links from every node into cell `goal`, by a backward search shared by all bots headed there. */
    int[] dist(int goal) {
        if (dists.size() > 256) {
            dists.clear();
        }
        return dists.computeIfAbsent(goal, gc -> {
            int[] d = new int[rep.size()];
            Arrays.fill(d, -1);
            ArrayDeque<Integer> q = new ArrayDeque<>();
            for (int g = 0; g < 2; g++) {
                if (rep.containsKey(gc * 2 + g)) {
                    d[idx[gc * 2 + g]] = 0;
                    q.add(gc * 2 + g);
                }
            }
            while (!q.isEmpty()) {
                int c = q.poll();
                for (int p : from.getOrDefault(c, List.of())) {
                    if (d[idx[p]] < 0) {
                        d[idx[p]] = d[idx[c]] + 1;
                        q.add(p);
                    }
                }
            }
            return d;
        });
    }

    /** ACTS index of the link from node `at` nearest cell `goal`, leaving out `blocked` links (link(at, act)); -1 none. */
    int firstStep(int at, int goal, java.util.Set<Long> blocked) {
        int[] d = dist(goal);
        int[] links = to.get(at);
        if (links == null) {
            return -1;
        }
        int best = -1, bestD = Integer.MAX_VALUE;
        for (int a = 0; a < links.length; a++) {
            int dn = links[a] < 0 || blocked.contains(link(at, a)) ? -1 : d[idx[links[a]]];
            if (dn >= 0 && dn < bestD) {
                bestD = dn;
                best = a;
            }
        }
        return best;
    }

    static long link(int from, int to) {
        return (long) from << 32 | (to & 0xffffffffL);
    }

    /** One bot's swim: the keys of the next link, re-planned at every new cell; a link that keeps him in his cell too long is left out a while. */
    public static final class Pilot {
        static final int STALL_MS = 1500, BLOCK_MS = 30_000, BACK_MS = 3000, ARRIVE_Y = CELL;
        public static final int ARRIVED = -1, NO_WAY = -2;
        private int cellAt = -1, act = -1, goalCell = -1;
        private final Map<Integer, Long> leftAt = new HashMap<>();
        private final Map<Integer, Integer> tookAt = new HashMap<>();
        private long since, blockedUntil, lastAt;
        private final java.util.Set<Long> blocked = new java.util.HashSet<>();

        /** Keys toward `dest` (0 = hold still while the graph builds), ARRIVED within `stop` px, NO_WAY when no way there. */
        public int keys(MapleMap map, BotBody body, Point dest, int stop, long now) {
            int x = body.phys.xi(), y = body.phys.yi();
            if (Math.abs(dest.x - x) <= stop && Math.abs(dest.y - y) <= Math.max(stop, ARRIVE_Y)) {
                return ARRIVED;
            }
            BotSwim g = of(map);
            if (g == null) {
                return swimMap(map) ? 0 : NO_WAY;
            }
            return keys(g, body, dest, now);
        }

        int keys(BotSwim g, BotBody body, Point dest, long now) {
            int x = body.phys.xi(), y = body.phys.yi();
            int here = g.near(x, y, body.phys.onGround(), 2), goalNode = g.near(dest.x, dest.y, true, 3);
            if (here < 0 || goalNode < 0) {
                return NO_WAY;
            }
            int goal = goalNode / 2;
            if (now >= blockedUntil) {
                blocked.clear();
            }
            if (now - lastAt > 2 * server.bot.BotRoster.SLOW_MS) { // not steered on the last steps (he stopped to swing): no stall and no way back counted across the pause
                cellAt = -1;
                leftAt.clear();
            }
            lastAt = now;
            if (here / 2 == goal) {
                cellAt = -1;
                return pulse(toward(body, dest), body.phys.input());
            }
            if (here != cellAt || goal != goalCell) {
                Long left = leftAt.get(here);
                Integer took = tookAt.get(here);
                if (left != null && took != null && now - left < BACK_MS) { // back where he was a moment ago: that link brought him round, not on
                    blocked.add(link(here, took));
                    blockedUntil = now + BLOCK_MS;
                }
                if (cellAt >= 0) {
                    leftAt.put(cellAt, now);
                }
                cellAt = here;
                goalCell = goal;
                since = now;
                act = g.firstStep(here, goal, blocked);
            } else if (now - since > STALL_MS) { // the engine took him nowhere from this spot: another way
                blocked.add(link(here, act));
                blockedUntil = now + BLOCK_MS;
                since = now;
                act = g.firstStep(here, goal, blocked);
            }
            if (act < 0 && !blocked.isEmpty()) { // every way on from here was left out: try them again, no way is only what the graph has none for
                blocked.clear();
                act = g.firstStep(here, goal, blocked);
            }
            if (act < 0) {
                cellAt = -1;
                return NO_WAY;
            }
            if (leftAt.size() > 64) {
                leftAt.clear();
                tookAt.clear();
            }
            tookAt.put(here, act);
            return pulse(ACTS[act], body.phys.input());
        }

        /** In the goal's own cell: straight at the spot. */
        private static int toward(BotBody body, Point dest) {
            int dx = dest.x - body.phys.xi(), dy = dest.y - body.phys.yi();
            int k = dx < -4 ? LEFT : dx > 4 ? RIGHT : 0;
            if (dy < -8) {
                k |= UP | JUMP;
            } else if (dy > 8) {
                k |= body.phys.onGround() ? DOWN | JUMP : DOWN;
            }
            return k;
        }
    }

    static void forget() {
        CACHE.clear();
        ASKED.clear();
    }

    @Override
    public String toString() {
        return "BotSwim " + rep.size() + " cells, " + Arrays.stream(new int[]{cols, rows}).boxed().toList();
    }
}
