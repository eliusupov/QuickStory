package server.bot.party;

import org.junit.jupiter.api.Test;
import server.bot.BotMaps;
import server.bot.move.BotBody;
import server.bot.move.BotNav;
import server.bot.move.BotRoute;
import server.bot.physics.BotPhysics;
import server.bot.party.BotKpqPuzzle.Search;
import server.bot.party.BotKpqPuzzle.Seat;
import server.bot.party.BotKpqPuzzle.Stage;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cloto's areas and combos, the party's search of them, and bots walking and climbing into the areas on the real maps. */
class BotKpqPuzzleTest {
    private static final String SCRIPT = readScript();
    private static final Stage[] STAGES = {BotKpqPuzzle.ROPES, BotKpqPuzzle.PLATFORMS, BotKpqPuzzle.BARRELS};

    private static String readScript() {
        try {
            return Files.readString(Path.of("scripts/npc/9020001.js"));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String block(String name) {
        Matcher m = Pattern.compile(name + " = Array\\((.*?)\\);", Pattern.DOTALL).matcher(SCRIPT);
        assertTrue(m.find(), name);
        return m.group(1);
    }

    @Test
    void areasAndCombosAreTheScriptsOwn() {
        for (int i = 0; i < STAGES.length; i++) {
            Stage st = STAGES[i];
            int n = i + 2;
            Matcher r = Pattern.compile("new Rectangle\\((-?\\d+), (-?\\d+), (\\d+), (\\d+)\\)").matcher(block("stage" + n + "Rects"));
            List<Rectangle> rects = new ArrayList<>();
            while (r.find()) {
                rects.add(new Rectangle(Integer.parseInt(r.group(1)), Integer.parseInt(r.group(2)), Integer.parseInt(r.group(3)), Integer.parseInt(r.group(4))));
            }
            assertEquals(rects, st.rects, "stage " + n + " rects");
            Matcher c = Pattern.compile("Array\\(([0-9, ]+)\\)").matcher(block("stage" + n + "Combos"));
            List<int[]> combos = new ArrayList<>();
            while (c.find()) {
                combos.add(Arrays.stream(c.group(1).split(", ")).mapToInt(Integer::parseInt).toArray());
            }
            assertEquals(combos.size(), st.combos.size(), "stage " + n + " combo count");
            for (int k = 0; k < combos.size(); k++) {
                assertArrayEquals(combos.get(k), st.combos.get(k), "stage " + n + " combo " + k);
            }
            assertEquals(103000800 + n - 1, st.map);
            assertEquals(n + "stageclear", st.cleared());
        }
        assertEquals(3, BotKpqPuzzle.MEMBERS);
        assertTrue(SCRIPT.contains("#b3 are connected to the portal"));
    }

    @Test
    void everyAreaHasASpotInsideItsRectOnAPlatformOrRope() {
        for (Stage st : STAGES) {
            MapleMap map = BotMaps.real(st.map);
            BotNav nav = BotNav.of(map);
            for (int a = 0; a < st.rects.size(); a++) {
                Point s = st.spot(nav, a);
                assertNotNull(s, "stage map " + st.map + " area " + a);
                assertEquals(a, st.area(s), "stage map " + st.map + " area " + a + " spot " + s);
            }
        }
    }

    /** A hidden answer, bots that stand in the combo at once, and a leader who checks each time: the search tries every combo once, in order, and ends on the answer. */
    @Test
    void theSearchVisitsEveryComboOnceAndStopsOnTheAnswer() {
        for (Stage st : STAGES) {
            for (int answer = 0; answer < st.combos.size(); answer++) {
                Search s = new Search(st, 0);
                List<Integer> visited = new ArrayList<>();
                int wrong = 0;
                boolean cleared = false;
                for (int round = 0; round <= st.combos.size() && !cleared; round++) {
                    s.update(wrong, seatsAt(st, s, 3, null));
                    int k = s.current();
                    visited.add(k);
                    if (k == answer) {
                        cleared = true;
                    } else {
                        wrong++;
                    }
                }
                assertTrue(cleared, "map " + st.map + " answer " + answer);
                assertEquals(visited.size(), new HashSet<>(visited).size(), "tried each combo once up to the answer (nearest first): " + visited);
            }
        }
    }

    /** The bots at the areas they were given, as seats; `leader` (an area, or null) stands in that area. */
    private static List<Seat> seatsAt(Stage st, Search s, int bots, Integer leader) {
        List<Seat> seats = new ArrayList<>();
        for (int b = 0; b < bots; b++) {
            Integer a = s.area(100 + b);
            seats.add(new Seat(100 + b, true, a == null ? new Point(0, 0) : center(st, a)));
        }
        if (leader != null) {
            seats.add(new Seat(1, false, center(st, leader)));
        }
        return seats;
    }

    private static Point center(Stage st, int a) {
        Rectangle r = st.rects.get(a);
        return new Point(r.x + r.width / 2, r.y + r.height / 2);
    }

    /** The first update has no plan yet: assignments exist from the second on, as in the game where bots tick again. */
    @Test
    void theLeaderInAnAreaCountsAndTheBotsTakeTheOthers() {
        Stage st = BotKpqPuzzle.PLATFORMS;
        for (int leaderArea = 0; leaderArea < st.rects.size(); leaderArea++) {
            Search s = new Search(st, 0);
            s.update(0, seatsAt(st, s, 3, leaderArea));
            int[] combo = st.combos.get(s.current());
            assertEquals(1, combo[leaderArea], "his area is part of every combo tried");
            Set<Integer> taken = new HashSet<>();
            for (int b = 0; b < 3; b++) {
                Integer a = s.area(100 + b);
                if (a != null) {
                    taken.add(a);
                }
            }
            assertEquals(2, taken.size(), "two bots take the two other areas of the combo");
            assertFalse(taken.contains(leaderArea));
            Set<Integer> all = new HashSet<>(taken);
            all.add(leaderArea);
            for (int a = 0; a < combo.length; a++) {
                assertEquals(combo[a] == 1, all.contains(a));
            }
        }
    }

    @Test
    void allCombosWithTheLeaderInAnAreaAreVisitedOnceThenNoMoreAreFeasible() {
        Stage st = BotKpqPuzzle.BARRELS;
        Search s = new Search(st, 0);
        Set<Integer> visited = new HashSet<>();
        int wrong = 0;
        for (int i = 0; i < 40; i++) {
            s.update(wrong, seatsAt(st, s, 3, 2));
            if (s.current() >= 0) {
                visited.add(s.current());
            }
            wrong++;
        }
        for (int k : visited) {
            assertEquals(1, st.combos.get(k)[2]);
        }
        assertEquals(10, visited.size(), "C(5,2) combos hold his barrel");
    }

    @Test
    void anImpossibleLeaderMeansNoCombo() {
        Stage st = BotKpqPuzzle.ROPES;
        Search s = new Search(st, 0);
        s.update(0, seatsAt(st, s, 3, null));
        assertTrue(s.current() >= 0);
        List<Seat> two = new ArrayList<>(seatsAt(st, s, 3, 0));
        two.add(new Seat(2, false, center(st, 1)));
        two.add(new Seat(3, false, center(st, 2)));
        two.add(new Seat(4, false, center(st, 3)));
        int before = s.current();
        Integer kept = s.area(100);
        s.update(0, two);
        assertEquals(before, s.current(), "4 members standing in areas fit no combo: the plan stands, no walk back");
        assertEquals(kept, s.area(100));
        Search fresh = new Search(st, 0);
        fresh.update(0, two);
        assertEquals(-1, fresh.current(), "and with no plan yet there is none");
    }

    /** Owner: two players and two bots. The bots take two areas before a player does, and stay on them when a player steps off his. */
    @Test
    void twoBotsTakeTheirPlacesFirstAndKeepThemWhenAPlayerStepsOff() {
        Stage st = BotKpqPuzzle.BARRELS;
        Search s = new Search(st, 0);
        s.update(0, seatsAt(st, s, 2, null));
        s.update(0, seatsAt(st, s, 2, null));
        assertTrue(s.current() >= 0, "no player on a barrel yet: the bots still go");
        Integer a0 = s.area(100), a1 = s.area(101);
        assertNotNull(a0);
        assertNotNull(a1);
        int[] combo = st.combos.get(s.current());
        int third = -1;
        for (int a = 0; a < combo.length; a++) {
            if (combo[a] > 0 && a != a0 && a != a1) {
                third = a;
            }
        }
        s.update(0, seatsAt(st, s, 2, third));
        assertEquals(a0, s.area(100), "the player stepped on the third barrel: the bots stay");
        assertEquals(a1, s.area(101));
        s.update(0, seatsAt(st, s, 2, null));
        assertEquals(a0, s.area(100), "he stepped off: the bots stay on theirs, no walk back to the start");
        assertEquals(a1, s.area(101));
    }

    @Test
    void aWrongAnswerCountsWhatStoodThereNotWhatWasPlanned() {
        Stage st = BotKpqPuzzle.PLATFORMS;
        Search s = new Search(st, 0);
        s.update(0, seatsAt(st, s, 3, null));
        int planned = s.current();
        List<Seat> early = new ArrayList<>();
        for (int b = 0; b < 3; b++) {
            early.add(new Seat(100 + b, true, new Point(0, 0))); // still walking: nobody in an area
        }
        s.update(1, early);
        assertEquals(planned, s.current(), "a check with nobody in place refutes nothing");
    }

    /** Three real bodies (BotBody, BotRoute, BotNav) driven by the puzzle's step and the shared search, on a real map. */
    private static final class Party {
        final Stage st;
        final MapleMap map;
        final BotNav nav;
        final Search search;
        final List<BotBody> bodies = new ArrayList<>();
        final List<BotRoute> routes = new ArrayList<>();
        final Point park;
        Point leader;
        int wrong;
        long t;

        Party(Stage st, int bots) {
            this.st = st;
            this.map = BotMaps.real(st.map);
            this.nav = BotNav.of(map);
            this.park = BotMaps.portal(st.map, "st00");
            this.search = new Search(st, 0);
            for (int b = 0; b < bots; b++) {
                int x = park.x + (b - 1) * 25;
                bodies.add(new BotBody(BotPhysics.forMap(map), x, BotNav.footingY(map.getFootholds().findBelow(new Point(x, park.y)), x), 0));
                routes.add(new BotRoute());
            }
        }

        Point at(int b) {
            return new Point(bodies.get(b).phys.xi(), bodies.get(b).phys.yi());
        }

        List<Point> players() {
            List<Point> out = new ArrayList<>();
            for (int b = 0; b < bodies.size(); b++) {
                out.add(at(b));
            }
            if (leader != null) {
                out.add(leader);
            }
            return out;
        }

        void tick() {
            List<Seat> seats = new ArrayList<>();
            for (int b = 0; b < bodies.size(); b++) {
                seats.add(new Seat(100 + b, true, at(b)));
            }
            if (leader != null) {
                seats.add(new Seat(1, false, leader));
            }
            search.update(wrong, seats);
            t += 50;
            for (int b = 0; b < bodies.size(); b++) {
                Integer a = search.area(100 + b);
                Point spot = a == null ? park : st.spot(nav, a);
                int k = BotKpqPuzzle.step(nav, bodies.get(b), routes.get(b), at(b), spot, a != null && st.rope);
                bodies.get(b).advance(t, Math.max(0, k));
            }
        }

        /** Cloto's check: the placement of all of them equals the combo. */
        boolean inPlace() {
            int cur = search.current();
            return cur >= 0 && Arrays.equals(st.placement(players()), st.combos.get(cur));
        }

        /** Ticks until the bots stand in the combo and have been still for a second; false when that takes more than `seconds`. */
        boolean settle(int seconds) {
            int still = 0;
            for (long end = t + seconds * 1000L; t < end; ) {
                tick();
                still = inPlace() ? still + 1 : 0;
                if (still >= 20) {
                    return true;
                }
            }
            return false;
        }
    }

    private void everyComboIsStoodInOnTheRealMap(Stage st, Integer leaderArea) {
        Party p = new Party(st, 3);
        if (leaderArea != null) {
            p.leader = st.spot(p.nav, leaderArea);
        }
        Set<Integer> visited = new HashSet<>();
        int expected = (int) st.combos.stream().filter(c -> leaderArea == null || c[leaderArea] == 1).count();
        while (visited.size() < expected) {
            assertTrue(p.settle(240), "map " + st.map + " combo " + p.search.current() + " bots at " + p.at(0) + p.at(1) + p.at(2) + " areas " + p.search.area(100) + p.search.area(101) + p.search.area(102));
            assertTrue(visited.add(p.search.current()), "combo tried twice");
            int[] counts = st.placement(p.players());
            assertArrayEquals(st.combos.get(p.search.current()), counts, "the script's count of the areas");
            p.wrong++;
        }
    }

    @Test
    void botsHangOnTheFourRopesInEveryCombo() {
        everyComboIsStoodInOnTheRealMap(BotKpqPuzzle.ROPES, null);
    }

    @Test
    void botsStandOnThePlatformsInEveryCombo() {
        everyComboIsStoodInOnTheRealMap(BotKpqPuzzle.PLATFORMS, null);
    }

    @Test
    void botsStandOnTheBarrelsInEveryCombo() {
        everyComboIsStoodInOnTheRealMap(BotKpqPuzzle.BARRELS, null);
    }

    /** The leader hangs on a rope or stands on a platform or barrel himself: he counts, the bots take the rest, the spare one stays out of the areas. */
    @Test
    void theLeaderInAnAreaIsCountedOnEveryStage() {
        everyComboIsStoodInOnTheRealMap(BotKpqPuzzle.ROPES, 3);
        everyComboIsStoodInOnTheRealMap(BotKpqPuzzle.PLATFORMS, 0);
        everyComboIsStoodInOnTheRealMap(BotKpqPuzzle.BARRELS, 4);
    }
}
