package server.bot.party;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotSim;
import server.bot.move.BotNav;

import client.Character;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.maps.MapItem;
import server.maps.MapObject;

import java.awt.Point;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kerning PQ stage 1 from the start: the leader (a real player) and three low-level bots enter at the stage's spawn; every bot asks Cloto, hunts its coupons from the real Ligators, gets its pass and hands it to the leader. */
@Tag("sim")
class BotKpqRunSimTest {
    private static final int STAGE1 = 103000800;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    /** Every class walks from the stage spawn onto every platform with a Ligator spawn. */
    @Test
    void everyClassReachesEveryLigatorPlatform() throws Exception {
        Point spawn;
        try (BotSim probe = new BotSim(STAGE1, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        List<String> fails = new java.util.ArrayList<>();
        for (Job job : new Job[]{Job.WARRIOR, Job.MAGICIAN, Job.BOWMAN, Job.THIEF, Job.PIRATE}) for (String tick : new String[]{"16", "60", "16-216"}) {
            try (BotSim s = new BotSim(false, STAGE1, spawn, spawn, job, 23)) {
                java.util.Random rnd = new java.util.Random(job.getId());
                s.steps = tick.equals("16-216") ? () -> 16 + rnd.nextInt(201) : () -> Integer.parseInt(tick); // the live server's ticks come 18-600 ms apart
                BotNav nav = BotNav.of(s.map);
                java.util.TreeSet<Integer> plats = new java.util.TreeSet<>();
                for (int[] n : s.natives) {
                    plats.add(nav.platformAt(new Point(n[1], n[2])));
                }
                s.run(3000, () -> false); // he lands from the portal
                int start = s.platform();
                for (int p : plats) {
                    if (p != start && !nav.bfs(start).containsKey(p)) {
                        fails.add(job + " tick " + tick + " no route from " + start + " to " + nav.plats.get(p));
                        continue;
                    }
                    s.self.farmSpot = nav.plats.get(p).centre();
                    if (!s.run(60_000, () -> s.platform() == p)) {
                        fails.add(job + " tick " + tick + " walked but never reached " + nav.plats.get(p) + ", at " + s.bot.getPosition() + " climbing " + s.self.body.phys.climbing() + " ground " + s.self.body.phys.onGround() + " mode " + s.self.mode() + " plan " + s.self.move.route.plan);
                    }
                }
            }
        }
        assertTrue(fails.isEmpty(), String.join("\n", fails));
    }

    /** Live-like stage 1: every class hunts the real Ligators, which touch and knock back, at the live server's uneven ticks. A knockback off his platform is climbed back. */
    @Test
    void botsHoldTheirPlatformsUnderLigatorHits() throws Exception {
        Point spawn;
        try (BotSim probe = new BotSim(STAGE1, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        List<String> fails = new java.util.ArrayList<>();
        int[] knockOffs = {0};
        for (String tick : new String[]{"60", "16-216"}) {
            try (BotSim s = new BotSim(false, STAGE1, spawn, spawn, Job.WARRIOR, 23)) {
                java.util.Random rnd = new java.util.Random(7);
                s.steps = tick.equals("16-216") ? () -> 16 + rnd.nextInt(201) : () -> Integer.parseInt(tick);
                Server srv = Server.getInstance();
                Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
                Character lead = s.player(7, new Point(spawn));
                Mockito.when(lead.getClient().getPlayer()).thenReturn(lead);
                List<Bot> bots = List.of(s.self, s.addBot(54, "SimMage", new Point(spawn), Job.MAGICIAN, 23), s.addBot(55, "SimBowman", new Point(spawn), Job.BOWMAN, 23),
                        s.addBot(56, "SimThief", new Point(spawn), Job.THIEF, 23), s.addBot(57, "SimPirate", new Point(spawn), Job.PIRATE, 23));
                EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
                Mockito.when(eim.gridCheck(Mockito.any())).thenReturn(0); // passes made: they hunt the whole run and leave the coupons (a coupon run is no knock-off)
                Mockito.when(eim.getPlayerCount()).thenReturn(6);
                Mockito.when(eim.isEventLeader(Mockito.any())).thenAnswer(i -> i.getArgument(0) == lead);
                for (Bot b : bots) {
                    b.leader = lead;
                    b.bot.setMapTransitionComplete();
                    BotKpqTest.online(b.bot);
                    b.bot.setEventInstance(eim);
                    liveGear(b.bot);
                }
                BotKpqTest.realDrops(9300001);
                s.live(11).live.fakeDrops = false;
                for (int[] n : s.natives) {
                    s.mob(n[0], n[1], n[2]);
                }
                Map<Bot, long[]> st = new HashMap<>(); // taken at last tick, hit time, knocked-off time, knock-offs, longest away ms, on-home ms, hunting ms
                for (Bot b : bots) {
                    st.put(b, new long[7]);
                }
                long[] last = {BotClock.now()};
                s.run(4 * 60_000, () -> {
                    long now = BotClock.now(), dt = now - last[0];
                    last[0] = now;
                    BotNav nav = BotNav.of(s.map);
                    for (Bot b : bots) {
                        long[] v = st.get(b);
                        if (b.stats.taken > v[0]) {
                            v[0] = b.stats.taken;
                            v[1] = now;
                        }
                        int home = b.kpq.home, here = b.body == null || !b.body.phys.onGround() ? -2 : nav.platformAt(b.bot.getPosition());
                        if (home < 0 || here == -2) {
                            continue;
                        }
                        v[6] += dt;
                        if (here == home) {
                            v[5] += dt;
                            if (v[2] > 0) {
                                v[4] = Math.max(v[4], now - v[2]);
                                v[2] = 0;
                            }
                        } else if (v[2] == 0 && now - v[1] < 1500) { // off his platform right after a hit: knocked off
                            v[2] = now;
                            v[3]++;
                        }
                    }
                    return false;
                });
                for (Bot b : bots) {
                    long[] v = st.get(b);
                    long away = v[2] > 0 ? Math.max(v[4], BotClock.now() - v[2]) : v[4];
                    String line = tick + " " + b.bot.getName() + ": knocked off " + v[3] + ", longest back " + away / 1000 + " s, on his platform " + (v[6] == 0 ? 0 : v[5] * 100 / v[6]) + "%, hp " + b.bot.getHp() + "/" + b.bot.getCurrentMaxHp() + " taken " + b.stats.taken + ", pots " + b.stats.hpPots + ", dead " + (b.hurt.deadAt > 0);
                    knockOffs[0] += (int) v[3];
                    System.out.println("KPQ hold: " + line);
                    if (away > 60_000 || b.hurt.deadAt > 0) { // the knock-off loops seen live ran 150-220 s
                        fails.add(line);
                    }
                }
            }
        }
        assertTrue(fails.isEmpty(), String.join("\n", fails));
    }

    static final long LEAD_KILL_MS = 5_100; // the owner live (bot_event FARM, stage 1 of chars 2479/3032/1083): 41 coupons looted at 20% a kill, 55 of the kills the bots', 765 s

    @Test
    void threeBotsBringTheirPassesFromTheSpawn() throws Exception {
        Point spawn;
        try (BotSim probe = new BotSim(STAGE1, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        try (BotSim s = new BotSim(false, STAGE1, spawn, spawn, Job.BOWMAN, 23)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            Character lead = s.player(7, new Point(spawn));
            Mockito.when(lead.getClient().getPlayer()).thenReturn(lead);
            Bot b2 = s.addBot(54, "SimMage", new Point(spawn), Job.MAGICIAN, 22);
            Bot b3 = s.addBot(55, "SimWarrior", new Point(spawn), Job.WARRIOR, 24);
            List<Bot> bots = List.of(s.self, b2, b3);

            Map<Integer, Integer> grid = new HashMap<>();
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.gridCheck(Mockito.any())).thenAnswer(i -> grid.getOrDefault(i.<Character>getArgument(0).getId(), -1));
            int[] answers = BotKpq.script().answers();
            java.util.Random qr = new java.util.Random(3);
            int[] pinned;
            do { // Cloto's draw, pinned to what the live runs looted: 41-42 coupons for three questions
                pinned = qr.ints(3, 1, answers.length + 1).toArray();
            } while (Math.abs(answers[pinned[0] - 1] + answers[pinned[1] - 1] + answers[pinned[2] - 1] - 40) > 2
                    || java.util.Arrays.stream(pinned).anyMatch(q -> answers[q - 1] > 20)); // no one question bigger than half of it
            java.util.Iterator<Integer> draws = java.util.Arrays.stream(pinned).iterator();
            Mockito.doAnswer(i -> grid.put(i.<Character>getArgument(0).getId(), i.<Integer>getArgument(1) > 0 && !grid.containsKey(i.<Character>getArgument(0).getId()) ? draws.next() : i.<Integer>getArgument(1)))
                    .when(eim).gridInsert(Mockito.any(), Mockito.anyInt());
            Mockito.when(eim.getPlayerCount()).thenReturn(4);
            Mockito.when(eim.isEventLeader(Mockito.any())).thenAnswer(i -> i.getArgument(0) == lead);
            for (Bot b : bots) {
                b.leader = lead;
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim); // a real character, no spy: a Mockito spy of Character slows every Character call of the sim
                liveGear(b.bot);
            }
            net.server.world.Party party = new net.server.world.Party(1, new net.server.world.PartyCharacter(lead));
            party.addMember(new net.server.world.PartyCharacter(lead));
            lead.setParty(party);
            lead.setLevel(200); // his kills' exp must not level him: the sim player has no guild record to update
            for (Bot b : bots) {
                party.addMember(new net.server.world.PartyCharacter(b.bot));
                b.bot.setParty(party);
            }
            java.util.Random rnd = new java.util.Random(11);
            s.steps = () -> 16 + rnd.nextInt(201); // the live server's ticks come 18-600 ms apart
            BotKpqTest.realDrops(9300001);
            s.live(11).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }

            List<BotEvents.Row> rows = new java.util.ArrayList<>();
            BotEvents.capture(rows::addAll);
            long start = BotClock.now();
            boolean done;
            try {
                long[] leadKill = {BotClock.now() + LEAD_KILL_MS};
                done = s.run(15 * 60_000, () -> {
                    if (BotClock.now() >= leadKill[0]) { // the owner hunts too: a Ligator of his, its drops his and his party's
                        leadKill[0] += LEAD_KILL_MS;
                        s.map.getAllMonsters().stream().filter(m -> m.isAlive()).skip(rnd.nextInt(5)).findFirst()
                                .ifPresent(m -> s.map.damageMonster(lead, m, m.getHp()));
                    }
                    return passesAtLeader(s, lead) == bots.size();
                });
            } finally {
                BotEvents.flush();
                BotEvents.capture(null);
            }
            long navFails = rows.stream().filter(r -> r.kind() == BotEvents.Kind.NAV_FAIL.ordinal()).count();
            long stucks = rows.stream().filter(r -> r.kind() == BotEvents.Kind.STUCK.ordinal()).count();
            StringBuilder why = new StringBuilder();
            for (Bot b : bots) {
                why.append("\n ").append(b.bot.getName()).append(" lv").append(b.bot.getLevel()).append(" grid ").append(grid.get(b.bot.getId()))
                        .append(" coupons ").append(b.bot.getItemQuantity(BotKpq.COUPON, false)).append(" pass ").append(b.bot.getItemQuantity(BotKpq.PASS, false))
                        .append(" hp ").append(b.bot.getHp()).append('/').append(b.bot.getCurrentMaxHp()).append(" at ").append(b.bot.getPosition())
                        .append(" plat ").append(BotNav.of(s.map).platformAt(b.bot.getPosition())).append(" mode ").append(b.mode())
                        .append(" noWay ").append(b.move.noWay).append(" dealt/min ").append(b.stats.dealt * 60_000 / Math.max(1, BotClock.now() - start)).append(" taken/min ").append(b.stats.taken * 60_000 / Math.max(1, BotClock.now() - start));
            }
            System.out.println("KPQ run: " + (BotClock.now() - start) / 1000 + " s sim, done " + done + ", kills " + s.live.kills + ", nav fails " + navFails + ", stuck " + stucks + why);
            assertTrue(done, "passes at the leader " + passesAtLeader(s, lead) + " " + s.tickErrors + why);
            for (Bot b : bots) {
                assertEquals(0, (int) grid.get(b.bot.getId()), b.bot.getName() + " answered Cloto");
            }
            Map<String, Long> spots = new HashMap<>(); // a loop: the same bot stuck again and again at one spot
            rows.stream().filter(r -> r.kind() == BotEvents.Kind.STUCK.ordinal()).forEach(r -> spots.merge(r.charId() + "@" + r.a() / 40 + "," + r.b() / 40, 1L, Long::sum));
            long worst = spots.values().stream().mapToLong(Long::longValue).max().orElse(0);
            long minutes = (BotClock.now() - start) / 60_000 + 1; // a 5 s target drop now and then on his platform is play, one spot every few seconds is a loop
            assertTrue(navFails <= 3 && worst <= minutes, "nav fails " + navFails + ", most STUCK at one spot " + worst + " " + spots);
        }
    }

    /** Stage 5 from its spawn: the three bots kill the real Jr. Neckis, Curse Eyes and King Slime and bring every pass they drop to the leader. */
    @Test
    void threeBotsBringTheStageFivePasses() throws Exception {
        int stage5 = STAGE1 + 4;
        Point spawn;
        try (BotSim probe = new BotSim(stage5, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        try (BotSim s = new BotSim(false, stage5, spawn, spawn, Job.BOWMAN, 23)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            Character lead = s.player(7, new Point(spawn)); // he waits at the stage spawn by Cloto
            Mockito.when(lead.getClient().getPlayer()).thenReturn(lead);
            List<Bot> bots = List.of(s.self, s.addBot(54, "SimMage", new Point(spawn), Job.MAGICIAN, 22), s.addBot(55, "SimWarrior", new Point(spawn), Job.WARRIOR, 24));
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1); // the stage's in-map portals go through the real changeMap: it asks the channel's player storage
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            net.server.PlayerStorage storage = Mockito.mock(net.server.PlayerStorage.class);
            Mockito.when(ch.getPlayerStorage()).thenReturn(storage);
            Mockito.when(storage.getCharacterById(Mockito.anyInt())).thenAnswer(i -> bots.stream().map(b -> b.bot).filter(c -> c.getId() == i.<Integer>getArgument(0)).findFirst().orElse(null));
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.getMapInstance(Mockito.anyInt())).thenAnswer(i -> s.mapOf(i.<Integer>getArgument(0)));
            for (Bot b : bots) {
                b.leader = lead;
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim); // a real character, no spy: a Mockito spy of Character slows every Character call of the sim
            }
            BotKpqTest.realDrops(9300000, 9300002, 9300003);
            s.live(11).live.fakeDrops = false;
            s.live.respawn = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            int need = BotKpq.script().passes();
            long start = BotClock.now();
            // the spawn ledge has no way back up: the bots bring every pass as near as they get and wait; then he steps over to Cloto's side
            boolean waiting = s.run(20 * 60_000, () -> bots.stream().mapToInt(b -> b.bot.getItemQuantity(BotKpq.PASS, false)).sum() >= need
                    && bots.stream().allMatch(b -> b.bot.getItemQuantity(BotKpq.PASS, false) == 0 || b.bot.getPosition().distance(lead.getPosition()) < 450 && b.body != null && b.body.phys.onGround()));
            System.out.println("KPQ stage 5 waiting by the ledge: " + waiting + " after " + (BotClock.now() - start) / 1000 + " s sim");
            if (waiting) {
                lead.setPosition(new Point(200, -2715));
            }
            boolean done = waiting && s.run(60_000, () -> passesAtLeader(s, lead) >= need);
            System.out.println("KPQ stage 5 run: " + (BotClock.now() - start) / 1000 + " s sim, done " + done + ", kills " + s.live.kills + ", at leader " + passesAtLeader(s, lead));
            StringBuilder why = new StringBuilder();
            for (Bot b : bots) {
                why.append("\n ").append(b.bot.getName()).append(" pass ").append(b.bot.getItemQuantity(BotKpq.PASS, false)).append(" at ").append(b.bot.getPosition())
                        .append(" plat ").append(BotNav.of(s.map).platformAt(b.bot.getPosition())).append(" mode ").append(b.mode())
                        .append(" noWay ").append(b.move.noWay).append(" dealt/min ").append(b.stats.dealt * 60_000 / Math.max(1, BotClock.now() - start)).append(" taken/min ").append(b.stats.taken * 60_000 / Math.max(1, BotClock.now() - start));
            }
            for (MapObject o : s.map.getMapObjects()) {
                if (o instanceof MapItem it && !it.isPickedUp()) {
                    why.append("\n item ").append(it.getItemId()).append(" at ").append(it.getPosition()).append(" plat ").append(BotNav.of(s.map).platformAt(it.getPosition()));
                }
            }
            assertTrue(done, "passes at the leader " + passesAtLeader(s, lead) + " of " + need + " kills " + s.live.kills + " lead plat " + BotNav.of(s.map).platformAt(lead.getPosition()) + " " + s.tickErrors + why);
        }
    }

    /** The leader kills a Ligator on the far side of the map: a bot short of coupons leaves the Ligators by him and fetches that coupon. */
    @Test
    void aBotFetchesTheCouponOfTheLeadersKill() throws Exception {
        try (BotSim s = new BotSim(false, STAGE1, new Point(100, -341), new Point(100, -341), Job.WARRIOR, 24)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            Character lead = s.player(7, new Point(-600, -211));
            Mockito.when(lead.getClient().getPlayer()).thenReturn(lead);
            Map<Integer, Integer> grid = new HashMap<>(Map.of(s.bot.getId(), 2)); // 35 coupons: his own Ligators do not fill his count first
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.gridCheck(Mockito.any())).thenAnswer(i -> grid.getOrDefault(i.<Character>getArgument(0).getId(), -1));
            s.self.leader = lead;
            s.bot.setMapTransitionComplete();
            BotKpqTest.online(s.bot);
            BotKpqTest.online(lead);
            s.bot.setEventInstance(eim);
            BotKpqTest.realDrops(9300001);
            s.live(3).live.fakeDrops = false;
            for (int x : new int[]{20, 120, 200}) { // Ligators on his own platform keep him busy
                s.mob(9300001, x, -345);
            }
            MapItem coupon = null;
            for (int i = 0; i < 50 && coupon == null; i++) {
                server.life.Monster m = server.life.LifeFactory.getMonster(9300001);
                s.map.spawnMonsterOnGroundBelow(m, new Point(-600, -211));
                s.map.damageMonster(lead, m, m.getHp());
                for (MapObject o : s.map.getMapObjects()) {
                    if (o instanceof MapItem it && it.getItemId() == BotKpq.COUPON && it.getPosition().x < -300) {
                        coupon = it;
                    }
                }
            }
            MapItem far = coupon;
            assertTrue(far != null, "the leader's kill dropped a coupon");
            assertTrue(s.run(60_000, () -> far.isPickedUp()), "picked up: " + far.isPickedUp() + " bot at " + s.bot.getPosition() + " coupons " + s.bot.getItemQuantity(BotKpq.COUPON, false));
            assertTrue(s.bot.getItemQuantity(BotKpq.COUPON, false) >= 1, "the bot has it");
        }
    }

    /** Gear like a live bot's: the sim's seed buys from every shop, the GM shop too, and its Wizet hat (+999 all stats, +200 defense and avoid) makes the Ligators miss; and potions. */
    static void liveGear(Character c) {
        for (client.inventory.Item it : new java.util.ArrayList<>(c.getInventory(client.inventory.InventoryType.EQUIPPED).list())) {
            if (it.getItemId() == 1002140) {
                c.getInventory(client.inventory.InventoryType.EQUIPPED).removeSlot(it.getPosition());
                c.equipChanged();
            }
        }
        for (int i = 0; i < 20; i++) { // live bots carry stacks of red and blue potions (bots 2035, 2474, 3008: 1,500-2,900 each)
            c.getInventory(client.inventory.InventoryType.USE).addItem(new client.inventory.Item(2000000, (short) 0, (short) 100));
            c.getInventory(client.inventory.InventoryType.USE).addItem(new client.inventory.Item(2000002, (short) 0, (short) 100)); // the shop's best HP potion, what a bot with the mesos buys
            c.getInventory(client.inventory.InventoryType.USE).addItem(new client.inventory.Item(2000003, (short) 0, (short) 100));
        }
    }

    /** The passes the bots dropped within the leader's pick-up reach. */
    private static int passesAtLeader(BotSim s, Character lead) {
        int n = 0;
        for (MapObject o : s.map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == BotKpq.PASS && it.isPlayerDrop()
                    && Math.abs(it.getPosition().x - lead.getPosition().x) <= 30 && Math.abs(it.getPosition().y - lead.getPosition().y) <= 60) {
                n += it.getItem().getQuantity();
            }
        }
        return n;
    }
}
