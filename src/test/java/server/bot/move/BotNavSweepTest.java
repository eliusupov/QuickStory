package server.bot.move;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotMaps;
import server.bot.physics.BotPhysics;
import server.maps.Foothold;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Report, not a gate: walks every BotNav edge of common Victoria Island maps with the real body and physics and prints pass/fail. */
@Tag("sim")
class BotNavSweepTest {
    private static final int[] MAPS = {100000000, 100010000, 100020000, 100030000, 100040000, 100040100, 101000000, 101010000, 101010100,
            101020000, 101030000, 101030100, 101040000, 102000000, 102010000, 102020000, 102030000, 102040000, 103000000, 103010000,
            103020000, 103030000, 103000101, 103000102, 105040300, 105040301, 105040302, 105040304, 105070001};
    private static final int MAX_MS = 15_000;
    private static final boolean FULL = "full".equals(System.getProperty("bot.sweep"));

    /** Null on success, else why not. */
    private static String walk(MapleMap map, BotNav nav, BotNav.Edge e) {
        BotNav.Plat from = nav.plats.get(e.from());
        BotBody body = null;
        for (int d : new int[]{-80, 80, -40, 40, 0}) {
            int x = e.x() + d;
            if (x < from.x1() || x > from.x2()) {
                continue;
            }
            Foothold fh = map.getFootholds().findBelow(new Point(x, from.y() - 30));
            if (fh != null && nav.platformAt(new Point(x, BotNav.footingY(fh, x))) == e.from()) {
                body = new BotBody(BotPhysics.forMap(map), x, BotNav.footingY(fh, x), 0);
                break;
            }
        }
        if (body == null) {
            return "no start spot on platform " + e.from();
        }
        Point start = new Point(body.phys.xi(), body.phys.yi());
        BotRoute route = new BotRoute();
        boolean left = false, grabbed = false;
        for (long t = 0; t < MAX_MS; t += 50) {
            Point p = new Point(body.phys.xi(), body.phys.yi());
            grabbed |= body.phys.climbing();
            int keys;
            if (body.busy()) {
                left = true;
                keys = route.busy(nav, body);
            } else {
                int at = nav.platformAt(p);
                if (at == e.to()) {
                    return null;
                }
                if (left && at != e.from()) {
                    return "fell to platform " + at + " at " + p.x + "," + p.y;
                }
                keys = Math.max(0, route.toward(nav, body, at, e.to(), p.x));
            }
            body.advance(t + 50, keys);
        }
        Point p = new Point(body.phys.xi(), body.phys.yi());
        String where = " at " + p.x + "," + p.y + " from " + start.x + "," + start.y + " edge x" + e.x() + "->" + e.landX() + "," + e.toY();
        boolean rope = e.kind() == BotNav.Kind.ROPE || e.kind() == BotNav.Kind.LADDER;
        if (body.phys.climbing()) {
            return "never exited rope top, stuck" + where;
        }
        if (rope && !grabbed) {
            return "never grabbed rope" + where;
        }
        return (nav.platformAt(p) == e.from() ? "never left platform" : "ended on platform " + nav.platformAt(p)) + where;
    }

    @Test
    void sweep() {
        int total = 0;
        StringBuilder table = new StringBuilder();
        Map<String, Integer> reasons = new HashMap<>();
        java.util.Arrays.stream(MAPS).parallel().forEach(id -> { // nav builds are most of the time: all maps at once, BotNav caches them
            try {
                BotNav.of(BotMaps.real(id));
            } catch (RuntimeException ignored) { // reported by the walk below
            }
        });
        for (int id : MAPS) {
            MapleMap map;
            BotNav nav;
            try {
                map = BotMaps.real(id);
                nav = BotNav.of(map);
            } catch (Exception ex) {
                System.out.println("[sweep] " + id + " unreadable: " + ex);
                continue;
            }
            if (nav == null) {
                System.out.println("[sweep] " + id + " not walkable (swim/fly)");
                continue;
            }
            Map<BotNav.Kind, int[]> stat = new EnumMap<>(BotNav.Kind.class);
            List<String> fails = new ArrayList<>();
            Map<Integer, List<BotNav.Edge>> full = new HashMap<>(nav.graph);
            try {
                List<BotNav.Edge> edges = new ArrayList<>(full.values().stream().flatMap(List::stream).toList());
                if (!FULL) {
                    edges.sort(java.util.Comparator.comparingInt(BotNav.Edge::from).thenComparingInt(BotNav.Edge::to).thenComparingInt(BotNav.Edge::x));
                    java.util.Collections.shuffle(edges, new java.util.Random(id));
                    edges = edges.subList(0, Math.min(5, edges.size()));
                }
                for (BotNav.Edge e : edges) {
                    nav.graph.clear();
                    nav.graph.put(e.from(), List.of(e));
                    String why;
                    try {
                        why = walk(map, nav, e);
                    } catch (Exception ex) {
                        why = "threw " + ex;
                    }
                    int[] s = stat.computeIfAbsent(e.kind(), k -> new int[2]);
                    s[1]++;
                    total++;
                    if (why == null) {
                        s[0]++;
                    } else {
                        fails.add(e.kind() + " " + e.from() + "->" + e.to() + ": " + why);
                        reasons.merge(e.kind() + " " + why.replaceAll("[0-9-]+", "#"), 1, Integer::sum);
                    }
                }
            } finally {
                nav.graph.clear();
                nav.graph.putAll(full);
            }
            stat.forEach((k, s) -> table.append(String.format("%-10d %-7s %d/%d%n", id, k, s[0], s[1])));
            System.out.println("[sweep] " + id + " first failures:");
            fails.stream().limit(3).forEach(f -> System.out.println("[sweep]   " + f));
        }
        System.out.println("[sweep] map        kind    pass/total\n" + table);
        reasons.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(15)
                .forEach(r -> System.out.println("[sweep] " + r.getValue() + "x " + r.getKey()));
        assertTrue(total > 0, "sweep walked no edges");
    }
}
