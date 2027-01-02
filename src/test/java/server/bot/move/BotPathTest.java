package server.bot.move;

import client.Character;
import client.Client;
import client.Job;
import client.SkillFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotMaps;
import server.bot.life.BotTravelMap;
import server.bot.physics.BotPhysics;
import server.maps.MapleMap;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** docs/work-plan/specs/PATHING.md acceptance 1-4. */
class BotPathTest {
    @BeforeAll
    static void load() {
        server.TimerManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    @BeforeEach
    void noDatabase() {
        BotRouteLearn.reset();
        BotRouteLearn.store = new BotRouteLearn.Store() {
            public Map<String, BotRouteLearn.Row> load(int mapId) {
                return Map.of();
            }

            public void save(int mapId, Map<String, BotRouteLearn.Row> rows) {
            }
        };
    }

    @AfterEach
    void restore() {
        BotRouteLearn.reset();
    }

    static final int MAP = 100000000, FROM = 127, TO = 68, TRAVEL_FROM = 100000000, TRAVEL_TO = 100040000;
    private static final int TWENTY = 20;

    private static List<List<BotNav.Edge>> routes(BotNav nav, int a, int b) {
        List<List<BotNav.Edge>> out = new ArrayList<>();
        for (int i = 0; i < TWENTY; i++) {
            int risk = new int[]{20, 50, 80}[i % 3];
            out.add(BotPath.route(nav, BotPath.Profile.of(900_000 + i, risk), a, b, nav.plats.get(a).cx(), Set.of()));
        }
        return out;
    }

    private static double cost(BotNav nav, List<BotNav.Edge> r, int x) {
        double c = 0;
        for (BotNav.Edge e : r) {
            c += Math.abs(x - e.x()) * 1000 / BotNavGraph.WALK_SPEED + BotPath.hopMs(nav, e);
            x = e.via() == null ? e.landX() : e.via()[3];
        }
        return c;
    }

    @Test
    void twentyBotsTakeAtLeastThreeValidRoutes() {
        BotNav nav = BotNav.of(BotMaps.real(MAP));
        List<List<BotNav.Edge>> rs = routes(nav, FROM, TO);
        double fastest = Double.MAX_VALUE;
        for (List<BotNav.Edge> r : rs) {
            fastest = Math.min(fastest, cost(nav, r, nav.plats.get(FROM).cx()));
        }
        for (List<BotNav.Edge> r : rs) {
            int at = FROM;
            for (BotNav.Edge e : r) {
                assertEquals(at, e.from());
                assertTrue(nav.graph.get(e.from()).contains(e), "an edge of the graph");
                at = e.to();
            }
            assertEquals(TO, at);
            assertTrue(cost(nav, r, nav.plats.get(FROM).cx()) <= fastest * (1 + BotPath.TOL) * (1 + BotPath.TOL), "within the tolerance of the best route");
        }
        assertTrue(new HashSet<>(rs).size() >= 3, "distinct routes: " + new HashSet<>(rs).size());
    }

    @Test
    void anEdgeThatKeepsFailingIsAvoided() {
        BotNav nav = BotNav.of(BotMaps.real(MAP));
        Map<BotNav.Edge, Integer> uses = new HashMap<>();
        routes(nav, FROM, TO).forEach(r -> r.forEach(e -> uses.merge(e, 1, Integer::sum)));
        BotNav.Edge worst = Collections.max(uses.entrySet(), Map.Entry.comparingByValue()).getKey();
        for (int i = 0; i < 6; i++) {
            BotRouteLearn.record(MAP, worst, false, 0);
        }
        int after = 0;
        for (List<BotNav.Edge> r : routes(nav, FROM, TO)) {
            after += r.contains(worst) ? 1 : 0;
        }
        assertTrue(after < uses.get(worst), "edge " + worst + " used by " + uses.get(worst) + " bots before, " + after + " after");
    }

    @Test
    void aMeasuredHopTimeReplacesTheModelAsHopsLand() {
        BotNav.Edge e = new BotNav.Edge(1, 2, BotNav.Kind.JUMP, 0, 50, 0);
        assertEquals(1000, BotRouteLearn.hopMs(MAP, e, 1000), 1e-9);
        for (int i = 0; i < 30; i++) {
            BotRouteLearn.record(MAP, e, true, 3000);
        }
        assertTrue(BotRouteLearn.hopMs(MAP, e, 1000) > 2700, "" + BotRouteLearn.hopMs(MAP, e, 1000));
        assertEquals(1, BotRouteLearn.penalty(MAP, e), 1e-9);
    }

    @Test
    void mapRoutesDifferByVariantAndStayWithinTolerance() {
        Set<List<Integer>> distinct = new HashSet<>();
        int fewest = BotTravelMap.route(TRAVEL_FROM, TRAVEL_TO, false, Set.of(), Set.of(), 0).size();
        for (int v = 0; v < 8; v++) {
            List<server.bot.life.BotTravel.Link> r = BotTravelMap.route(TRAVEL_FROM, TRAVEL_TO, false, Set.of(), Set.of(), v);
            assertTrue(r.size() <= fewest * (1 + BotPath.TOL), "variant " + v + " has " + r.size() + " legs, fewest " + fewest);
            distinct.add(r.stream().map(server.bot.life.BotTravel.Link::to).toList());
        }
        assertTrue(distinct.size() >= 2, "" + distinct);
    }

    private static Character caster(Job job, int skill, int level, MapleMap map) throws Exception {
        Client client = Mockito.mock(Client.class);
        Character chr = Mockito.spy(Character.getDefault(client));
        Mockito.doReturn(Mockito.mock(client.autoban.AutobanManager.class)).when(chr).getAutobanManager();
        Mockito.doReturn(900_000 + job.getId() + skill).when(chr).getId();
        Mockito.when(client.getPlayer()).thenReturn(chr);
        chr.setJob(job);
        chr.setMap(map);
        chr.changeSkillLevel(SkillFactory.getSkill(skill), (byte) level, level, -1);
        java.lang.reflect.Field max = client.AbstractCharacterObject.class.getDeclaredField("localmaxmp");
        max.setAccessible(true);
        max.setInt(chr, 2000);
        chr.updateMp(2000);
        return chr;
    }

    @Test
    void aTeleportBotHopsOnALongWalkToTheTakeoffAndAPlainOneWalks() throws Exception {
        MapleMap map = BotMaps.real(100000000);
        BotNav nav = BotNav.of(map);
        BotNav.Plat p = nav.plats.values().stream().max(Comparator.comparingInt(q -> q.x2() - q.x1())).get();
        BotNav.Edge far = null;
        for (BotNav.Edge e : nav.graph.get(p.id())) {
            if (Math.abs(e.x() - p.x1()) >= BotSkillMove.TELEPORT_MIN_LEG + 50) {
                far = e;
            }
        }
        assertTrue(far != null);
        Character mage = caster(Job.FP_WIZARD, 2101002, 10, map);
        BotBody body = new BotBody(BotPhysics.forMap(map), p.x1() + 20, p.y(), 0);
        int mp = mage.getMp();
        assertTrue(BotSkillMove.alongWalk(mage, body, nav, far, 0));
        assertTrue(mage.getMp() < mp);
        body.advance(100, 0); // the hop ends a physics step after the cast
        assertEquals(p.x1() + 20 + BotSkillMove.teleportRange(10) * Integer.signum(far.x() - p.x1() - 20), body.phys.xi());
        BotBody near = new BotBody(BotPhysics.forMap(map), far.x() - 100, p.y(), 0);
        assertFalse(BotSkillMove.alongWalk(mage, near, nav, far, 0), "a short walk is walked");
    }

    /** Every number in BotPath.numbers() has a row with a source in the spec, with the same value. */
    @Test
    void everyMovementNumberHasASourceInTheSpec() throws Exception {
        Map<String, String[]> rows = new HashMap<>();
        boolean in = false;
        for (String line : Files.readAllLines(Path.of("docs/work-plan/specs/PATHING.md"))) {
            in = line.startsWith("## Numbers") || in && !line.startsWith("## Acceptance");
            String[] c = line.split("\\|");
            if (in && c.length >= 4 && c[1].trim().matches("[A-Z_0-9]+")) {
                rows.put(c[1].trim(), new String[]{c[2].trim(), c[3].trim()});
            }
        }
        for (Map.Entry<String, Double> n : BotPath.numbers().entrySet()) {
            String[] r = rows.get(n.getKey());
            assertTrue(r != null, n.getKey() + " has no row in the spec");
            assertEquals(n.getValue(), Double.parseDouble(r[0]), 1e-9, n.getKey());
            assertTrue(r[1].length() > 8, n.getKey() + " has no source");
        }
        assertEquals(BotPath.numbers().size(), rows.size(), "a spec row with no number in the code");
    }
}
