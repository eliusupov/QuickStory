package server.bot.move;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotMaps;
import server.bot.physics.BotPhysics;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Random walks across real maps at every speed (100 - 140) and jump (100 - 123) a bot can have: hops land where they were planned to. */
class BotFluidMoveTest {
    private static final int[] MAPS = {922010100, 922010200, 922010400, 922010500, 922010700, 922010800, 103000800, 104040000, 105070100, 220010500, 200000000, 540000100, 102040000};
    private static final int[][] STATS = {{100, 100}, {105, 102}, {110, 105}, {115, 110}, {120, 100}, {130, 115}, {140, 100}, {140, 120}, {140, 123}};
    private static final int ROUTES = 15, LIMIT_MS = 60_000, MISS_PCT = 5; // before the fixes 11 in 100 at full haste

    @BeforeEach
    void clock() {
        BotRouteLearn.reset();
        BotClock.useManual(1_000_000);
    }

    @AfterEach
    void system() {
        BotRouteLearn.reset();
        BotClock.useSystem();
    }

    @Test
    void hopsLandAtEverySpeedAndJump() {
        Arrays.stream(MAPS).parallel().forEach(id -> BotNav.of(BotMaps.real(id)));
        Map<String, int[]> byStat = new TreeMap<>(), byEdge = new HashMap<>();
        LOST.clear();
        for (int id : MAPS) {
            MapleMap map = BotMaps.real(id);
            BotNav nav = BotNav.of(map);
            if (nav == null) {
                continue;
            }
            List<BotNav.Plat> ps = nav.plats.values().stream().filter(p -> p.x2() - p.x1() >= 40 && !nav.bfs(p.id()).isEmpty()).sorted(java.util.Comparator.comparingInt(BotNav.Plat::id)).toList();
            for (int[] st : STATS) {
                BotRouteLearn.reset();
                Random rnd = new Random(id);
                for (int i = 0; i < ROUTES && !ps.isEmpty(); i++) {
                    BotNav.Plat a = ps.get(rnd.nextInt(ps.size()));
                    List<Integer> to = new ArrayList<>(nav.bfs(a.id()).keySet());
                    to.sort(null);
                    BotNav.Plat z = nav.plats.get(to.get(rnd.nextInt(to.size())));
                    int[] r = walk(id, map, nav, st, a, z, i, byEdge);
                    int[] n = byStat.computeIfAbsent(st[0] + "/" + st[1], k -> new int[5]);
                    for (int k = 0; k < 5; k++) {
                        n[k] += r[k];
                    }
                }
            }
        }
        byStat.forEach((k, n) -> {
            System.out.println("FLUID step " + STEP + " ms, " + k + ": missed " + n[1] + " of " + n[0] + " hops, lost " + n[2] + " of " + n[3] + " routes");
            assertTrue(n[1] * 100 <= MISS_PCT * n[0], k + " missed " + n[1] + " of " + n[0] + " hops: " + byEdge.entrySet().stream().filter(e -> e.getKey().startsWith(k + " ") && e.getValue()[1] > 0).map(e -> e.getKey() + " " + e.getValue()[1] + "/" + e.getValue()[0]).toList());
            assertTrue(n[2] * 100 <= n[3], k + " never arrived: " + LOST);
        });
    }

    private static final int STEP = server.bot.BotRoster.SLOW_MS; // the longest step a bot takes: a map no player is on
    private static final List<String> LOST = new ArrayList<>();

    /** {hops, missed, lost, runs, ms} */
    private static int[] walk(int id, MapleMap map, BotNav nav, int[] st, BotNav.Plat a, BotNav.Plat z, int seed, Map<String, int[]> byEdge) {
        BotBody b = new BotBody(BotPhysics.forMap(map), a.cx(), a.y(), 0);
        b.phys.setStats(st[0], st[1]);
        BotRoute r = new BotRoute();
        r.who = BotPath.Profile.of(1000 + seed, 30 + 20 * (seed % 3));
        int hops = 0, missed = 0;
        BotNav.Edge hop = null;
        boolean air = true; // put on the floor: the first landing is no hop
        long t = 0;
        boolean there = false;
        while (t < LIMIT_MS && !there) {
            t += STEP;
            BotClock.advance(STEP);
            Point at = new Point(b.phys.xi(), b.phys.yi());
            int k;
            if (b.busy()) {
                if (!air) {
                    air = true;
                    hop = r.plan;
                }
                k = r.busy(nav, b);
            } else {
                int here = nav.platformOf(b.phys, at);
                if (air && hop != null) {
                    hops++;
                    boolean miss = here != hop.to();
                    missed += miss ? 1 : 0;
                    int[] e = byEdge.computeIfAbsent(st[0] + "/" + st[1] + " " + id + " " + hop.kind() + " " + hop.from() + "->" + hop.to() + " x" + hop.x() + ">" + hop.landX() + " h" + (nav.plats.get(hop.from()).y() - hop.toY()) + " w" + (nav.plats.get(hop.to()).x2() - nav.plats.get(hop.to()).x1()), q -> new int[2]);
                    e[0]++;
                    e[1] += miss ? 1 : 0;
                }
                air = false;
                hop = null;
                r.landed(here);
                there = here == z.id();
                k = there ? 0 : r.toward(nav, b, here, z.id(), at.x);
                if (k < 0) {
                    LOST.add(id + " " + st[0] + "/" + st[1] + " " + a.id() + "->" + z.id() + " no route from " + here + " at " + at.x + "," + at.y);
                    return new int[]{hops, missed, 1, 1, LIMIT_MS};
                }
                if (r.plan != null && r.plan.kind() == BotNav.Kind.PORTAL && Math.abs(at.x - r.plan.x()) <= BotBody.ARRIVE) { // as BotMove.go
                    b = new BotBody(BotPhysics.forMap(map), r.plan.landX(), r.plan.toY(), t);
                    b.phys.setStats(st[0], st[1]);
                    r.plan = null;
                    continue;
                }
            }
            b.advance(t, k);
        }
        if (!there) {
            LOST.add(id + " " + st[0] + "/" + st[1] + " " + a.id() + "->" + z.id() + " time up at " + b.phys.xi() + "," + b.phys.yi() + " climbing " + b.phys.climbing() + " plan " + r.plan + " hops " + hops + " missed " + missed);
        }
        return new int[]{hops, missed, there ? 0 : 1, 1, (int) t};
    }
}
