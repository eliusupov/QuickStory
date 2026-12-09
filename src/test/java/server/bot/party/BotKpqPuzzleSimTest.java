package server.bot.party;

import client.Character;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.bot.Bot;
import server.bot.BotMaps;
import server.bot.BotSim;
import server.bot.move.BotNav;
import server.bot.move.BotNavGraph;
import server.bot.party.BotKpqPuzzle.Stage;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Three bots through the real Bot loop on the rope stage with a player as leader who checks like Cloto: wrong tries move on, the right one clears and the bots let go. */
@Tag("sim")
class BotKpqPuzzleSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void theBotsFindTheRopesAndLeaveThemAfterTheClear() throws Exception {
        solve(BotKpqPuzzle.ROPES, BotSim.STEP_MS);
    }

    @Test
    void theBotsFindThePlatforms() throws Exception {
        solve(BotKpqPuzzle.PLATFORMS, BotSim.STEP_MS);
    }

    /** At the coarse tick of a loaded server (live rounds logged 18 to 618 ms) a bot used to walk off a barrel at a takeoff on its end, forever. */
    @Test
    void theBotsFindTheBarrelsOnACoarseTick() throws Exception {
        solve(BotKpqPuzzle.BARRELS, 60);
    }

    /** Live: a bot kept missing the jump from the floor onto barrel 116 the same way, again and again. Here his first two tries are thrown back (a hit): each next try must be another kind of jump (running right, straight up, running left). */
    @Test
    void aBotThatMissesABarrelVariesHisApproach() throws Exception {
        Stage st = BotKpqPuzzle.BARRELS;
        Point door = BotMaps.portal(st.map, "st00");
        try (BotSim s = new BotSim(false, st.map, new Point(800, -75), new Point(door), client.Job.MAGICIAN, 24)) {
            Bot b2 = s.addBot(54, "SimBot2", new Point(929, -130), client.Job.THIEF, 21);
            Bot b3 = s.addBot(55, "SimBot3", new Point(999, -130), client.Job.BOWMAN, 22);
            Character leader = s.player(60, new Point(door));
            List<Character> party = List.of(leader, s.bot, b2.bot, b3.bot);
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.getPlayers()).thenReturn(party);
            for (Character c : party) {
                BotSim.setField(c, "eventInstance", eim);
            }
            List<BotNav.Edge> tries = new ArrayList<>();
            boolean[] knocked = {false};
            boolean on = s.run(60_000, () -> {
                var phys = s.self.body.phys;
                var plan = s.self.move.route.plan;
                if (phys.onGround()) {
                    knocked[0] = false;
                } else if (plan != null && plan.to() == 116 && phys.vspeedPxPerSec() < 0 && !knocked[0]) {
                    knocked[0] = true;
                    tries.add(plan);
                    if (tries.size() <= 2) {
                        s.self.body.knocked(phys.xi() < 861 ? -BotNavGraph.WALK_SPEED : BotNavGraph.WALK_SPEED, 0);
                    }
                }
                return Arrays.equals(st.placement(party.subList(1, 4).stream().map(Character::getPosition).toList()), st.combos.get(0)) && phys.onGround();
            });
            assertTrue(on, "not on barrel 116 after " + tries + ": " + s.self.bot.getPosition());
            assertEquals(3, tries.stream().map(e -> Integer.signum(e.landX() - e.x())).distinct().count(), "the same kind of jump again: " + tries);
        }
    }

    private static void solve(Stage st, int stepMs) throws Exception {
        Point door = BotMaps.portal(st.map, "st00");
        int[] answer = st.combos.get(st.combos.size() - 1);
        try (BotSim s = new BotSim(st.map, new Point(door), new Point(door))) {
            s.stepMs = stepMs;
            s.kit(4000, 1500, 0, 0);
            Bot b2 = s.addBot(54, "SimBot2", new Point(door));
            Bot b3 = s.addBot(55, "SimBot3", new Point(door));
            Character leader = s.player(60, new Point(door));
            List<Character> party = List.of(leader, s.bot, b2.bot, b3.bot);
            Map<String, String> props = new HashMap<>();
            AtomicInteger wrong = new AtomicInteger();
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.getPlayers()).thenReturn(party);
            Mockito.when(eim.getProperty(Mockito.anyString())).thenAnswer(i -> props.get(i.getArgument(0)));
            Mockito.when(eim.wrongEffects()).thenAnswer(i -> wrong.get());
            for (Character c : party) {
                BotSim.setField(c, "eventInstance", eim);
            }
            Set<String> tried = new HashSet<>();
            long[] stable = {0};
            int[][] last = {null};
            boolean cleared = s.run(600_000, () -> {
                List<Point> bots = new ArrayList<>();
                for (Character c : party.subList(1, 4)) {
                    bots.add(c.getPosition());
                }
                int[] now = st.placement(bots);
                boolean three = Arrays.stream(now).sum() == 3;
                if (!three || last[0] != null && !Arrays.equals(last[0], now)) {
                    stable[0] = 0;
                } else if ((stable[0] += stepMs) >= 2000) {
                    stable[0] = Long.MIN_VALUE / 2;
                    if (Arrays.equals(now, answer)) {
                        props.put(st.cleared(), "true");
                        return true;
                    }
                    assertTrue(tried.add(Arrays.toString(now)), "a combo was tried twice: " + Arrays.toString(now));
                    wrong.incrementAndGet();
                }
                last[0] = three ? now : null;
                return false;
            });
            assertTrue(cleared, "no clear; tried " + tried);
            assertEquals(st.combos.size() - 1, tried.size());
            assertTrue(!st.rope || s.run(60_000, () -> party.subList(1, 4).stream().allMatch(c -> st.area(c.getPosition()) < 0)), "still on the ropes");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
