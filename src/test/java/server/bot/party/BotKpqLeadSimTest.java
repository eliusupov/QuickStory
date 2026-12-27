package server.bot.party;

import client.Character;
import client.Job;
import net.server.Server;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotMaps;
import server.bot.BotSim;
import server.bot.party.BotKpqPuzzle.Stage;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kerning PQ led by a bot (BotKpqLead) through the real Cloto script: stage 1 passes, the puzzles, stage 5 passes. */
@Tag("sim")
class BotKpqLeadSimTest {
    private static final int STAGE1 = 103000800;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void clear() {
        BotKpqLead.reset();
    }

    /** The three bots and their leader, a bot, in one party; the leader leads the run. */
    private static Bot party(BotSim s, List<Bot> members, Bot lead) {
        Party p = new Party(1, new PartyCharacter(lead.bot));
        p.addMember(new PartyCharacter(lead.bot));
        lead.bot.setParty(p);
        lead.lead(null);
        List<Integer> ids = new ArrayList<>(List.of(lead.bot.getId()));
        for (Bot b : members) {
            p.addMember(new PartyCharacter(b.bot));
            b.bot.setParty(p);
            b.lead(lead.bot);
            ids.add(b.bot.getId());
        }
        BotKpqLead.begin(ids, BotClock.now());
        return lead;
    }

    private static String why(BotSim s, List<Bot> all) {
        StringBuilder why = new StringBuilder();
        for (Bot b : all) {
            why.append(" | ").append(b.bot.getName()).append(" pass ").append(b.bot.getItemQuantity(BotKpq.PASS, false)).append(" at ").append(b.bot.getPosition()).append(" mode ").append(b.mode());
        }
        for (server.maps.MapObject o : s.map.getMapObjects()) {
            if (o instanceof server.maps.MapItem it && !it.isPickedUp() && it.getItemId() == BotKpq.PASS) {
                why.append(" | pass on floor at ").append(it.getPosition()).append(" player ").append(it.isPlayerDrop()).append(" by ").append(it.getDropper() instanceof Character d ? d.getName() : "mob");
            }
        }
        return why.toString();
    }

    private static List<Character> chars(List<Bot> bots) {
        return bots.stream().map(b -> b.bot).toList();
    }

    /** Four lobby bots in the level range make a run, one at a time; a bot over 35 or out of the lobby is not taken; the next run waits the gap. */
    @Test
    void theLobbyMakesOneRunAtATime() throws Exception {
        int kerning = BotKpq.kerning();
        try (BotSim s = new BotSim(true, kerning, new Point(0, 0), new Point(0, 0), Job.THIEF, 25)) {
            List<Bot> lobby = new ArrayList<>(List.of(s.self));
            for (int k = 0; k < 3; k++) {
                lobby.add(s.addBot(54 + k, "SimLobby" + k, new Point(0, 0), Job.WARRIOR, 22 + k));
            }
            Bot high = s.addBot(60, "SimHigh", new Point(0, 0), Job.MAGICIAN, 36);
            Bot away = s.addBot(61, "SimAway", new Point(0, 0), Job.BOWMAN, 24);
            for (Bot b : lobby) {
                BotKpq.lobby().add(b.bot.getId());
            }
            BotKpq.lobby().add(high.bot.getId());
            try {
                Random now0 = new Random() {
                    @Override
                    public double nextDouble() {
                        return 0;
                    }
                };
                long t = BotClock.now();
                BotKpqLead.minute(t, now0); // after a start: the first run within one gap
                assertTrue(BotKpqLead.active() == null);
                BotKpqLead.minute(t, now0);
                BotKpqLead.Lead run = BotKpqLead.active();
                assertTrue(run != null, "a run of the four");
                assertEquals(lobby.stream().map(b -> b.bot.getId()).sorted().toList(), run.members.stream().sorted().toList());
                assertTrue(!run.members.contains(high.bot.getId()) && !run.members.contains(away.bot.getId()));
                BotKpqLead.minute(t + 60_000, now0);
                assertTrue(BotKpqLead.active() == run, "one run at a time");
                run.entered = true;
                run.done = true;
                BotKpqLead.minute(t + 30 * 60_000, now0);
                assertTrue(BotKpqLead.active() == null);
                BotKpqLead.minute(t + BotKpqLead.GAP_MS - 60_000, now0);
                assertTrue(BotKpqLead.active() == null, "the next run waits the gap");
                BotKpqLead.minute(t + BotKpqLead.GAP_MS, now0);
                assertTrue(BotKpqLead.active() != null, "the next run after the gap");
            } finally {
                BotKpq.lobby().clear();
            }
        }
    }

    @Test
    void aBotLeaderChecksTheRopes() throws Exception {
        puzzle(BotKpqPuzzle.ROPES);
    }

    @Test
    void aBotLeaderChecksTheBarrels() throws Exception {
        puzzle(BotKpqPuzzle.BARRELS);
    }

    /** Cloto's welcome draws the answer; the three search the combos, the leader checks each with Cloto until the gate opens. */
    private static void puzzle(Stage st) throws Exception {
        Point door = BotMaps.portal(st.map, "st00");
        try (BotSim s = new BotSim(true, st.map, new Point(door), new Point(door), Job.MAGICIAN, 24)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            Bot b2 = s.addBot(54, "SimBot2", new Point(door), Job.THIEF, 23);
            Bot b3 = s.addBot(55, "SimBot3", new Point(door), Job.BOWMAN, 22);
            Bot lead = s.addBot(60, "SimLead", new Point(door), Job.WARRIOR, 25);
            List<Bot> all = List.of(lead, s.self, b2, b3);
            List<Character> players = chars(all);
            Map<String, String> props = new HashMap<>();
            AtomicInteger wrong = new AtomicInteger();
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.getPlayers()).thenReturn(players);
            Mockito.when(eim.getPlayerCount()).thenReturn(players.size());
            Mockito.when(eim.getProperty(Mockito.anyString())).thenAnswer(i -> props.get(i.<String>getArgument(0)));
            Mockito.doAnswer(i -> props.put(i.getArgument(0), i.getArgument(1))).when(eim).setProperty(Mockito.anyString(), Mockito.anyString());
            Mockito.when(eim.wrongEffects()).thenAnswer(i -> wrong.get());
            Mockito.doAnswer(i -> wrong.incrementAndGet()).when(eim).showWrongEffect();
            Mockito.when(eim.isEventLeader(Mockito.any())).thenAnswer(i -> i.<Character>getArgument(0) == lead.bot);
            for (Bot b : all) {
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim);
            }
            party(s, List.of(s.self, b2, b3), lead);
            boolean cleared = PqWatch.run(s, "KPQ lead " + st, all, 15 * 60_000, () -> props.containsKey(st.cleared()));
            assertTrue(cleared, "no clear after " + wrong.get() + " wrong checks; props " + props + " lead at " + lead.bot.getPosition() + " mode " + lead.mode() + " " + s.tickErrors);
            assertTrue(wrong.get() < st.combos.size(), "a combo checked twice: " + wrong.get());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Stage 1: every bot gets its pass from Cloto and drops it at the leader's feet; the leader picks them up and clears the stage. */
    @Test
    void aBotLeaderClearsStageOne() throws Exception {
        Point spawn;
        try (BotSim probe = new BotSim(STAGE1, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        try (BotSim s = new BotSim(false, STAGE1, spawn, spawn, Job.BOWMAN, 24)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            List<Bot> members = List.of(s.self, s.addBot(54, "SimMage", new Point(spawn), Job.MAGICIAN, 23), s.addBot(55, "SimWarrior", new Point(spawn), Job.WARRIOR, 25));
            Bot lead = s.addBot(60, "SimLead", new Point(spawn), Job.THIEF, 24);
            Map<Integer, Integer> grid = new HashMap<>() {
                @Override
                public Integer put(Integer id, Integer q) { // Cloto's draw: 10, 20 and 8 coupons, as BotKpqStage1SimBase's pool
                    return super.put(id, q > 0 && !containsKey(id) ? new int[]{1, 3, 7}[size() % 3] : q);
                }
            };
            EventInstanceManager eim = BotKpqTest.event(lead.bot, grid, chars(members));
            List<Bot> all = new ArrayList<>(members);
            all.add(lead);
            for (Bot b : all) {
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim);
                BotKpqRunSimTest.liveGear(b.bot);
            }
            party(s, members, lead);
            BotKpqTest.realDrops(9300001);
            s.live(7).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            boolean cleared = PqWatch.run(s, "KPQ lead stage 1", all, 20 * 60_000, () -> eim.getProperty("1stageclear") != null);
            assertTrue(cleared, "no clear: leader passes " + lead.bot.getItemQuantity(BotKpq.PASS, false) + " at " + lead.bot.getPosition() + " mode " + lead.mode()
                    + " grid " + grid + why(s, all) + " " + s.tickErrors);
            PqWatch.leaderHelped(lead);
        }
    }

    /** Stage 5 from its spawn: all four hunt the passes, the leader goes over to Cloto once they hold ten, gets them there and hands them in. */
    @Test
    void aBotLeaderClearsStageFive() throws Exception {
        int stage5 = STAGE1 + 4;
        Point spawn;
        try (BotSim probe = new BotSim(stage5, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        try (BotSim s = new BotSim(false, stage5, spawn, spawn, Job.BOWMAN, 26)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            List<Bot> members = List.of(s.self, s.addBot(54, "SimMage", new Point(spawn), Job.MAGICIAN, 25), s.addBot(55, "SimWarrior", new Point(spawn), Job.WARRIOR, 27));
            Bot lead = s.addBot(60, "SimLead", new Point(spawn), Job.THIEF, 26);
            List<Bot> all = new ArrayList<>(members);
            all.add(lead);
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1); // the stage's in-map portals go through the real changeMap: it asks the channel's player storage
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            net.server.PlayerStorage storage = Mockito.mock(net.server.PlayerStorage.class);
            Mockito.when(ch.getPlayerStorage()).thenReturn(storage);
            Mockito.when(storage.getCharacterById(Mockito.anyInt())).thenAnswer(i -> all.stream().map(b -> b.bot).filter(c -> c.getId() == i.<Integer>getArgument(0)).findFirst().orElse(null));
            Map<String, String> props = new HashMap<>();
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.getMapInstance(Mockito.anyInt())).thenAnswer(i -> s.mapOf(i.<Integer>getArgument(0)));
            Mockito.when(eim.getPlayers()).thenReturn(chars(all));
            Mockito.when(eim.getPlayerCount()).thenReturn(all.size());
            Mockito.when(eim.getProperty(Mockito.anyString())).thenAnswer(i -> props.get(i.<String>getArgument(0)));
            Mockito.doAnswer(i -> props.put(i.getArgument(0), i.getArgument(1))).when(eim).setProperty(Mockito.anyString(), Mockito.anyString());
            Mockito.when(eim.isEventLeader(Mockito.any())).thenAnswer(i -> i.<Character>getArgument(0) == lead.bot);
            Mockito.when(eim.gridCheck(Mockito.any())).thenReturn(-1);
            for (Bot b : all) {
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim);
                BotKpqRunSimTest.liveGear(b.bot);
            }
            party(s, members, lead);
            BotKpqTest.realDrops(9300000, 9300002, 9300003);
            s.live(11).live.fakeDrops = false;
            s.live.respawn = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            boolean cleared = PqWatch.run(s, "KPQ lead stage 5", all, 25 * 60_000, () -> props.containsKey("5stageclear"));
            assertTrue(cleared, "no clear, kills " + s.live.kills + why(s, all) + " " + s.tickErrors);
            PqWatch.leaderHelped(lead);
        }
    }
}
