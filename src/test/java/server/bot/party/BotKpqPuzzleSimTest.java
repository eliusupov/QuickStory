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
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
        solve(BotKpqPuzzle.ROPES, BotSim.STEP_MS, 0, 0);
    }

    @Test
    void theBotsFindThePlatforms() throws Exception {
        solve(BotKpqPuzzle.PLATFORMS, BotSim.STEP_MS, 0, 0);
    }

    /** At the coarse tick of a loaded server (live rounds logged 18 to 618 ms) a bot used to walk off a barrel at a takeoff on its end, forever. */
    @Test
    void theBotsFindTheBarrelsOnACoarseTick() throws Exception {
        solve(BotKpqPuzzle.BARRELS, 60, 0, 0);
    }

    /** Nimble Feet 3 (Skill.wz 0001002: speed +20) is up for 12 s of every 60: the jumps are planned for the speed he has. */
    @Test
    void theBotsFindTheBarrelsAtNimbleFeetSpeed() throws Exception {
        solve(BotKpqPuzzle.BARRELS, 60, 20, 0);
    }

    /** Speed gear (130 / 110) sits between two of the levels the graph checks the jumps at. */
    @Test
    void theBotsFindTheBarrelsInSpeedGear() throws Exception {
        solve(BotKpqPuzzle.BARRELS, 120, 30, 10);
    }

    /** Live ticks under load run 100-130 ms (p95 in the tick-budget log). */
    @Test
    void theBotsFindTheBarrelsOnALiveLoadTick() throws Exception {
        solve(BotKpqPuzzle.BARRELS, 120, 0, 0);
    }

    /** Live: a bot kept missing the jump from the floor onto barrel 116 the same way, again and again. Here his first two tries are thrown back (a hit): each next try must be another kind of jump (running right, straight up, running left). */
    @Test
    void aBotThatMissesABarrelVariesHisApproach() throws Exception {
        misses(false);
    }

    /** In his speed gear (130 / 123 from the shop's shoes) only some jumps land on a barrel: each try is another jump, the ones that land first. */
    @Test
    void aBotInSpeedGearThatMissesABarrelTriesAnotherJumpEachTime() throws Exception {
        misses(true);
    }

    private static void misses(boolean gear) throws Exception {
        Stage st = BotKpqPuzzle.BARRELS;
        Point door = BotMaps.portal(st.map, "st00");
        try (BotSim s = new BotSim(false, st.map, new Point(800, -75), new Point(door), client.Job.MAGICIAN, 24)) {
            Bot b2 = s.addBot(54, "SimBot2", new Point(929, -130), client.Job.THIEF, 21);
            Bot b3 = s.addBot(55, "SimBot3", new Point(999, -130), client.Job.BOWMAN, 22);
            if (!gear) { // the three kinds of jump land at the base stats, 100 / 100
                for (Character c : List.of(s.bot, b2.bot, b3.bot)) {
                    for (client.inventory.Item it : c.getInventory(client.inventory.InventoryType.EQUIPPED)) {
                        ((client.inventory.Equip) it).setSpeed((short) 0);
                        ((client.inventory.Equip) it).setJump((short) 0);
                    }
                }
            }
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
                return Arrays.equals(st.placement(party.subList(1, 4).stream().map(Character::getPosition).toList()), st.combos.get(st.combos.size() - 1)) && phys.onGround(); // the first try: barrels 1-3
            });
            assertTrue(on, "not on barrel 116 after " + tries + ": " + s.self.bot.getPosition());
            if (gear) {
                assertTrue(tries.size() >= 2 && tries.stream().distinct().count() == tries.size(), "the same jump again: " + tries);
            } else {
                assertEquals(3, tries.stream().map(e -> Integer.signum(e.landX() - e.x())).distinct().count(), "the same kind of jump again: " + tries);
            }
        }
    }

    /**
     * Owner: two players (the leader and one who plays) and two bots. The bots take areas of the first try before the player moves, never walk back to the
     * start, keep theirs when he steps off, and every try is stood once until the clear.
     */
    @Test
    void twoPlayersAndTwoBotsClearTheBarrelsWithNoWalkBack() throws Exception {
        Stage st = BotKpqPuzzle.BARRELS;
        Point door = BotMaps.portal(st.map, "st00");
        try (BotSim s = new BotSim(st.map, new Point(door), new Point(door))) {
            s.kit(4000, 1500, 0, 0);
            Bot b2 = s.addBot(54, "SimBot2", new Point(door));
            Character leader = s.player(60, new Point(door));
            Character me = s.player(61, new Point(door));
            List<Character> party = List.of(leader, me, s.bot, b2.bot);
            Map<String, String> props = new HashMap<>();
            AtomicInteger wrong = new AtomicInteger();
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.getPlayers()).thenReturn(party);
            Mockito.when(eim.getProperty(Mockito.anyString())).thenAnswer(i -> props.get(i.getArgument(0)));
            Mockito.when(eim.wrongEffects()).thenAnswer(i -> wrong.get());
            for (Character c : party) {
                BotSim.setField(c, "eventInstance", eim);
            }
            List<Character> bots = List.of(s.bot, b2.bot);
            assertTrue(s.run(60_000, () -> bots.stream().allMatch(c -> st.area(c.getPosition()) >= 0 && st.area(c.getPosition()) < 3)), "the bots took areas 1-3 first, the player still at the door: " + bots.stream().map(c -> c.getPosition() + " area " + BotKpqPuzzle.area(eim, s.map, c.getId())).toList() + " " + s.self.mode() + " " + s.tickErrors);
            int mine = 0;
            while (st.area(s.bot.getPosition()) == mine || st.area(b2.bot.getPosition()) == mine) {
                mine++;
            }
            int left = mine;
            int[] answer = null;
            for (int[] k : st.combos) {
                if (k[left] > 0) {
                    answer = k; // the last combo holding his barrel
                }
            }
            int[] want = answer;
            Rectangle r = st.rects.get(left);
            Point on = new Point(r.x + r.width / 2, r.y + 1);
            me.setPosition(on);
            Set<String> tried = new HashSet<>();
            long[] stable = {0}, off = {-1};
            int[][] last = {null};
            boolean cleared = s.run(600_000, () -> {
                for (Character c : bots) {
                    assertNotNull(BotKpqPuzzle.area(eim, s.map, c.getId()), "a bot lost his area (walks back to the start)");
                }
                if (off[0] > 0 && (off[0] -= BotSim.STEP_MS) <= 0) {
                    me.setPosition(on);
                }
                List<Point> at = new ArrayList<>();
                for (Character c : party.subList(1, 4)) {
                    at.add(c.getPosition());
                }
                int[] now = st.placement(at);
                boolean three = Arrays.stream(now).sum() == 3;
                if (!three || last[0] != null && !Arrays.equals(last[0], now)) {
                    stable[0] = 0;
                } else if ((stable[0] += BotSim.STEP_MS) >= 2000) {
                    stable[0] = Long.MIN_VALUE / 2;
                    if (Arrays.equals(now, want)) {
                        props.put(st.cleared(), "true");
                        return true;
                    }
                    assertTrue(tried.add(Arrays.toString(now)), "a combo was tried twice: " + Arrays.toString(now));
                    wrong.incrementAndGet();
                    if (off[0] < 0) { // after the first wrong try he steps off his barrel for 5 s
                        off[0] = 5000;
                        me.setPosition(new Point(door));
                    }
                }
                last[0] = three ? now : null;
                return false;
            });
            assertTrue(cleared, "no clear; tried " + tried);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    private static void shoes(Character c, int speed, int jump) {
        if (speed + jump > 0) {
            client.inventory.Equip e = (client.inventory.Equip) server.ItemInformationProvider.getInstance().getEquipById(1072001);
            e.setPosition((short) -7);
            e.setSpeed((short) speed);
            e.setJump((short) jump);
            c.getInventory(client.inventory.InventoryType.EQUIPPED).addItemFromDB(e);
            c.equipChanged();
        }
    }

    /** speed / jump: what the bots' shoes add to the client's 100 / 100. */
    private static void solve(Stage st, int stepMs, int speed, int jump) throws Exception {
        Point door = BotMaps.portal(st.map, "st00");
        int[] answer = st.combos.get(st.combos.size() - 1);
        try (BotSim s = new BotSim(st.map, new Point(door), new Point(door))) {
            s.stepMs = stepMs;
            s.kit(4000, 1500, 0, 0);
            Bot b2 = s.addBot(54, "SimBot2", new Point(door));
            Bot b3 = s.addBot(55, "SimBot3", new Point(door));
            for (Character c : List.of(s.bot, b2.bot, b3.bot)) {
                shoes(c, speed, jump);
            }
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
            List<Bot> all = List.of(s.self, b2, b3);
            for (int i = 0; i < 3; i++) {
                server.bot.move.LiveRoutes.profile(all.get(i), new int[]{50, 90, 10}[i]); // live: casual, agile, cautious
            }
            BotNav nav = BotNav.of(s.map);
            int[] aimed = {-1, -1, -1}, misses = new int[3], worst = new int[3];
            boolean[] air = new boolean[3];
            boolean cleared = PqWatch.run(s, "KPQ puzzle " + st + " step " + stepMs + " speed +" + speed + " jump +" + jump, all, 600_000, () -> {
                for (int i = 0; i < 3; i++) { // owner: a barrel takes at most 3 jumps; a jump that lands off the platform it aimed at is a miss
                    Bot b = all.get(i);
                    var phys = b.body.phys;
                    var plan = b.move.route.plan;
                    if (!phys.onGround() && !air[i]) {
                        air[i] = true;
                        aimed[i] = plan == null ? -1 : plan.to();
                    } else if (phys.onGround() && air[i]) {
                        air[i] = false;
                        int at = nav.platformOf(phys, b.bot.getPosition());
                        if (aimed[i] >= 0 && at != aimed[i]) {
                            worst[i] = Math.max(worst[i], ++misses[i]);
                        } else if (aimed[i] >= 0) {
                            misses[i] = 0;
                        }
                    }
                }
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
            System.out.println("KPQ " + st + " step " + stepMs + " speed +" + speed + " jump +" + jump + " worst misses in a row per bot " + Arrays.toString(worst));
            assertTrue(Arrays.stream(worst).max().getAsInt() < 3, "owner: a platform takes at most 3 jumps; misses in a row " + Arrays.toString(worst));
            assertTrue(!st.rope || s.run(60_000, () -> party.subList(1, 4).stream().allMatch(c -> st.area(c.getPosition()) < 0)), "still on the ropes");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
