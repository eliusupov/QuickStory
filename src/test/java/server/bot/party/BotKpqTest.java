package server.bot.party;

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
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.move.BotNav;
import server.life.MonsterDropEntry;
import server.life.MonsterInformationProvider;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    void newFamiliesSpellTheirBranchsFirstJob() {
        assertEquals("J > pq warrior 25", BotKpq.phrase(1110, 25), "Dawn Warrior");
        assertEquals("J > pq mage 25", BotKpq.phrase(1211, 25), "Blaze Wizard");
        assertEquals("J > pq archer 25", BotKpq.phrase(1300, 25), "Wind Archer");
        assertEquals("J > pq thief 25", BotKpq.phrase(1412, 25), "Night Walker");
        assertEquals("J > pq pirate 25", BotKpq.phrase(1510, 25), "Thunder Breaker");
        assertEquals("J > pq warrior 25", BotKpq.phrase(2112, 25), "Aran");
        assertEquals("J > pq mage 25", BotKpq.phrase(2218, 25), "Evan");
        assertNull(BotKpq.phrase(1000, 22));
        assertNull(BotKpq.phrase(2001, 22));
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
        assertNotNull(said);
    }

    @Test
    void lobbyBotsStandOnGroundAtLeastAClickApart() throws Exception {
        try (BotSim s = new BotSim(103000000, new Point(0, 0), new Point(0, 0))) {
            BotNav nav = BotNav.of(s.map);
            List<BotKpq.Lobby> lobbies = new java.util.ArrayList<>();
            for (int i = 0; i < 24; i++) {
                lobbies.add(new BotKpq.Lobby(1000 + i));
            }
            Random rnd = new Random(5);
            for (long now = 0; now < 600_000; now += 5_000) {
                for (BotKpq.Lobby l : lobbies) {
                    l.spot(s.map);
                    l.idle(s.map, now, rnd);
                }
            }
            List<Point> at = lobbies.stream().map(l -> l.spot(s.map)).toList();
            for (int i = 0; i < at.size(); i++) {
                Point p = at.get(i);
                assertNotNull(p);
                assertEquals(p, nav.groundNear(p.x, p.y, 10), "on ground " + p);
                for (int j = i + 1; j < at.size(); j++) {
                    assertTrue(p.distance(at.get(j)) >= 40, p + " vs " + at.get(j));
                }
            }
            lobbies.forEach(BotKpq.Lobby::leave);
        }
    }

    @Test
    void lobbyJoinIsRareAndOnlyForTheLevelRange() {
        Character in = chatter(1, 103000000, 24, Job.THIEF);
        Character out = chatter(1, 103000000, 15, Job.THIEF);
        Mockito.when(in.getId()).thenReturn(910);
        Mockito.when(out.getId()).thenReturn(911);
        Mockito.when(in.getInventory(Mockito.any())).thenReturn(new client.inventory.Inventory(in, client.inventory.InventoryType.EQUIPPED, (byte) 24));
        Mockito.when(in.getTotalDex()).thenReturn(60); // a thief who hits Ligators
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
        assertTrue(joined > 0 && joined < 400, "joined " + joined);
    }

    @Test
    void botAcceptsARealPlayersInviteAndNeverLeads() throws Exception {
        for (Job job : new Job[]{Job.THIEF, Job.THUNDERBREAKER1, Job.NIGHTWALKER1, Job.BLAZEWIZARD1, Job.ARAN1, Job.EVAN2}) {
            acceptsInvite(job);
        }
    }

    private void acceptsInvite(Job job) throws Exception {
        try (BotSim s = new BotSim(true, 103000000, new Point(0, 0), new Point(0, 0), job, 24)) {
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
            new PartyOperationHandler().handlePacket(BotPackets.in(o), lc);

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
            Character lead = leader(s, new Point(420, 106));

            Map<Integer, Integer> grid = new HashMap<>();
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.gridCheck(Mockito.any())).thenAnswer(i -> grid.getOrDefault(i.<Character>getArgument(0).getId(), -1));
            Mockito.doAnswer(i -> grid.put(i.<Character>getArgument(0).getId(), i.<Integer>getArgument(1))).when(eim).gridInsert(Mockito.any(), Mockito.anyInt());
            Mockito.when(eim.getPlayerCount()).thenReturn(2); // the leader and him: his pass is the whole count, so it goes down
            s.bot.setEventInstance(eim);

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
            Character lead = leader(s, new Point(ground.x + 100, ground.y));
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            s.bot.setEventInstance(eim);
            s.bot.getInventory(InventoryType.ETC).addItem(new Item(BotKpq.PASS, (short) 0, (short) BotKpq.script().passes())); // the full count: passes go down together, not one by one
            assertTrue(s.run(30_000, () -> s.bot.getItemQuantity(BotKpq.PASS, false) == 0), "the passes go down " + s.tickErrors + " bot " + s.bot.getPosition() + " lead " + lead.getPosition() + " plat " + BotNav.of(s.map).platformAt(s.bot.getPosition()) + "/" + BotNav.of(s.map).platformAt(lead.getPosition()) + " body " + (s.self.body != null));
            assertEquals(BotKpq.script().passes(), onFloor(s, BotKpq.PASS));
            assertTrue(Math.abs(floor(s, BotKpq.PASS).getPosition().x - lead.getPosition().x) <= 30);
        }
    }

    /** The drop rows the database is seeded with (152-drop-data.sql) for these mobs, put where the real drop path reads them. */
    @SuppressWarnings("unchecked")
    static void realDrops(int... mobIds) throws Exception {
        String sql = Files.readString(Path.of("src", "main", "resources", "db", "data", "152-drop-data.sql"));
        Matcher m = Pattern.compile("\\((\\d+), (\\d+), (\\d+), (\\d+), (\\d+), (\\d+)\\)").matcher(sql);
        Map<Integer, List<MonsterDropEntry>> cache = (Map<Integer, List<MonsterDropEntry>>) field(MonsterInformationProvider.getInstance(), "drops");
        String later = Files.readString(Path.of("src", "main", "resources", "db", "data", "188-kpq-ligator-coupon-always.sql"));
        Matcher up = Pattern.compile("SET chance = (\\d+) WHERE dropperid = (\\d+) AND itemid = (\\d+)").matcher(later);
        Map<String, Integer> rechanced = new HashMap<>(); // the changeSets after the seed that set a row's chance
        while (up.find()) {
            rechanced.put(up.group(2) + "/" + up.group(3), Integer.parseInt(up.group(1)));
        }
        for (int id : mobIds) {
            cache.put(id, new LinkedList<>());
        }
        while (m.find()) {
            int dropper = Integer.parseInt(m.group(1));
            if (cache.containsKey(dropper) && java.util.Arrays.stream(mobIds).anyMatch(i -> i == dropper)) {
                cache.get(dropper).add(new MonsterDropEntry(Integer.parseInt(m.group(2)), rechanced.getOrDefault(m.group(1) + "/" + m.group(2), Integer.parseInt(m.group(6))), Integer.parseInt(m.group(3)),
                        Integer.parseInt(m.group(4)), Short.parseShort(m.group(5))));
            }
        }
    }

    static Object field(Object o, String name) throws Exception {
        for (Class<?> c = o.getClass(); ; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                if (c.getSuperclass() == null) {
                    throw e;
                }
            }
        }
    }

    /** Hunts the real stage's Ligators; the coupons come only from their real drop rows; he hands Cloto exactly what his question asks. */
    @Test
    void stageOneHuntsTheCouponsFromTheLigators() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1, new Point(21, -875), new Point(0, 0), Job.FIGHTER, 70)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            s.bot.setMapTransitionComplete();
            Character lead = leader(s, new Point(97, -864));
            online(s.bot);
            realDrops(9300001);
            s.live(5).live.fakeDrops = false;
            for (int[] n : s.natives) {
                if (n[0] == 9300001 && n[1] > -200 && n[1] < 460 && n[2] < -600 && n[2] > -1100) {
                    s.mob(n[0], n[1], n[2]);
                }
            }
            int q = 7;
            int need = BotKpq.script().answers()[q - 1];
            Map<Integer, Integer> grid = new HashMap<>();
            grid.put(s.bot.getId(), q);
            s.bot.setEventInstance(event(lead, grid, List.of(s.bot)));

            int[] most = {0};
            assertTrue(s.run(400_000, () -> {
                most[0] = Math.max(most[0], s.bot.getItemQuantity(BotKpq.COUPON, false));
                return s.bot.getItemQuantity(BotKpq.PASS, false) == 1;
            }), "the pass " + s.tickErrors + " kills " + s.live.kills + " coupons " + s.bot.getItemQuantity(BotKpq.COUPON, false) + " at " + s.bot.getPosition());
            assertEquals(need, most[0], "he never held more than his question asks");
            assertEquals(0, s.bot.getItemQuantity(BotKpq.COUPON, false));
            assertTrue(s.live.kills >= need, "kills " + s.live.kills);
        }
    }

    /** Every Ligator killed by a party member drops its coupon (its real row after changeSet 188: chance 1000000 of 1000000, the server's etc drop rate only doubles it). */
    @Test
    void ligatorKillsDropCouponsByTheRealRow() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1, new Point(21, -875), new Point(0, 0), Job.FIGHTER, 70)) {
            realDrops(9300001);
            online(s.bot);
            partyEvent(s);
            int kills = 400, coupons = 0;
            for (int i = 0; i < kills; i++) {
                server.life.Monster m = server.life.LifeFactory.getMonster(9300001);
                s.map.spawnMonsterOnGroundBelow(m, new Point(21, -875));
                s.map.damageMonster(s.bot, m, m.getHp());
                coupons += onFloor(s, BotKpq.COUPON);
                for (MapObject o : new java.util.ArrayList<>(s.map.getMapObjects())) {
                    if (o instanceof MapItem it) {
                        s.map.removeMapObject(it);
                    }
                }
            }
            assertEquals(kills, coupons, "one coupon a kill");
        }
    }

    /** Loot is taken like the client takes it: only once the drop lies in the pick-up box at his feet, never from where he stands (the coupon hunt of stage 1). */
    @Test
    void lootIsPickedUpOnlyInsideThePickupBox() throws Exception {
        try (BotSim s = new BotSim(false, STAGE1, new Point(100, -341), new Point(100, -341), Job.WARRIOR, 24)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            s.bot.setMapTransitionComplete();
            Character lead = leader(s, new Point(100, -341));
            Map<Integer, Integer> grid = new HashMap<>(Map.of(s.bot.getId(), 7));
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.gridCheck(Mockito.any())).thenAnswer(i -> grid.getOrDefault(i.<Character>getArgument(0).getId(), -1));
            s.bot.setEventInstance(eim);
            s.map.spawnItemDrop(server.life.LifeFactory.getMonster(9300001), lead, new Item(BotKpq.COUPON, (short) 0, (short) 1), new Point(-20, -341), (byte) 0, false);
            MapItem it = floor(s, BotKpq.COUPON);
            int[] at = {Integer.MAX_VALUE};
            assertTrue(s.run(20_000, () -> {
                at[0] = s.bot.getPosition().x;
                return it.isPickedUp();
            }), "he walks to it and takes it: bot " + s.bot.getPosition() + " drop " + it.getPosition() + " " + s.tickErrors);
            assertTrue(Math.abs(at[0] - it.getPosition().x) <= 25, "taken at " + at[0] + " for a drop at " + it.getPosition().x);
        }
    }

    /** The real player who leads: a character whose client answers getPlayer, as the map's drop packets ask it. */
    private static Character leader(BotSim s, Point at) throws Exception {
        Character lead = lead(s, at);
        s.self.lead(lead);
        return lead;
    }

    /** The real player who leads, on the bots' channel; a real client, not a Mockito one: every bot asks it every tick and a mock walks the stack on each call. */
    static Character lead(BotSim s, Point at) throws Exception {
        Character lead = s.player(7, at);
        Client c = new Client(Client.Type.CHANNEL, -1, "sim", null, 0, 1) {
            @Override
            public void sendPacket(net.packet.Packet p) {
            }
        };
        c.setAccID(0);
        c.setPlayer(lead);
        BotSim.setField(lead, "client", c);
        return lead;
    }

    /** The stage's event instance, a real one (a Mockito mock walks the stack on each call, and every bot asks it every tick): grid is its grid of answers, lead its leader. */
    static EventInstanceManager event(Character lead, Map<Integer, Integer> grid, List<Character> members) throws Exception {
        EventInstanceManager eim = new EventInstanceManager(Mockito.mock(scripting.event.EventManager.class, Mockito.RETURNS_DEEP_STUBS), "KerningPQ");
        BotSim.setField(eim, "playerGrid", grid);
        @SuppressWarnings("unchecked")
        Map<Integer, Character> chars = (Map<Integer, Character>) field(eim, "chars");
        chars.put(lead.getId(), lead);
        for (Character c : members) {
            chars.put(c.getId(), c);
        }
        eim.setLeader(lead);
        return eim;
    }

    /** The bot is logged in the world like in the game (the loot rolls only for players who are). */
    static void online(Character c) throws Exception {
        ((java.util.concurrent.atomic.AtomicBoolean) field(c, "awayFromWorld")).set(false);
    }

    /** Each stage 5 mob drops its pass (rows with chance 999999) when a party member kills it. */
    @Test
    void stageFiveMobsDropThePass() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1 + 4, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 70)) {
            realDrops(9300000, 9300002, 9300003);
            online(s.bot);
            partyEvent(s);
            for (int id : new int[]{9300000, 9300002, 9300003}) {
                server.life.Monster m = server.life.LifeFactory.getMonster(id);
                s.map.spawnMonsterOnGroundBelow(m, s.map.getPortal("st00").getPosition());
                s.map.damageMonster(s.bot, m, m.getHp());
                assertEquals(1, onFloor(s, BotKpq.PASS), "mob " + id + " alive " + m.isAlive());
                for (MapObject o : new java.util.ArrayList<>(s.map.getMapObjects())) {
                    if (o instanceof MapItem it) {
                        s.map.removeMapObject(it);
                    }
                }
            }
        }
    }

    private static EventInstanceManager partyEvent(BotSim s) {
        EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
        Mockito.when(eim.getMapInstance(Mockito.anyInt())).thenAnswer(i -> s.mapOf(i.<Integer>getArgument(0)));
        Mockito.when(eim.giveEventReward(Mockito.any())).thenReturn(true);
        s.bot.setEventInstance(eim);
        return eim;
    }

    private static int dropped(BotSim s, int itemId) {
        int n = 0;
        for (MapObject o : s.map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == itemId && it.isPlayerDrop()) {
                n += it.getItem().getQuantity();
            }
        }
        return n;
    }

    /** The Jr. Neckis, the Curse Eyes and the King Slime drop the passes by their real rows and he loots them all (the hand-over is stageFiveBotDropsItsPassesAtTheLeader). */
    @Test
    void stageFiveHuntsTheBossesForThePasses() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1 + 4, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            s.bot.setMapTransitionComplete();
            Point ground = new Point(s.map.getPortal("st00").getPosition());
            s.bot.setPosition(ground);
            Character lead = leader(s, new Point(ground.x + 100, ground.y));
            partyEvent(s);
            online(s.bot);
            realDrops(9300000, 9300002, 9300003);
            s.live(5).live.fakeDrops = false;
            s.live.respawn = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            int need = BotKpq.script().passes();
            assertEquals(need, s.natives.size(), "one pass per mob of the stage");
            assertTrue(s.run(600_000, () -> dropped(s, BotKpq.PASS) + s.bot.getItemQuantity(BotKpq.PASS, false) >= need),
                    "the passes " + s.tickErrors + " kills " + s.live.kills + " floor " + onFloor(s, BotKpq.PASS) + " player-dropped " + dropped(s, BotKpq.PASS) + " pos " + floorAt(s, BotKpq.PASS) + " bot " + s.bot.getPosition());
            assertEquals(need, s.live.kills, "every boss of the stage is dead, one pass each");
        }
    }

    /** Stage 5 cleared: Cloto's real script pays him and warps him to the bonus map. */
    @Test
    void clotoRewardWarpsTheBotToTheBonusStage() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1 + 4, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            s.bot.setMapTransitionComplete();
            Point ground = new Point(s.map.getPortal("st00").getPosition());
            s.bot.setPosition(ground);
            Character lead = leader(s, new Point(ground.x + 100, ground.y));
            EventInstanceManager eim = partyEvent(s);
            Mockito.when(eim.getProperty("5stageclear")).thenReturn("true");
            assertTrue(s.run(120_000, () -> s.bot.getMapId() == BotKpq.script().bonusMap()), "Cloto warps him " + s.tickErrors + " at " + s.bot.getMapId() + " " + s.bot.getPosition());
            java.util.Set<Integer> pool = java.util.Arrays.stream(server.partyquest.KerningPqRewardTestAccess.pool()).boxed().collect(java.util.stream.Collectors.toSet());
            assertTrue(pool.stream().anyMatch(id -> s.bot.getItemQuantity(id, false) > 0 || s.bot.getInventory(InventoryType.EQUIP).findById(id) != null), "Cloto's prize from the pool");
        }
    }

    /** The bonus map: he kills what is there, loots what the real rows drop, and leaves when the leader does. */
    @Test
    void bonusStageBotHuntsAndLeavesWithTheLeader() throws Exception {
        int bonus = BotKpq.script().bonusMap(), exit = 103000890;
        try (BotSim s = new BotSim(true, bonus, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            s.bot.setMapTransitionComplete();
            Point ground = new Point(s.map.getPortal("st00").getPosition());
            s.bot.setPosition(ground);
            Character lead = leader(s, new Point(ground.x + 100, ground.y));
            EventInstanceManager eim = partyEvent(s);
            Mockito.when(eim.getProperty("5stageclear")).thenReturn("true");
            online(s.bot);
            realDrops(2110200, 1110100);
            s.live(5).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            long before = s.bot.getMeso();
            assertTrue(s.run(600_000, () -> s.live.kills >= 5 && s.bot.getMeso() > before), "kills " + s.live.kills + " " + s.tickErrors);
            s.warp(lead, s.mapOf(exit), new Point(0, 0));
            assertTrue(s.run(60_000, () -> s.bot.getMapId() == exit), "he follows the leader out " + s.tickErrors + " at " + s.bot.getMapId());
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

    private static String floorAt(BotSim s, int itemId) {
        StringBuilder b = new StringBuilder();
        for (MapObject o : s.map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == itemId) {
                b.append(it.getPosition());
            }
        }
        return b.toString();
    }

    private static MapItem floor(BotSim s, int itemId) {
        for (MapObject o : s.map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == itemId) {
                return it;
            }
        }
        return null;
    }

    @Test
    void aLobbyUnderThreeQuartersAlwaysTakesAFitBot() {
        Random never = new Random(1) {
            @Override
            public int nextInt(int bound) {
                return bound - 1; // the lobby chance never hits
            }
        };
        assertTrue(BotKpq.comes(0, 12, 0, never), "an empty lobby fills");
        assertTrue(BotKpq.comes(8, 12, 0, never), "under 9 of 12 every fit bot comes");
        assertTrue(!BotKpq.comes(9, 12, 0, never), "above it only the lobby chance");
        assertTrue(BotKpq.comes(9, 12, 100, never));
    }
}
