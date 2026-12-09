package server.bot.fight;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.BotMaps;
import server.bot.brain.BotBrain;
import server.bot.move.BotNav;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotFarmTest {
    private static final int[] MAPS = {100020000, 101010100, 102010000};

    private BotFarm farm = new BotFarm();

    /** Spawn points of a map's Map.wz `life` entries (type m), as MapleMap.getMonsterSpawnPoints reports them. */
    static List<Point> spawns(int id) {
        Data img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img");
        List<Point> out = new ArrayList<>();
        for (Data life : img.getChildByPath("life")) {
            if ("m".equals(DataTool.getString(life.getChildByPath("type"))) && DataTool.getInt("mobTime", life, 0) >= 0) {
                out.add(new Point(DataTool.getInt(life.getChildByPath("x")), DataTool.getInt(life.getChildByPath("y"))));
            }
        }
        return out;
    }

    private static MapleMap map(int id) {
        MapleMap m = BotMaps.real(id);
        Mockito.when(m.getMonsterSpawnPoints()).thenReturn(spawns(id));
        return m;
    }

    @Test
    void circuitsCoverEverySpawnPlatformAndEachLoopCloses() {
        for (int id : MAPS) {
            MapleMap m = map(id);
            BotNav nav = BotNav.of(m);
            List<List<Integer>> cs = BotFarm.circuits(nav, m);
            Set<Integer> spawnPlats = new HashSet<>();
            for (Point p : spawns(id)) {
                int pl = nav.platformAt(p);
                if (pl >= 0) {
                    spawnPlats.add(pl);
                }
            }
            Set<Integer> covered = new HashSet<>();
            int total = 0;
            for (List<Integer> c : cs) {
                covered.addAll(c);
                total += c.size();
                for (int i = 0; i < c.size(); i++) { // each leg is walkable, the last one closes the loop
                    int a = c.get(i);
                    int b = c.get((i + 1) % c.size());
                    assertNotNull(BotNav.path(nav.bfs(a), a, b), "map " + id + ": no way " + a + " -> " + b);
                }
            }
            System.out.println("[farm] map " + id + ": circuits " + cs + " of spawn platforms " + spawnPlats);
            assertEquals(spawnPlats, covered, "map " + id + ": every spawn platform is on a circuit");
            assertEquals(total, covered.size(), "map " + id + ": no platform on two circuits");
        }
        MapleMap henesys = map(100020000);
        assertEquals(1, BotFarm.circuits(BotNav.of(henesys), henesys).size(), "100020000 is one loop");
        assertTrue(BotFarm.circuits(BotNav.of(henesys), henesys).get(0).size() >= 4);
    }

    @Test
    void movesOnAtOnceWhenClearWalksTheCircuitAndHonoursDwell() {
        int id = 100020000;
        MapleMap m = map(id);
        BotNav nav = BotNav.of(m);
        List<Integer> c = BotFarm.circuits(nav, m).get(0);
        int a = c.get(0);
        int b = c.get(1);
        assertEquals(a, farm.dest(nav, m, a, Set.of(a), 0), "starts on the platform with mobs");
        assertNull(farm.travel());
        assertEquals(a, farm.dest(nav, m, a, Set.of(a), 5000), "mobs there: stays");
        int next = farm.dest(nav, m, a, Set.of(a, c.get(2)), 5000 + BotFarm.IDLE_MS + 1);
        assertEquals(a, next, "still mobs here: stays");
        farm = new BotFarm();
        farm.dest(nav, m, a, Set.of(a), 0);
        long t = 1;
        int d = a;
        for (; t < 10_000 && d == a; t += 100) { // cleared: leaves within the rare idle (IDLE_MS), toward a platform with mobs
            d = farm.dest(nav, m, a, Set.of(b), t);
        }
        assertEquals(b, d, "heads for the platform that has mobs");
        assertTrue(t <= BotFarm.IDLE_MS + 300, "left after " + t + " ms");
        assertNotNull(farm.travel());
        farm = new BotFarm();
        farm.dwellMs = 10_000;
        farm.dest(nav, m, a, Set.of(a, b), 0);
        assertTrue(farm.dest(nav, m, a, Set.of(a, b), 10_001) != a, "dwell cap with mobs still respawning");
        farm = new BotFarm(); // no mobs anywhere: keeps walking the whole circuit
        Set<Integer> seen = new HashSet<>();
        int here = a;
        for (int i = 0; i < 20 * c.size(); i++) {
            here = farm.dest(nav, m, here, Set.of(), 1000L * (i + 1));
            seen.add(here);
        }
        assertTrue(seen.containsAll(c), "visited " + seen + " of " + c);
    }

    @Test
    void topAndBottomPickByHeight() {
        int id = 102010000;
        MapleMap m = map(id);
        BotNav nav = BotNav.of(m);
        int here = BotFarm.circuits(nav, m).get(0).get(0);
        BotNav.Plat top = BotBrain.extreme(nav, here, true);
        BotNav.Plat bottom = BotBrain.extreme(nav, here, false);
        Map<Integer, BotNav.Edge> reach = nav.bfs(here);
        for (BotNav.Plat p : nav.plats.values()) {
            if (reach.containsKey(p.id()) && p.x2() - p.x1() >= 60) {
                assertTrue(top == null ? p.y() >= nav.plats.get(here).y() : p.y() >= top.y(), "platform " + p.id() + " is higher than top");
                assertTrue(bottom == null ? p.y() <= nav.plats.get(here).y() : p.y() <= bottom.y(), "platform " + p.id() + " is lower than bottom");
            }
        }
    }

    @Test
    void campersHoldDistinctStretchesAndWhoFindsNoneIsTurnedAway() {
        MapleMap m = map(100020000);
        BotNav nav = BotNav.of(m);
        int here = nav.platformAt(spawns(100020000).get(0));
        Map<Integer, BotNav.Edge> reach = nav.bfs(here);
        assertFalse(BotFarm.crowded(1, 3) || BotFarm.crowded(2, 12));
        assertTrue(BotFarm.crowded(2, 3) && BotFarm.crowded(6, 12));
        List<BotFarm.Spot> held = new ArrayList<>();
        BotFarm.Spot few = BotFarm.free(nav, m, here, reach, held, 2);
        BotFarm.Spot sp;
        while ((sp = BotFarm.free(nav, m, here, reach, held, held.size() + 1)) != null) {
            BotFarm.Spot s = sp;
            assertTrue(held.stream().noneMatch(s::overlaps), "no two bots share " + s);
            held.add(sp);
        }
        System.out.println("[farm] camp stretches " + held + ", first of 2 bots " + few);
        assertTrue(held.size() >= 3, "room for " + held.size());
        assertTrue(few.x2() - few.x1() >= 800 || few.x2() - few.x1() >= held.stream().mapToInt(h -> h.x2() - h.x1()).max().getAsInt() / 2, "few bots get big stretches");
    }
}
