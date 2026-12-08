package server.bot;

import client.Character;
import client.Client;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.handlers.PartyOperationHandler;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import net.server.world.PartyOperation;
import net.server.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kerning PQ for bots: the lobby phrase, the party invite, and stage 1 against the real Cloto script. */
class BotKpqTest {
    private static final int STAGE1 = 103000800;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static Character chatter(int channel, int mapId, int level, Job job) {
        Character c = Mockito.mock(Character.class);
        Client cl = Mockito.mock(Client.class);
        Mockito.when(cl.getChannel()).thenReturn(channel);
        Mockito.when(c.getClient()).thenReturn(cl);
        Mockito.when(c.getMapId()).thenReturn(mapId);
        Mockito.when(c.getLevel()).thenReturn(level);
        Mockito.when(c.getJob()).thenReturn(job);
        Mockito.when(c.getId()).thenReturn(901);
        return c;
    }

    @Test
    void phraseIsTheLobbyLine() {
        assertEquals("J > pq sin 24", BotKpq.phrase(410, 24));
        assertEquals("J > pq dit 27", BotKpq.phrase(420, 27));
        assertEquals("J > pq cleric 25", BotKpq.phrase(230, 25));
        assertEquals("J > pq thief 22", BotKpq.phrase(400, 22));
        assertEquals("J > pq sin 70", BotKpq.phrase(412, 70));
        assertNull(BotKpq.phrase(0, 22));
    }

    @Test
    void lobbyBotSaysItOnlyOnChannelOneInKerning() {
        int kerning = BotKpq.kerning();
        assertEquals(103000000, kerning);
        Random rnd = new Random(3);
        Character on1 = chatter(1, kerning, 24, Job.ASSASSIN);
        Character on2 = chatter(2, kerning, 24, Job.ASSASSIN);
        Character elsewhere = chatter(1, 100000000, 24, Job.ASSASSIN);
        Character low = chatter(1, kerning, BotKpq.script().minLevel() - 1, Job.ASSASSIN);
        BotKpq.Lobby l1 = new BotKpq.Lobby(1), l2 = new BotKpq.Lobby(2), l3 = new BotKpq.Lobby(3), l4 = new BotKpq.Lobby(4);
        String said = null;
        for (long now = 0; now < 600_000; now += 1000) {
            String s = l1.chat(on1, now, rnd);
            said = said == null ? s : said;
            assertNull(l2.chat(on2, now, rnd));
            assertNull(l3.chat(elsewhere, now, rnd));
            assertNull(l4.chat(low, now, rnd));
        }
        assertEquals("J > pq sin 24", said);
    }

    @Test
    void lobbyJoinIsRareAndOnlyForTheLevelRange() {
        Character in = chatter(1, 103000000, 24, Job.THIEF);
        Character out = chatter(1, 103000000, 15, Job.THIEF);
        Mockito.when(in.getId()).thenReturn(910);
        Mockito.when(out.getId()).thenReturn(911);
        assertNull(BotKpq.join(out, new Random(1) {
            @Override
            public int nextInt(int n) {
                return 0;
            }
        }));
        int joined = 0;
        Random r = new Random(7);
        for (int i = 0; i < 1000; i++) {
            BotKpq.Lobby l = BotKpq.join(in, r);
            if (l != null) {
                joined++;
                l.leave();
            }
        }
        assertTrue(joined > 0 && joined < 300, "joined " + joined);
    }

    @Test
    void botAcceptsARealPlayersInviteAndNeverLeads() throws Exception {
        try (BotSim s = new BotSim(true, 103000000, new Point(0, 0), new Point(0, 0), Job.THIEF, 24)) {
            Character lead = s.player(7, new Point(10, 0));
            lead.setLevel(30);
            World w = Server.getInstance().getWorld(0);
            Map<Integer, Party> parties = new HashMap<>();
            Mockito.when(w.createParty(Mockito.any())).thenAnswer(i -> {
                Party p = new Party(5, i.getArgument(0));
                p.addMember(i.getArgument(0));
                parties.put(5, p);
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
                for (PartyCharacter m : p.getMembers()) {
                    Character ch = m.getPlayer();
                    ch.setParty(p);
                    ch.setMPC(m);
                }
                return null;
            }).when(w).updateParty(Mockito.anyInt(), Mockito.any(PartyOperation.class), Mockito.any());
            Client lc = lead.getClient();
            Mockito.when(lc.getPlayer()).thenReturn(lead);
            Mockito.when(lc.getWorldServer()).thenReturn(w);
            net.server.PlayerStorage ps = Mockito.mock(net.server.PlayerStorage.class);
            Mockito.when(w.getPlayerStorage()).thenReturn(ps);
            Mockito.when(ps.getCharacterByName(s.bot.getName())).thenReturn(s.bot);

            OutPacket o = new ByteBufOutPacket();
            o.writeByte(4);
            o.writeString(s.bot.getName());
            new PartyOperationHandler().handlePacket(Bot.in(o), lc);

            assertNotNull(s.bot.getParty(), "the bot joined");
            assertEquals(lead.getId(), s.bot.getParty().getLeaderId());
            assertNotEquals(s.bot.getId(), s.bot.getParty().getLeaderId());
            assertEquals(2, s.bot.getParty().getMembers().size());
        }
    }

    /** The bot at Cloto with the real 9020001.js: question, coupons (too many are dropped), pass, then the pass at the leader's feet. */
    @Test
    void stageOneThroughTheRealClotoScript() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1, new Point(592, 106), new Point(0, 0), Job.FIGHTER, 30)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            s.bot.setMapTransitionComplete();
            Character lead = s.player(7, new Point(420, 106));
            s.self.leader = lead;

            Map<Integer, Integer> grid = new HashMap<>();
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.gridCheck(Mockito.any())).thenAnswer(i -> grid.getOrDefault(i.<Character>getArgument(0).getId(), -1));
            Mockito.doAnswer(i -> grid.put(i.<Character>getArgument(0).getId(), i.<Integer>getArgument(1))).when(eim).gridInsert(Mockito.any(), Mockito.anyInt());
            Mockito.when(eim.getPlayerCount()).thenReturn(3);
            Mockito.doReturn(eim).when(s.bot).getEventInstance();

            assertTrue(s.run(20_000, () -> grid.containsKey(s.bot.getId())), "he asks Cloto for his question " + s.tickErrors);
            int q = grid.get(s.bot.getId());
            assertTrue(q >= 1 && q <= BotKpq.script().answers().length, "question " + q);
            int need = BotKpq.script().answers()[q - 1];

            s.bot.getInventory(InventoryType.ETC).addItem(new Item(BotKpq.COUPON, (short) 0, (short) (need + 3)));
            assertTrue(s.run(20_000, () -> s.bot.getItemQuantity(BotKpq.PASS, false) == 1), "the pass " + s.tickErrors
                    + " coupons " + s.bot.getItemQuantity(BotKpq.COUPON, false) + " grid " + grid);
            assertEquals(0, s.bot.getItemQuantity(BotKpq.COUPON, false));
            assertEquals(0, (int) grid.get(s.bot.getId()));
            assertEquals(3, onFloor(s, BotKpq.COUPON), "the extra coupons lie on the floor");

            assertTrue(s.run(30_000, () -> s.bot.getItemQuantity(BotKpq.PASS, false) == 0), "the pass goes down " + s.tickErrors);
            MapItem pass = floor(s, BotKpq.PASS);
            assertNotNull(pass);
            assertTrue(Math.abs(pass.getPosition().x - lead.getPosition().x) <= 30, "at the leader's feet: " + pass.getPosition() + " vs " + lead.getPosition());
            assertEquals(3, onFloor(s, BotKpq.COUPON), "he did not pick his own coupons up again");
        }
    }

    @Test
    void stageFiveBotDropsItsPassesAtTheLeader() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1 + 4, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 30)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            s.bot.setMapTransitionComplete();
            Point ground = new Point(s.map.getPortal("st00").getPosition());
            s.bot.setPosition(ground);
            Character lead = s.player(7, new Point(ground.x + 100, ground.y));
            s.self.leader = lead;
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.doReturn(eim).when(s.bot).getEventInstance();
            s.bot.getInventory(InventoryType.ETC).addItem(new Item(BotKpq.PASS, (short) 0, (short) 2));
            assertTrue(s.run(30_000, () -> s.bot.getItemQuantity(BotKpq.PASS, false) == 0), "the passes go down " + s.tickErrors + " bot " + s.bot.getPosition() + " lead " + lead.getPosition() + " plat " + BotNav.of(s.map).platformAt(s.bot.getPosition()) + "/" + BotNav.of(s.map).platformAt(lead.getPosition()) + " body " + (s.self.body != null));
            assertEquals(2, onFloor(s, BotKpq.PASS));
            assertTrue(Math.abs(floor(s, BotKpq.PASS).getPosition().x - lead.getPosition().x) <= 30);
        }
    }

    private static int onFloor(BotSim s, int itemId) {
        int n = 0;
        for (MapObject o : s.map.getMapObjects()) {
            if (o.getType() == MapObjectType.ITEM && o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == itemId) {
                n += it.getItem().getQuantity();
            }
        }
        return n;
    }

    private static MapItem floor(BotSim s, int itemId) {
        for (MapObject o : s.map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == itemId) {
                return it;
            }
        }
        return null;
    }
}
