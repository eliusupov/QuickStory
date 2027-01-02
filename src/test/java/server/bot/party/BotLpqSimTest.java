package server.bot.party;

import client.Character;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.move.BotNav;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import server.maps.ReactorDropEntry;
import scripting.reactor.ReactorScriptManager;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ludi PQ stage by stage on the real maps, with the real scripts and drops: the bots of a party under a real leader, and a bot leader. */
@Tag("sim")
class BotLpqSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void clear() {
        BotLpqLead.RUN.reset();
    }

    /** A real event instance (a Mockito one records every call of every bot every tick: the heap fills and GC takes the run), seeded like LudiPQ.js setup; its maps the sim's; clearPQ marks "cleared". */
    static EventInstanceManager eim(BotSim s, Map<String, String> props, Character lead, List<Character> players) throws Exception {
        EventInstanceManager eim = new EventInstanceManager(Mockito.mock(scripting.event.EventManager.class, Mockito.withSettings().stubOnly().defaultAnswer(Mockito.RETURNS_DEEP_STUBS)), "LudiPQ") {
            @Override
            public MapleMap getMapInstance(int id) {
                try {
                    MapleMap m = s.mapOf(id);
                    m.setEventInstance(this);
                    return m;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }

            @Override
            public void clearPQ() {
                setProperty("cleared", "1");
            }

            @Override
            public void changedMap(Character chr, int mapId) { // LudiPQ.js changedMap: out of the quest's maps, out of the run
                if (BotOpq.pqMap(s.map.getId()) ? !BotOpq.pqMap(mapId) || mapId == BotOpq.EXIT : mapId < 922010100 || mapId > 922011100) {
                    unregisterPlayer(chr);
                }
            }

            @Override
            public void monsterKilled(Character chr, server.life.Monster mob) { // LudiPQ.js monsterValue 1, monsterKilled empty: nothing but a kill count
            }

            @Override
            public void monsterKilled(server.life.Monster mob, boolean hasKiller) {
            }
        };
        @SuppressWarnings("unchecked")
        Map<Integer, Character> chars = (Map<Integer, Character>) BotKpqTest.field(eim, "chars");
        for (Character c : players) {
            chars.put(c.getId(), c);
        }
        eim.setLeader(lead);
        for (int st = 0; st <= 9; st++) {
            eim.setProperty("statusStg" + st, -1);
        }
        props.forEach(eim::setProperty);
        return eim;
    }

    /** The party: a real leader (null: the first bot leads) and the bots, in one party and the event. */
    static EventInstanceManager party(BotSim s, Character lead, List<Bot> bots, Map<String, String> props) throws Exception {
        Server srv = Server.getInstance();
        Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now()); // as live: the server clock is the bots' (it lags by its update interval at most)
        Character leader = lead != null ? lead : bots.get(0).bot;
        List<Character> players = new ArrayList<>();
        if (lead != null) {
            players.add(lead);
        }
        bots.forEach(b -> players.add(b.bot));
        EventInstanceManager eim = eim(s, props, leader, players);
        java.lang.reflect.Field chars = MapleMap.class.getDeclaredField("characters"); // the sim's owner is no one of the party: a script's warp of the whole map must not take him
        chars.setAccessible(true);
        ((java.util.Collection<?>) chars.get(s.owner.getMap())).remove(s.owner);
        net.server.world.Party party = new net.server.world.Party(1, new net.server.world.PartyCharacter(leader));
        for (Character c : players) {
            party.addMember(new net.server.world.PartyCharacter(c));
            c.setParty(party);
        }
        if (lead != null) {
            lead.setLevel(200);
        }
        for (Bot b : bots) {
            b.lead(b.bot == leader ? null : leader);
            b.bot.setMapTransitionComplete();
            BotKpqTest.online(b.bot);
            b.bot.setEventInstance(eim);
            BotKpqRunSimTest.liveGear(b.bot);
        }
        return eim;
    }

    static int lyingNear(MapleMap map, int item, Point at) {
        int n = 0;
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == item && it.isPlayerDrop()
                    && Math.abs(it.getPosition().x - at.x) <= 30 && Math.abs(it.getPosition().y - at.y) <= 60) {
                n += it.getItem().getQuantity();
            }
        }
        return n;
    }

    static String why(BotSim s, List<Bot> bots) {
        StringBuilder w = new StringBuilder();
        for (MapObject o : s.self.bot.getMap().getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp()) {
                w.append("\n item ").append(it.getItemId()).append(" at ").append(it.getPosition()).append(" plat ").append(BotNav.of(s.self.bot.getMap()).platformAt(it.getPosition()))
                        .append(" playerDrop ").append(it.isPlayerDrop()).append(" dropper ").append(String.valueOf(it.getDropper()));
            }
        }
        for (Bot b : bots) {
            w.append("\n ").append(b.bot.getName()).append(" ").append(b.bot.getJob()).append(" lv").append(b.bot.getLevel()).append(" map ").append(b.bot.getMapId())
                    .append(" at ").append(b.bot.getPosition()).append(" plat ").append(BotNav.of(b.bot.getMap()) == null ? -1 : BotNav.of(b.bot.getMap()).platformAt(b.bot.getPosition()))
                    .append(" passes ").append(b.bot.getItemQuantity(BotLpq.PASS, false)).append(" hp ").append(b.bot.getHp()).append('/').append(b.bot.getCurrentMaxHp())
                    .append(" mode ").append(b.mode()).append(" noWay ").append(b.move.noWay).append(" pots ").append(b.bot.getItemQuantity(2000002, false)).append("/").append(b.bot.getItemQuantity(2000003, false)).append(" notes ").append(b.notes());
        }
        s.tickErrors.stream().limit(1).forEach(e -> e.printStackTrace(System.out));
        return w + " " + s.tickErrors;
    }

    /** Stage 1: five bots of every kind hunt the 25 Ratz and bring every pass to the real leader standing by the balloon. */
    @Test
    void stageOneThePassesComeToTheLeader() throws Exception {
        Point npc = new Point(-157, -192);
        try (BotSim s = new BotSim(false, BotLpq.FIRST, npc, npc, Job.FIGHTER, 40)) {
            Character lead = BotKpqTest.lead(s, npc);
            List<Bot> bots = List.of(s.self, s.addBot(60, "SimHunter", npc, Job.HUNTER, 40), s.addBot(61, "SimSin", npc, Job.ASSASSIN, 38),
                    s.addBot(62, "SimFp", npc, Job.FP_WIZARD, 42), s.addBot(63, "SimCleric", npc, Job.CLERIC, 36));
            party(s, lead, bots, new HashMap<>(Map.of("statusStg1", "0")));
            BotKpqTest.realDrops(9300005, 9300006);
            s.live(7).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            boolean done = PqWatch.run(s, "LPQ stageOneThePassesComeToTheLeader", bots, 15 * 60_000, () -> lyingNear(s.map, BotLpq.PASS, lead.getPosition()) >= BotLpq.need(1));
            assertTrue(done, "passes at the leader " + lyingNear(s.map, BotLpq.PASS, lead.getPosition()) + why(s, bots));
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Owner: a real player who joined a bot's run is no lone fighter: the leader hunts too, and once the party (his passes counted) has them all he waits by the balloon for his. */
    @Test
    void stageOneTheLeaderHuntsBesideARealPlayer() throws Exception {
        Point npc = new Point(-157, -192);
        try (BotSim s = new BotSim(false, BotLpq.FIRST, npc, npc, Job.FIGHTER, 40)) {
            Character me = BotKpqTest.lead(s, npc);
            List<Bot> bots = List.of(s.self, s.addBot(60, "SimHunter", npc, Job.HUNTER, 40), s.addBot(61, "SimSin", npc, Job.ASSASSIN, 38),
                    s.addBot(62, "SimFp", npc, Job.FP_WIZARD, 42), s.addBot(63, "SimCleric", npc, Job.CLERIC, 36));
            EventInstanceManager eim = party(s, null, bots, new HashMap<>(Map.of("statusStg1", "0")));
            me.setEventInstance(eim);
            me.getInventory(client.inventory.InventoryType.ETC).addItem(new client.inventory.Item(BotLpq.PASS, (short) 0, (short) 5));
            BotKpqTest.realDrops(9300005, 9300006);
            s.live(7).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            int want = BotLpq.need(1) - 5;
            boolean done = PqWatch.run(s, "LPQ stageOneTheLeaderHuntsBesideARealPlayer", bots, 15 * 60_000, () -> s.self.bot.getItemQuantity(BotLpq.PASS, false) >= want);
            assertTrue(done, "leader passes " + s.self.bot.getItemQuantity(BotLpq.PASS, false) + " of " + want + why(s, bots));
            PqWatch.leaderHelped(s.self);
            s.run(20_000, () -> false);
            assertTrue(server.bot.life.BotTravel.clickable(s.self.bot.getPosition(), npc), "he waits by the balloon for the player's: " + s.self.bot.getPosition());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @SuppressWarnings("unchecked")
    static void boxDrops(int... reactors) throws Exception {
        java.lang.reflect.Field f = ReactorScriptManager.class.getDeclaredField("drops");
        f.setAccessible(true);
        Map<Integer, List<ReactorDropEntry>> drops = (Map<Integer, List<ReactorDropEntry>>) f.get(ReactorScriptManager.getInstance());
        for (int r : reactors) {
            drops.put(r, List.of(new ReactorDropEntry(BotLpq.PASS, 1, -1))); // reactordrops: each box drops its pass
        }
    }

    /** Six bots, one the leader: stage 2's boxes, the trap box last (it sends the whole map into its room), that room's boxes, out, and the leader hands in 15. */
    @Test
    void stageTwoTheBoxesAndTheTrapRoom() throws Exception {
        Point npc = new Point(181, -2652), st = new Point(-192, -2523);
        try (BotSim s = new BotSim(true, 922010200, npc, npc, Job.SPEARMAN, 41)) {
            List<Bot> bots = List.of(s.self, s.addBot(60, "SimHunter", st, Job.HUNTER, 40), s.addBot(61, "SimSin", st, Job.ASSASSIN, 38),
                    s.addBot(62, "SimFp", st, Job.FP_WIZARD, 42), s.addBot(63, "SimCleric", st, Job.CLERIC, 36), s.addBot(64, "SimDit", st, Job.BANDIT, 45));
            Map<String, String> props = new HashMap<>(Map.of("statusStg2", "-1"));
            EventInstanceManager eim = party(s, null, bots, props);
            boxDrops(BotLpq.BOX);
            boolean done = PqWatch.run(s, "LPQ stageTwoTheBoxesAndTheTrapRoom", bots, 15 * 60_000, () -> eim.getProperty("2stageclear") != null);
            StringBuilder rs = new StringBuilder();
            for (MapObject o : s.mapOf(922010200).getReactors()) {
                server.maps.Reactor r = (server.maps.Reactor) o;
                rs.append("\n reactor ").append(r.getId()).append(" at ").append(r.getPosition()).append(" state ").append(r.getState()).append(" alive ").append(r.isAlive()).append(" active ").append(r.isActive());
            }
            assertTrue(done, "leader passes " + s.self.bot.getItemQuantity(BotLpq.PASS, false) + why(s, bots) + rs + " lying " + BotLpq.lying(s.mapOf(922010200), BotLpq.PASS) + " props " + eim.getProperty("statusStg2"));
            PqWatch.leaderHelped(s.self);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    static final Job[] SIX = {Job.SPEARMAN, Job.HUNTER, Job.ASSASSIN, Job.FP_WIZARD, Job.CLERIC, Job.BANDIT};

    /** The stage's own mobs, read from its WZ map, put on the sim's copy with their real HP (they stand where they spawn). */
    static void natives(BotSim s, int mapId) throws Exception {
        MapleMap wz = server.maps.MapFactory.loadMapFromWz(mapId, 0, 1, null), m = s.mapOf(mapId);
        for (server.life.Monster mob : wz.getAllMonsters()) {
            m.spawnMonsterOnGroundBelow(server.life.LifeFactory.getMonster(mob.getId()), new Point(mob.getPosition()));
        }
    }

    /** Six bots of `jobs` (the first leads) at the stage's spawn, until the stage clears. */
    static List<Bot> six(BotSim s, Job[] jobs, Point at) throws Exception {
        List<Bot> bots = new ArrayList<>(List.of(s.self));
        for (int k = 1; k < jobs.length; k++) {
            bots.add(s.addBot(60 + k, "Sim" + k + jobs[k].name().charAt(0), new Point(at), jobs[k], 38 + k));
        }
        return bots;
    }

    static Point spawn(int mapId, int portal) throws Exception {
        try (BotSim probe = new BotSim(mapId, new Point(0, 0), new Point(0, 0))) {
            return new Point(probe.map.getPortal(portal).getPosition());
        }
    }

    static Point spawn(int mapId) throws Exception {
        try (BotSim probe = new BotSim(mapId, new Point(0, 0), new Point(0, 0))) {
            return new Point(probe.map.getPortal("st00").getPosition());
        }
    }

    /** Stage 3: Bloctopus passes and the boxes (each a pass and three more Bloctopus), 32 to the bot leader. */
    @Test
    void stageThreeBloctopusAndBoxes() throws Exception {
        int stage = 922010300;
        Point st = spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, SIX[0], 38)) {
            List<Bot> bots = six(s, SIX, st);
            Map<String, String> props = new HashMap<>(Map.of("statusStg3", "-1"));
            EventInstanceManager eim = party(s, null, bots, props);
            boxDrops(BotLpq.OCTO_BOX);
            BotKpqTest.realDrops(9300007);
            s.live(3).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            boolean done = PqWatch.run(s, "LPQ stageThreeBloctopusAndBoxes", bots, 15 * 60_000, () -> eim.getProperty("3stageclear") != null);
            assertTrue(done, "leader passes " + s.self.bot.getItemQuantity(BotLpq.PASS, false) + " lying " + BotLpq.lying(s.map, BotLpq.PASS) + why(s, bots));
            PqWatch.leaderHelped(s.self);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Stage 4: the dark rooms; a mage takes a Shadow Eye room, a weapon a Dark Eye one; the six passes to the leader. */
    @Test
    void stageFourEveryRoomToTheRightJob() throws Exception {
        stageFour(SIX);
    }

    static void stageFour(Job[] jobs) throws Exception {
        int stage = 922010400;
        Point st = spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, jobs[0], 38)) {
            List<Bot> bots = six(s, jobs, st);
            Map<String, String> props = new HashMap<>(Map.of("statusStg4", "-1"));
            EventInstanceManager eim = party(s, null, bots, props);
            BotKpqTest.realDrops(9300008, 9300014);
            for (int r = 1; r <= 5; r++) {
                natives(s, stage + r);
            }
            for (Bot b : bots) {
                b.bot.gainMeso(10_000, false);
            }
            java.util.Set<String> entered = new java.util.TreeSet<>(), unmarked = new java.util.TreeSet<>();
            boolean done = PqWatch.run(s, "LPQ stageFourEveryRoomToTheRightJob", bots, 15 * 60_000, () -> {
                for (Bot b : bots) {
                    for (BotLpq.Room r : BotLpq.rooms(s.map)) {
                        if (b.bot.getMapId() == r.map() && entered.add(r.portal()) && !BotLpq.marked(s.map, r.at())) {
                            unmarked.add(r.portal()); // he went in and no coin lay at the door
                        }
                    }
                }
                return eim.getProperty("4stageclear") != null;
            });
            assertTrue(done, "leader passes " + s.self.bot.getItemQuantity(BotLpq.PASS, false) + " lying " + BotLpq.lying(s.map, BotLpq.PASS) + why(s, bots));
            assertTrue(!entered.isEmpty() && unmarked.isEmpty(), "rooms entered " + entered + " without a door coin " + unmarked);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Stage 5: six rooms of boxes; room 1 a Teleport up, the ledge boxes a running jump, room 6 and the hall past the golems in Dark Sight; 24 passes. */
    @Test
    void stageFiveEveryRoomByItsWayIn() throws Exception {
        stageFive(SIX);
    }

    static void stageFive(Job[] jobs) throws Exception {
        int stage = 922010500;
        Point st = spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, jobs[0], 38)) {
            List<Bot> bots = six(s, jobs, st);
            Map<String, String> props = new HashMap<>(Map.of("statusStg5", "-1"));
            EventInstanceManager eim = party(s, null, bots, props);
            boxDrops(BotLpq.BOX);
            s.live(5);
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            for (int r = 1; r <= 6; r++) {
                natives(s, stage + r);
            }
            boolean done = PqWatch.run(s, "LPQ stageFiveEveryRoomByItsWayIn", bots, 20 * 60_000, () -> eim.getProperty("5stageclear") != null);
            StringBuilder rooms = new StringBuilder();
            for (int r = 1; r <= 6; r++) {
                MapleMap m = s.mapOf(stage + r);
                long standing = m.getReactors().stream().filter(o -> o instanceof server.maps.Reactor x && x.getId() == BotLpq.BOX && x.isAlive() && x.isActive()).count();
                rooms.append("\n room ").append(r).append(" boxes standing ").append(standing).append(" at ").append(m.getReactors().stream().filter(o -> o instanceof server.maps.Reactor x && x.getId() == BotLpq.BOX && x.isAlive() && x.isActive()).map(o -> o.getPosition().x + "," + o.getPosition().y).toList()).append(" passes lying ").append(m.getMapObjects().stream().filter(o -> o instanceof MapItem).count());
            }
            assertTrue(done, "leader passes " + s.self.bot.getItemQuantity(BotLpq.PASS, false) + " lying " + BotLpq.lying(s.map, BotLpq.PASS) + rooms + why(s, bots));
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Stage 5's golem room: a thief climbs past the golems in Dark Sight and breaks the four boxes, then leaves. */
    @Test
    void stageFiveTheThiefPassesTheGolemsInDarkSight() throws Exception {
        int room = 922010506;
        Point st = spawn(room);
        for (Job job : new Job[]{Job.BANDIT, Job.ASSASSIN}) {
            try (BotSim s = new BotSim(true, room, st, st, job, 38)) {
                Character lead = BotKpqTest.lead(s, new Point(-186, -267));
                Map<String, String> props = new HashMap<>(Map.of("statusStg5", "0"));
                EventInstanceManager eim = party(s, lead, List.of(s.self), props);
                boxDrops(BotLpq.BOX);
                s.live(6);
                for (int[] n : s.natives) {
                    s.mob(n[0], n[1], n[2]);
                }
                boolean done = s.run(6 * 60_000, () -> s.self.bot.getMapId() != room || !s.self.bot.isAlive());
                long standing = s.map.getReactors().stream().filter(o -> o instanceof server.maps.Reactor x && x.getId() == BotLpq.BOX && x.isAlive() && x.isActive()).count();
                assertTrue(done && s.self.bot.isAlive() && standing == 0, job + " boxes standing " + standing + why(s, List.of(s.self)));
                assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            }
        }
    }

    /** Each stage 5 room alone, by a job that can do it: in, its four boxes, their passes, out. */
    @Test
    void stageFiveEachRoomAlone() throws Exception {
        Object[][] cases = {{922010501, Job.FP_WIZARD}, {922010502, Job.HUNTER}, {922010503, Job.CLERIC}, {922010505, Job.ASSASSIN}, {922010502, Job.SPEARMAN}};
        StringBuilder fails = new StringBuilder();
        for (Object[] c : cases) {
            int room = (int) c[0];
            Job job = (Job) c[1];
            Point st = spawn(room);
            try (BotSim s = new BotSim(true, room, st, st, job, 40)) {
                Character lead = BotKpqTest.lead(s, new Point(-186, -267));
                EventInstanceManager eim = party(s, lead, List.of(s.self), new HashMap<>(Map.of("statusStg5", "0")));
                boxDrops(BotLpq.BOX);
                boolean done = s.run(6 * 60_000, () -> s.self.bot.getMapId() != room || !s.self.bot.isAlive());
                long standing = s.map.getReactors().stream().filter(o -> o instanceof server.maps.Reactor x && x.getId() == BotLpq.BOX && x.isAlive() && x.isActive()).count();
                if (!done || standing > 0 || s.self.bot.getItemQuantity(BotLpq.PASS, false) < 4 || !s.tickErrors.isEmpty()) {
                    fails.append("\n").append(room).append(" ").append(job).append(" boxes standing ").append(standing).append(" passes ").append(s.self.bot.getItemQuantity(BotLpq.PASS, false))
                            .append(" at ").append(s.self.bot.getPosition()).append(" ").append(s.tickErrors);
                }
            }
        }
        assertTrue(fails.isEmpty(), fails.toString());
    }

    /** The channel's delayed map actions (an item reactor fires 5 s after its item lands) run on the sim clock: call the returned runner each tick. */
    static Runnable scheduler() {
        List<long[]> due = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        net.server.services.task.channel.OverallService svc = Mockito.mock(net.server.services.task.channel.OverallService.class, Mockito.withSettings().stubOnly());
        Mockito.doAnswer(i -> {
            due.add(new long[]{BotClock.now() + i.<Long>getArgument(2)});
            acts.add(i.getArgument(1));
            return null;
        }).when(svc).registerOverallAction(Mockito.anyInt(), Mockito.any(), Mockito.anyLong());
        Mockito.when(Server.getInstance().getChannel(0, 1).getServiceAccess(net.server.services.type.ChannelServices.OVERALL)).thenReturn(svc);
        return () -> {
            for (int i = 0; i < due.size(); i++) {
                if (BotClock.now() >= due.get(i)[0]) {
                    due.remove(i);
                    acts.remove(i--).run();
                }
            }
        };
    }

    static boolean allOn(List<Bot> bots, int mapId) {
        return bots.stream().allMatch(b -> b.bot.getMapId() == mapId);
    }

    /** Stage 6: no one knows the boxes; they try, watch each other, mark the right ones with coins, and all reach the top portal. */
    @Test
    void stageSixTheBoxesAreLearnedAndEveryoneClimbs() throws Exception {
        int stage = 922010600;
        Point st = spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, SIX[0], 38)) {
            List<Bot> bots = six(s, SIX, st);
            EventInstanceManager eim = party(s, null, bots, new HashMap<>(Map.of("5stageclear", "1")));
            for (Bot b : bots) {
                b.bot.gainMeso(10_000, false);
            }
            boolean done = PqWatch.run(s, "LPQ stageSixTheBoxesAreLearnedAndEveryoneClimbs", bots, 20 * 60_000, () -> allOn(bots, 922010700));
            assertTrue(done, "answers " + BotLpq.shared(eim).answer + " wrong " + BotLpq.shared(eim).wrong + why(s, bots));
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Stage 6 with a player: his coin on a wrong box misleads until someone falls from it, his box use (the client's inner portal) is seen, no bot coin lands on a box seen wrong, and all climb. */
    @Test
    void stageSixAPlayersCoinAndBoxUseAreRead() throws Exception {
        int stage = 922010600;
        Point st = spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, SIX[0], 38)) {
            List<Bot> bots = six(s, SIX, st);
            Character lead = BotKpqTest.lead(s, new Point(138, -516));
            EventInstanceManager eim = party(s, lead, bots, new HashMap<>(Map.of("5stageclear", "1")));
            for (Bot b : bots) {
                b.bot.gainMeso(10_000, false);
            }
            lead.setEventInstance(eim);
            lead.gainMeso(10_000, false);
            new net.server.channel.handlers.MesoDropHandler().handlePacket(server.bot.BotPackets.in(server.bot.BotActs.mesoDrop((int) BotClock.now(), 10)), lead.getClient()); // on h001, a wrong box
            net.packet.OutPacket o = new net.packet.ByteBufOutPacket();
            o.writeByte(0);
            o.writeString("h005"); // row 2's right box, as the client reports it
            o.writeShort(-49);
            o.writeShort(-725);
            o.writeShort(61);
            o.writeShort(-915);
            new net.server.channel.handlers.InnerPortalHandler().handlePacket(new net.packet.ByteBufInPacket(io.netty.buffer.Unpooled.wrappedBuffer(o.getBytes())), lead.getClient());
            assertTrue(BotLpq.shared(eim).answer.get(2) == 2, "inner portal not read: " + BotLpq.shared(eim).answer);
            boolean done = PqWatch.run(s, "LPQ stageSixAPlayersCoinAndBoxUseAreRead", bots, 20 * 60_000, () -> allOn(bots, 922010700));
            assertTrue(done, "answers " + BotLpq.shared(eim).answer + " wrong " + BotLpq.shared(eim).wrong + why(s, bots));
            MapleMap m = s.mapOf(stage);
            List<List<BotLpq.Box>> rows = BotLpq.rows(m);
            List<String> bad = new ArrayList<>();
            for (MapObject x : m.getMapObjects()) {
                if (x instanceof MapItem it && it.getMeso() > 0 && it.getDropper() != lead) {
                    for (int r = 1; r <= rows.size(); r++) {
                        Integer a = BotLpq.shared(eim).answer.get(r);
                        for (int i = 0; a != null && i < rows.get(r - 1).size(); i++) {
                            Point at = rows.get(r - 1).get(i).at();
                            if (i != a && Math.abs(it.getPosition().x - at.x) <= 30 && Math.abs(it.getPosition().y - at.y) <= 60) {
                                bad.add("row " + r + " box " + i);
                            }
                        }
                    }
                }
            }
            assertTrue(bad.isEmpty(), "bot coins on wrong boxes " + bad);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** A player leads: "stop follow me" leaves the bot to the quest (not standing still), a "wait" ends when the party moves on, and "come here" from the next stage brings him into the same run. */
    @Test
    void aPlayersFollowWordsInTheQuest() throws Exception {
        Point st = spawn(BotLpq.FIRST);
        try (BotSim s = new BotSim(true, BotLpq.FIRST, st, st, Job.HUNTER, 40)) {
            Character lead = BotKpqTest.lead(s, st);
            EventInstanceManager eim = party(s, lead, List.of(s.self), new HashMap<>(Map.of("1stageclear", "1")));
            lead.setEventInstance(eim);
            assertTrue(BotParty.heard(s.self, lead, "stop follow me", server.bot.brain.BotBrain.Chat.PARTY));
            java.util.concurrent.CompletableFuture.runAsync(() -> { }, BotParty.pool).get(); // the order is applied on the party thread
            s.run(2_000, () -> false);
            assertTrue(!s.self.stay && !s.self.circuit.follow, "stay " + s.self.stay + " follow " + s.self.circuit.follow);
            assertTrue(BotParty.heard(s.self, lead, "wait", server.bot.brain.BotBrain.Chat.PARTY));
            java.util.concurrent.CompletableFuture.runAsync(() -> { }, BotParty.pool).get(); // the order is applied on the party thread
            s.run(2_000, () -> false);
            assertTrue(s.self.stay, "wait not taken");
            assertTrue(BotParty.heard(s.self, lead, "go do the pq", server.bot.brain.BotBrain.Chat.PARTY));
            java.util.concurrent.CompletableFuture.runAsync(() -> { }, BotParty.pool).get();
            assertTrue(!s.self.stay && !s.self.circuit.follow, "go do the pq: stay " + s.self.stay + " follow " + s.self.circuit.follow);
            s.self.stay = true;
            MapleMap two = eim.getMapInstance(922010200);
            lead.setMap(two);
            lead.setMapId(two.getId());
            boolean came = s.run(15_000, () -> s.self.bot.getMap() == two); // the party moves on: a wait does not hold him behind
            assertTrue(came, "stayed on " + s.self.bot.getMapId());
            MapleMap three = eim.getMapInstance(922010300);
            eim.setProperty("2stageclear", "1");
            s.self.stay = true;
            lead.setMap(three);
            lead.setMapId(three.getId());
            assertTrue(BotParty.heard(s.self, lead, "come here", server.bot.brain.BotBrain.Chat.PARTY));
            java.util.concurrent.CompletableFuture.runAsync(() -> { }, BotParty.pool).get(); // the order is applied on the party thread
            came = s.run(15_000, () -> s.self.bot.getMap() == three);
            assertTrue(came, "on " + s.self.bot.getMapId());
        }
    }

    /** "give passes" from the player who leads: a bot holding passes brings them all to his feet, whatever the stage asks of him. */
    @Test
    void givePassesBringsThemToThePlayer() throws Exception {
        Point st = spawn(BotLpq.FIRST);
        try (BotSim s = new BotSim(true, BotLpq.FIRST, st, st, Job.HUNTER, 40)) {
            Character lead = BotKpqTest.lead(s, new Point(-157, -192));
            EventInstanceManager eim = party(s, lead, List.of(s.self), new HashMap<>(Map.of("statusStg1", "0")));
            eim.setExclusiveItems(List.of(BotLpq.PASS, BotLpq.KEY)); // LudiPQ.js
            lead.setEventInstance(eim);
            client.inventory.manipulator.InventoryManipulator.addById(s.self.bot.getClient(), BotLpq.PASS, (short) 7, "", -1);
            assertTrue(BotParty.heard(s.self, lead, "give passes", server.bot.brain.BotBrain.Chat.MAP));
            java.util.concurrent.CompletableFuture.runAsync(() -> { }, BotParty.pool).get();
            boolean given = s.run(30_000, () -> lyingNear(s.map, BotLpq.PASS, lead.getPosition()) >= 7);
            assertTrue(given, "holds " + s.self.bot.getItemQuantity(BotLpq.PASS, false) + " lying " + lyingNear(s.map, BotLpq.PASS, lead.getPosition()) + why(s, List.of(s.self)));
        }
    }

    /** Stage 2's trap room with a player leading: a bot back on the stage map never warps after him into the room. */
    @Test
    void aBotOutOfTheTrapRoomStaysOnTheStage() throws Exception {
        Point st = new Point(-192, -2523);
        try (BotSim s = new BotSim(true, 922010200, st, st, Job.HUNTER, 40)) {
            Character lead = BotKpqTest.lead(s, st);
            party(s, lead, List.of(s.self), new HashMap<>(Map.of("2stageclear", "1")));
            MapleMap trap = s.mapOf(BotLpq.TRAP);
            lead.setMap(trap); // the trap box took him into the room
            lead.setMapId(BotLpq.TRAP);
            s.self.follow.followMapChange(lead);
            boolean warped = s.run(10_000, () -> s.self.bot.getMapId() != 922010200);
            assertTrue(!warped, "warped to " + s.self.bot.getMapId());
        }
    }

    /** Stage 7: the shooters snipe the ledge Ratz; each lure on its reactor brings Rombard down; his passes to the leader. */
    @Test
    void stageSevenTheShootersBringRombardDown() throws Exception {
        int stage = 922010700;
        Point st = spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, SIX[0], 38)) {
            List<Bot> bots = six(s, SIX, st);
            EventInstanceManager eim = party(s, null, bots, new HashMap<>());
            Runnable timers = scheduler();
            BotKpqTest.realDrops(9300169, 9300170, 9300171, 9300010);
            s.live(7).live.fakeDrops = false;
            s.live.respawn = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            boolean done = PqWatch.run(s, "LPQ stageSevenTheShootersBringRombardDown", bots, 20 * 60_000, () -> {
                timers.run();
                return eim.getProperty("7stageclear") != null;
            });
            assertTrue(done, "leader passes " + s.self.bot.getItemQuantity(BotLpq.PASS, false) + " mobs " + s.map.getAllMonsters().stream().map(m -> m.getId() + "@" + m.getPosition().x + "," + m.getPosition().y + (m.isAlive() ? "" : "dead")).toList() + why(s, bots));
            PqWatch.leaderHelped(s.self);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Stage 8: five stand on five of the nine boxes, the leader asks, and they search the combination by the wrong answers. */
    @Test
    void stageEightFiveOfNineFound() throws Exception {
        int stage = 922010800;
        Point st = spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, SIX[0], 38)) {
            List<Bot> bots = six(s, SIX, st);
            EventInstanceManager eim = party(s, null, bots, new HashMap<>());
            boolean done = PqWatch.run(s, "LPQ stageEightFiveOfNineFound", bots, 30 * 60_000, () -> eim.getProperty("8stageclear") != null);
            assertTrue(done, "combo " + eim.getProperty("stage8combo") + " wrong tries " + eim.wrongEffects() + why(s, bots));
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Stage 9: the ledge Ratz is sniped, its pass on the reactor brings Alishar, the party kills him and his key goes to the leader, who ends the run. */
    @Test
    void stageNineAlisharAndTheKey() throws Exception {
        int stage = 922010900;
        Point st = spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, Job.BANDIT, 45)) {
            List<Bot> bots = six(s, new Job[]{Job.BANDIT, Job.SPEARMAN, Job.HUNTER, Job.ASSASSIN, Job.FP_WIZARD, Job.CLERIC}, st);
            EventInstanceManager eim = party(s, null, bots, new HashMap<>());
            Runnable timers = scheduler();
            BotKpqTest.realDrops(9300006, 9300012);
            s.live(9).live.fakeDrops = false;
            s.live.respawn = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            for (Bot b : bots) { // the bag bots bring: small potions, a few real ones, some Elixirs
                var use = b.bot.getInventory(client.inventory.InventoryType.USE);
                use.addItem(new client.inventory.Item(2010000, (short) 0, (short) 200));
                use.addItem(new client.inventory.Item(2000002, (short) 0, (short) 100));
                use.addItem(new client.inventory.Item(2000004, (short) 0, (short) 10));
            }
            java.util.Set<String> dead = new java.util.TreeSet<>();
            boolean done = PqWatch.run(s, "LPQ stageNineAlisharAndTheKey", bots, 20 * 60_000, () -> {
                timers.run();
                bots.stream().filter(b -> !b.bot.isAlive()).forEach(b -> dead.add(b.bot.getName() + " " + b.bot.getJob() + " max HP " + b.bot.getCurrentMaxHp()));
                return eim.getProperty("cleared") != null;
            });
            assertTrue(done, "leader key " + s.self.bot.getItemQuantity(BotLpq.KEY, false) + " mobs " + s.map.getAllMonsters().stream().map(m -> m.getId() + "@" + m.getPosition().x + "," + m.getPosition().y + " hp " + m.getHp()).toList() + why(s, bots));
            assertTrue(dead.isEmpty(), "died with potions in the bag: " + dead);
            PqWatch.leaderHelped(s.self);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** The bonus stage and Arturo: boxes broken, out through the balloon, the prize, home to Ludibrium. */
    @Test
    void bonusAndPrizeThenHome() throws Exception {
        Point at = new Point(-34, 489);
        try (BotSim s = new BotSim(true, BotLpq.BONUS, at, at, SIX[0], 40)) {
            List<Bot> bots = six(s, SIX, at);
            party(s, null, bots, new HashMap<>());
            boolean done = PqWatch.run(s, "LPQ bonusAndPrizeThenHome", bots, 5 * 60_000, () -> allOn(bots, BotLpq.TOWN));
            assertTrue(done, why(s, bots));
            for (Bot b : bots) {
                assertTrue(server.partyquest.LudiPqReward.clears(b.bot) == 1, b.bot.getName() + " clears " + server.partyquest.LudiPqReward.clears(b.bot));
            }
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
