package server.bot;

import server.maps.MapleMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Whole-map farming: loops over the platforms where mobs spawn (circuit, built once per map from BotNav's reachability).
 * He always heads for the next circuit platform that has live mobs, fights there, and moves on the moment it is clear
 * (or after dwellMs); with no mobs anywhere he keeps walking the circuit until they respawn. He idles only rarely and briefly.
 * Camping (Bot.farmSpot) and plain following (`follow`) bypass it.
 */
final class BotFarm {
    private static final Logger log = LoggerFactory.getLogger(BotFarm.class);
    static final double IDLE_CHANCE = 0.08; // behavior: after clearing a platform he stands about for IDLE_MS this often, like a player glancing away
    static final long IDLE_MS = 3000;
    static final long LEG_MS = 40_000; // not there yet after this long: skip it
    private static final double SKIP_CHANCE = 0.15; // sometimes miss out one platform with mobs
    private static final int HOP_COST = 1000; // a platform change weighs more than any walk

    long dwellMs = 60_000; // a platform that keeps respawning mobs is left after this long
    volatile boolean follow; // owner said follow: the old behavior (busiest platform, back to the owner when empty)

    private static final Map<Integer, List<List<Integer>>> CIRCUITS = new ConcurrentHashMap<>();
    private static final Map<Integer, Map<Integer, Integer>> SPAWNS = new ConcurrentHashMap<>();
    private int mapId;
    private List<Integer> group;
    private int cur = -1;
    private boolean forced; // left a platform that kept respawning mobs: he walks off instead of swinging at what is in reach
    private boolean sent; // owner sent him to cur: no redirect on the way
    private long legAt;
    private long arrivedAt = -1;
    private long idleUntil = -1;
    private Point trip;
    private boolean active;

    BotFarm() {
        reset();
    }

    void reset() {
        forced = false;
        mapId = 0;
        group = null;
        cur = -1;
        sent = false;
        legAt = 0;
        arrivedAt = -1;
        idleUntil = -1;
        trip = null;
        active = false;
        follow = false;
        dwellMs = 60_000;
    }

    /** Circuits of the map: each a group of spawn platforms that reach each other (so the loop closes), biggest first. */
    static List<List<Integer>> circuits(BotNav nav, MapleMap map) {
        return CIRCUITS.computeIfAbsent(map.getId(), id -> {
            List<List<Integer>> c = tours(nav, map.getMonsterSpawnPoints());
            log.info("[bot] farm: circuits for map {}: platforms {}", id, c);
            return c;
        });
    }

    /** The platform in reach (`here` or in `reach`) with the most spawn points, other than `not`; the nearest on a tie. A bot farms there and stays. */
    static int spot(BotNav nav, MapleMap map, int here, Map<Integer, BotNav.Edge> reach, int not) {
        Map<Integer, Integer> spawns = SPAWNS.computeIfAbsent(map.getId(), id -> {
            Map<Integer, Integer> n = new HashMap<>();
            for (Point p : map.getMonsterSpawnPoints()) {
                int pl = nav.platformAt(p);
                if (pl >= 0) {
                    n.merge(pl, 1, Integer::sum);
                }
            }
            return n;
        });
        int best = -1;
        for (Map.Entry<Integer, Integer> e : spawns.entrySet()) {
            int p = e.getKey();
            if (p == not || p != here && !reach.containsKey(p) || !nav.plats.containsKey(p)) {
                continue;
            }
            if (best < 0 || e.getValue() > spawns.get(best) || e.getValue().equals(spawns.get(best)) && gap(nav, here, p) < gap(nav, here, best)) {
                best = p;
            }
        }
        return best >= 0 ? best : not >= 0 ? not : here;
    }

    private static int gap(BotNav nav, int a, int b) {
        return Math.abs(nav.plats.get(a).cx() - nav.plats.get(b).cx()) + Math.abs(nav.plats.get(a).y() - nav.plats.get(b).y());
    }

    /** Pure builder: spawn platforms grouped by mutual reachability, each group ordered nearest-neighbour from its leftmost platform. */
    static List<List<Integer>> tours(BotNav nav, Collection<Point> spawns) {
        Set<Integer> spawnPlats = new LinkedHashSet<>();
        for (Point p : spawns) {
            int pl = nav.platformAt(p);
            if (pl >= 0 && nav.plats.containsKey(pl)) {
                spawnPlats.add(pl);
            }
        }
        List<Integer> ids = spawnPlats.stream().sorted().toList();
        Map<Integer, Map<Integer, BotNav.Edge>> reach = new HashMap<>();
        for (int p : ids) {
            reach.put(p, nav.bfs(p));
        }
        List<List<Integer>> out = new ArrayList<>();
        Set<Integer> done = new LinkedHashSet<>();
        for (int root : ids) {
            if (done.contains(root)) {
                continue;
            }
            List<Integer> left = new ArrayList<>();
            for (int p : ids) {
                if (p == root || reach.get(root).containsKey(p) && reach.get(p).containsKey(root)) {
                    left.add(p);
                }
            }
            done.addAll(left);
            out.add(order(nav, left, reach));
        }
        out.sort(Comparator.comparingInt((List<Integer> g) -> -g.size()));
        return out;
    }

    private static List<Integer> order(BotNav nav, List<Integer> members, Map<Integer, Map<Integer, BotNav.Edge>> reach) {
        List<Integer> left = new ArrayList<>(members);
        List<Integer> out = new ArrayList<>();
        int at = left.stream().min(Comparator.comparingInt((Integer p) -> nav.plats.get(p).cx()).thenComparing(p -> p)).get();
        while (true) {
            out.add(at);
            left.remove((Integer) at);
            if (left.isEmpty()) {
                return out;
            }
            int from = at;
            at = left.stream().min(Comparator.comparingInt((Integer p) -> cost(nav, reach.get(from), from, p)).thenComparing(p -> p)).get();
        }
    }

    private static int cost(BotNav nav, Map<Integer, BotNav.Edge> prev, int from, int to) {
        List<BotNav.Edge> path = BotNav.path(prev, from, to);
        BotNav.Plat a = nav.plats.get(from);
        BotNav.Plat b = nav.plats.get(to);
        return (path == null ? 99 : path.size()) * HOP_COST + Math.abs(a.cx() - b.cx()) + Math.abs(a.y() - b.y());
    }

    /** One-off: head for this platform now (owner's "go up", "go to P3"), then carry on round the circuit from there. */
    void goTo(int map, int platform) {
        mapId = map;
        follow = false;
        cur = platform;
        sent = true;
        legAt = BotClock.now();
        arrivedAt = -1;
        log.info("[bot] farm: sent to platform {} by the owner", platform);
    }

    /** True while he walks to a platform the owner sent him to. */
    boolean ordered() {
        return sent;
    }

    void off() {
        active = false;
        trip = null;
    }

    /** True while this tick's target() was steered by the circuit. */
    boolean active() {
        return active;
    }

    /** True during the deliberate glance-away pause after a platform is cleared. */
    boolean idling(long now) {
        return active && idleUntil > now;
    }

    /** Where to walk when the platform he is heading for is not the one he stands on, else null. */
    Point travel() {
        return active ? trip : null;
    }

    /** True while he walks off a platform he overstayed or to where the owner sent him: no swinging at what is in reach on the way. */
    boolean leaving() {
        return active && (forced || sent) && trip != null;
    }

    /** The way there is closed: next platform on the next call. */
    void blocked() {
        legAt = 0;
        sent = false;
    }

    /** The circuit he is on: the one holding his platform, else the one he is on already, else the biggest he can reach. */
    private List<Integer> pick(List<List<Integer>> all, int here, Map<Integer, BotNav.Edge> reach) {
        for (List<Integer> g : all) {
            if (g.contains(here)) {
                return g;
            }
        }
        if (group != null && group.stream().anyMatch(reach::containsKey)) {
            return group;
        }
        for (List<Integer> g : all) {
            if (g.stream().anyMatch(reach::containsKey)) {
                return g;
            }
        }
        return null;
    }

    /** The platform he should be farming now, or -1 when the map has no usable circuit from here (old rule applies). mobPlats: platforms with farmable mobs he can reach. */
    int dest(BotNav nav, MapleMap map, int here, Set<Integer> mobPlats, long now) {
        off();
        List<List<Integer>> all = circuits(nav, map);
        if (mapId != map.getId()) {
            mapId = map.getId();
            group = null;
            cur = -1;
            sent = false;
        }
        Map<Integer, BotNav.Edge> reach = nav.bfs(here);
        List<Integer> g = pick(all, here, reach);
        if (g == null) {
            return -1;
        }
        if (g != group) {
            group = g;
            if (!sent) {
                cur = -1;
            }
            log.info("[bot] farm: circuit {} from platform {}", g, here);
        }
        boolean mobsHere = mobPlats.contains(here);
        if (cur >= 0 && here != cur && !reach.containsKey(cur)) {
            log.info("[bot] farm: no way from platform {} to {}", here, cur);
            cur = -1;
            sent = false;
        }
        if (cur < 0) {
            if (mobsHere) {
                cur = here; // mobs under his feet when he starts: farm them first
                legAt = now;
                arrivedAt = -1;
            } else {
                advance(nav, reach, here, mobPlats, now, "start");
            }
        }
        if (here == cur) {
            if (arrivedAt < 0) {
                arrivedAt = now;
                forced = false;
                idleUntil = -1;
                sent = false;
                log.info("[bot] farm: on platform {} ({})", here, mobsHere ? "mobs here" : "no mobs");
            }
            if (mobsHere) {
                idleUntil = -1;
                if (now - arrivedAt >= dwellMs) {
                    advance(nav, reach, here, mobPlats, now, "stayed " + dwellMs / 1000 + "s");
                }
            } else {
                if (idleUntil < 0) {
                    idleUntil = now + (Bot.rng().nextDouble() < IDLE_CHANCE ? IDLE_MS : 0);
                }
                if (now >= idleUntil) {
                    advance(nav, reach, here, mobPlats, now, "clear");
                }
            }
        } else if (!sent && !mobPlats.contains(cur) && mobPlats.stream().anyMatch(p -> p != cur)) {
            advance(nav, reach, here, mobPlats, now, "cleared before I got there");
        } else if (now - legAt >= LEG_MS) {
            advance(nav, reach, here, mobPlats, now, "not there after " + LEG_MS / 1000 + "s");
        }
        active = true;
        trip = cur == here ? null : nav.plats.get(cur).centre();
        return cur;
    }

    /** Next platform: the next circuit one with live mobs (sometimes the one after), else a mob platform off the circuit, else the next circuit one. */
    private void advance(BotNav nav, Map<Integer, BotNav.Edge> reach, int here, Set<Integer> mobPlats, long now, String why) {
        int n = group.size();
        int i = group.indexOf(cur);
        List<Integer> order = new ArrayList<>();
        if (i >= 0) {
            for (int k = 1; k < n; k++) {
                order.add(group.get((i + k) % n));
            }
            order.add(cur);
        } else {
            order.addAll(group);
            order.sort(Comparator.comparingInt((Integer p) -> p == here ? -1 : reach.containsKey(p) ? cost(nav, reach, here, p) : Integer.MAX_VALUE));
        }
        order.removeIf(p -> p != here && !reach.containsKey(p));
        List<Integer> withMobs = order.stream().filter(mobPlats::contains).toList();
        List<Integer> others = withMobs.stream().filter(p -> p != cur).toList();
        int next;
        if (!others.isEmpty()) {
            next = others.size() > 1 && Bot.rng().nextDouble() < SKIP_CHANCE ? others.get(1) : others.get(0);
        } else if (!withMobs.isEmpty()) {
            next = cur;
        } else {
            Integer off = mobPlats.stream().filter(p -> p != here && reach.containsKey(p)).min(Comparator.comparingInt(p -> cost(nav, reach, here, p))).orElse(null);
            next = off != null ? off : order.isEmpty() ? here : order.get(0);
        }
        sent = false;
        legAt = now;
        if (next != cur) {
            forced = why.startsWith("stayed");
            log.info("[bot] farm: next platform {} (from {}: {})", next, cur, why);
            cur = next;
            arrivedAt = -1;
        }
    }
}
