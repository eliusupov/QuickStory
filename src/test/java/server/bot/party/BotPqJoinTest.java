package server.bot.party;

import client.Character;
import client.Client;
import client.Job;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.handlers.PartyOperationHandler;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import net.server.world.PartyOperation;
import net.server.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.Bot;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.BotSim;
import server.bot.brain.BotBrain;
import server.bot.brain.BotVoice;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real player's "join pq" in each PQ lobby town: a lobby bot leads a quick party, invites him, asks "ready?" and on his yes heads for the entry NPC. */
class BotPqJoinTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
        BotVoice.live = false;
    }

    @AfterAll
    static void done() {
        BotVoice.live = true;
    }

    @AfterEach
    void clear() {
        BotKpqLead.reset();
        BotLpqLead.RUN.reset();
        BotHpqLead.reset();
        BotOpq.RUN.reset();
        BotOpq.LOBBY.members().clear();
        BotKpq.lobby().clear();
        BotLpq.LOBBY.members().clear();
        BotHpq.LOBBY.members().clear();
    }

    /** One PQ: its town, its lobby, the bots' levels, the player's level, its join run. */
    private record Pq(String name, int town, Set<Integer> lobby, int bots, int botLevel, int level, int npc, Supplier<Object> joined) {
    }

    private static final Pq KPQ = new Pq("kpq", 103000000, BotKpq.lobby(), 3, 25, 30, BotKpq.LAKELIS, BotKpqLead::joined);
    private static final Pq LPQ = new Pq("lpq", BotLpq.TOWN, BotLpq.LOBBY.members(), 5, 40, 45, BotLpq.ENTRY, BotLpqLead.RUN::joined);
    private static final Pq OPQ = new Pq("opq", BotOpq.TOWN, BotOpq.LOBBY.members(), 5, 60, 120, BotOpq.WONKY, BotOpq.RUN::joined);
    private static final Pq HPQ = new Pq("hpq", BotHpq.PARK, BotHpq.LOBBY.members(), 3, 15, 15, BotHpq.TORY, BotHpqLead::joined);

    @Test
    void joinPqInKerningCity() throws Exception {
        run(KPQ);
    }

    @Test
    void joinPqOnEosTower100() throws Exception {
        run(LPQ);
    }

    /** Any level from 51 up, here 120. */
    @Test
    void joinPqAtTheTowerOfGoddess() throws Exception {
        run(OPQ);
    }

    @Test
    void joinPqInHenesysPark() throws Exception {
        run(HPQ);
    }

    @Test
    void joinLinesAndReadyLines() {
        for (String t : new String[]{"join pq", "join kpq", "can i join", "JOIN PQ", "joinpq", "jooin?", "can i join ur pq", "let me in", "take me pls", "joining", "add me to pq", "add me kpq pls"}) {
            assertTrue(BotPqJoin.JOIN.matcher(t).find(), t);
        }
        for (String t : new String[]{"join my party", "who wants pq", "join my guild", "hi", "invite me", "add me"}) {
            assertFalse(BotPqJoin.JOIN.matcher(t).find(), t);
        }
        for (String t : new String[]{"I want pq", "want kpq", "J > pq", "j>pq", "J> kpq!!", "lf pq", "looking for pq", "looking for party", "need pq", "pq?", "lfg kpq"}) {
            assertTrue(BotPqJoin.WANT.matcher(t).find(), t);
        }
        for (String t : new String[]{"R > pq", "r>kpq", "lfm kpq", "recruiting pq", "need 2 more for pq", "lf 2 pq", "inv me pq", "my party needs pq", "who wants pq", "S> pq cloak", "B > pq scroll", "hi", "pq"}) {
            assertFalse(BotPqJoin.WANT.matcher(t).find(), t);
        }
        for (String t : new String[]{"ready", "rdy", "r", "yes", "ok", "go", "gogo", "lets go", "let's go", "im ready", "k", "y", "start"}) {
            assertTrue(BotPqJoin.READY.matcher(t).find(), t);
        }
        for (String t : new String[]{"not ready", "wait", "no", "sec", "brb", "nah", "hold on"}) {
            assertFalse(BotPqJoin.READY.matcher(t).find(), t);
        }
    }

    private static Point spawn(int town) throws Exception {
        try (BotSim probe = new BotSim(town, new Point(0, 0), new Point(0, 0))) {
            return new Point(probe.map.getPortal(0).getPosition());
        }
    }

    private static Lead lead(Pq pq) {
        Object o = pq.joined().get();
        if (o == null) {
            return null;
        }
        if (o instanceof BotKpqLead.Lead l) {
            return new Lead(l.leader, () -> l.done, () -> l.asked || l.entered, l.join);
        }
        if (o instanceof BotPqLead.Lead l) {
            return new Lead(l.leader, () -> l.done, () -> l.asked || l.entered, l.join);
        }
        BotHpqLead.Lead l = (BotHpqLead.Lead) o;
        return new Lead(l.leader, () -> l.done, () -> l.asked || l.entered, l.join);
    }

    private record Lead(int leader, Supplier<Boolean> done, Supplier<Boolean> atNpc, BotPqJoin.Wait join) {
    }

    private void run(Pq pq) throws Exception {
        Point at = spawn(pq.town());
        try (BotSim s = new BotSim(true, pq.town(), new Point(at), new Point(at), Job.WARRIOR, pq.botLevel())) {
            World w = Server.getInstance().getWorld(0);
            Map<Integer, Party> parties = new HashMap<>();
            Mockito.when(w.createParty(Mockito.any())).thenAnswer(i -> {
                Party p = new Party(50 + parties.size(), i.getArgument(0));
                p.addMember(i.getArgument(0));
                parties.put(p.getId(), p);
                return p;
            });
            Mockito.when(w.getParty(Mockito.anyInt())).thenAnswer(i -> parties.get(i.<Integer>getArgument(0)));
            Mockito.when(w.getPartySearchCoordinator()).thenReturn(Mockito.mock(net.server.coordinator.partysearch.PartySearchCoordinator.class));
            Mockito.doAnswer(i -> {
                Party p = parties.get(i.<Integer>getArgument(0));
                PartyCharacter pc = i.getArgument(2);
                if (i.getArgument(1) == PartyOperation.JOIN) {
                    p.addMember(pc);
                }
                if (i.getArgument(1) == PartyOperation.CHANGE_LEADER) {
                    p.setLeader(pc);
                }
                for (PartyCharacter m : p.getMembers()) {
                    m.getPlayer().setParty(p);
                    m.getPlayer().setMPC(m);
                }
                return null;
            }).when(w).updateParty(Mockito.anyInt(), Mockito.any(PartyOperation.class), Mockito.any());

            Job[] jobs = {Job.MAGICIAN, Job.THIEF, Job.BOWMAN, Job.WARRIOR, Job.PIRATE};
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int k = 1; k < pq.bots(); k++) {
                bots.add(s.addBot(60 + k, "SimLobby" + k, new Point(at.x + 20 * k, at.y), jobs[k % jobs.length], pq.botLevel()));
            }
            for (Bot b : bots) {
                b.lead(null);
                pq.lobby().add(b.bot.getId());
                BotKpqTest.online(b.bot);
            }

            Character me = s.player(2, new Point(at));
            me.setLevel(pq.level());
            BotSim.setField(me, "loggedIn", true);
            Client mc = me.getClient();
            Mockito.when(mc.getPlayer()).thenReturn(me);
            Mockito.when(mc.getChannel()).thenReturn(bots.get(0).bot.getClient().getChannel());
            Mockito.when(mc.getWorldServer()).thenReturn(w);
            Mockito.when(mc.tryacquireClient()).thenReturn(true);
            try {
                BotHooks.onChat(me, "join " + pq.name() + " pls", BotBrain.Chat.MAP, null);
                Lead l = lead(pq);
                assertNotNull(l, pq.name() + ": a join run");
                assertEquals(me, l.join().player);
                Bot leader = BotRoster.BOTS.get(l.leader());

                s.run(5_000, () -> leader.bot.getParty() != null && InviteCoordinator.hasInvite(InviteType.PARTY, me.getId()));
                Party p = leader.bot.getParty();
                assertNotNull(p, "the leader made a party; done " + l.done().get() + " " + s.tickErrors);
                assertEquals(pq.bots(), p.getMembers().size(), "the bots are in it");
                assertTrue(InviteCoordinator.hasInvite(InviteType.PARTY, me.getId()), "he got the invite");

                OutPacket o = new ByteBufOutPacket(); // he accepts, as the client does
                o.writeByte(3);
                o.writeInt(p.getId());
                new PartyOperationHandler().handlePacket(BotPackets.in(o), mc);
                assertEquals(p, me.getParty(), "he joined");
                assertEquals(leader.bot.getId(), p.getLeaderId(), "the bot keeps leading");

                s.run(5_000, () -> l.join().askedAt != 0);
                assertTrue(l.join().askedAt != 0, "the leader asked ready?");
                BotHooks.onChat(me, "wait", BotBrain.Chat.PARTY, null);
                s.run(2_000, () -> false);
                assertEquals(0, l.join().readyAt, "a wait is not a yes");
                assertFalse(leader.stay, "nor a stay order");

                BotHooks.onChat(me, "ready", BotBrain.Chat.PARTY, null);
                assertTrue(l.join().ready, "heard");
                s.run(5_000, () -> l.join().readyAt != 0);
                assertTrue(l.join().readyAt != 0, "his ready starts it; done " + l.done().get() + " ready " + l.join().ready + " maps " + me.getMapId() + "/" + leader.bot.getMapId() + " in " + leader.bot.getParty());
                Point npc = server.bot.life.BotTravel.npc(leader.bot, pq.npc()).getPosition(); // the sim runs no event script: he clicks the NPC, the run's entry is the bot runs' own
                s.run(60_000, () -> l.done().get() || l.atNpc().get() || server.bot.life.BotTravel.clickable(leader.bot.getPosition(), npc));
                assertTrue(l.atNpc().get() || server.bot.life.BotTravel.clickable(leader.bot.getPosition(), npc), "the leader walked to the entry NPC " + npc + "; done " + l.done().get() + " at " + leader.bot.getPosition() + " mode " + leader.mode() + " " + s.tickErrors);
                assertEquals(leader.bot.getId(), p.getLeaderId());
                assertEquals(pq.bots() + 1, p.getMembers().size());

                BotHooks.onChat(me, "join pq", BotBrain.Chat.MAP, null);
                assertEquals(l.join(), lead(pq).join(), "saying it again keeps his run");
            } finally {
                for (Bot b : bots) {
                    InviteCoordinator.removeInvite(InviteType.PARTY, b.bot.getId());
                }
                InviteCoordinator.removeInvite(InviteType.PARTY, me.getId());
            }
        }
    }

    @Test
    void tooLowOrOutsideATownStartsNothing() throws Exception {
        Point at = spawn(KPQ.town());
        try (BotSim s = new BotSim(true, KPQ.town(), new Point(at), new Point(at), Job.WARRIOR, 25)) {
            for (int k = 1; k < 3; k++) {
                s.addBot(60 + k, "SimLobby" + k, new Point(at), Job.THIEF, 25).lead(null);
            }
            s.self.lead(null);
            Character me = s.player(2, new Point(at));
            Mockito.when(me.getClient().getPlayer()).thenReturn(me);
            me.setLevel(15);
            assertTrue(BotPqJoin.heard(me, "join pq", BotBrain.Chat.MAP), "a bot says why");
            assertNull(BotKpqLead.joined(), "level 15 is under Kerning PQ's 21");
            me.setLevel(30);
            assertTrue(BotPqJoin.heard(me, "join pq", BotBrain.Chat.MAP));
            assertNull(BotKpqLead.joined(), "nobody in the lobby: no run");
            assertFalse(BotPqJoin.heard(me, "join my party", BotBrain.Chat.MAP), "not a join: BotRecruit's");
            assertFalse(BotPqJoin.heard(me, "R > pq", BotBrain.Chat.MAP), "he recruits: BotRecruit's");
            assertTrue(BotPqJoin.heard(me, "J > pq", BotBrain.Chat.MAP), "J> is a join, nobody in the lobby: no run");
        }
    }
}
