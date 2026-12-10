package server.bot.party;

import client.Character;
import client.Job;
import client.inventory.Item;
import net.server.Server;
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

import java.awt.Point;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kerning PQ stage 1 among the party: the coupons a player drops, what a finished bot does for the others, what a bot answers when asked. */
@Tag("sim")
class BotKpqHelpSimTest {
    private static final int STAGE1 = 103000800;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static EventInstanceManager grid(Map<Integer, Integer> grid) {
        EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
        Mockito.when(eim.gridCheck(Mockito.any())).thenAnswer(i -> grid.getOrDefault(i.<Character>getArgument(0).getId(), -1));
        Mockito.doAnswer(i -> grid.put(i.<Character>getArgument(0).getId(), i.<Integer>getArgument(1))).when(eim).gridInsert(Mockito.any(), Mockito.anyInt());
        Mockito.when(eim.getPlayerCount()).thenReturn(3);
        return eim;
    }

    private static Character leader(BotSim s, Point at) throws Exception {
        Character lead = s.player(7, at);
        Mockito.when(lead.getClient().getPlayer()).thenReturn(lead);
        s.self.leader = lead;
        return lead;
    }

    private static int held(Bot b) {
        return b.bot.getItemQuantity(BotKpq.COUPON, false);
    }

    /** A coupon the leader dropped on another platform, Ligators near him: he goes and takes it at once, not after the wait a mob's far drop gets. */
    @Test
    void aCouponThePlayerDroppedOnAnotherPlatformIsTaken() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1, new Point(21, -875), new Point(0, 0), Job.FIGHTER, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            s.bot.setMapTransitionComplete();
            Character lead = leader(s, new Point(97, -864));
            BotKpqTest.online(s.bot);
            for (int[] n : s.natives) {
                if (n[0] == 9300001 && n[1] > -200 && n[1] < 460 && n[2] < -600 && n[2] > -1100) {
                    s.mob(n[0], n[1], n[2]);
                }
            }
            Map<Integer, Integer> grid = new HashMap<>(Map.of(s.bot.getId(), 7));
            s.bot.setEventInstance(grid(grid));
            BotNav nav = BotNav.of(s.map);
            int here = nav.platformAt(s.bot.getPosition());
            Point far = null;
            for (int[] n : s.natives) {
                Point p = new Point(n[1], n[2]);
                if (n[1] > -200 && n[1] < 460 && n[2] < -600 && n[2] > -1100 && nav.platformAt(p) >= 0 && nav.platformAt(p) != here && nav.bfs(here).containsKey(nav.platformAt(p))) {
                    far = p;
                    break;
                }
            }
            assertTrue(far != null, "another platform to drop on");
            s.map.spawnItemDrop(lead, lead, new Item(BotKpq.COUPON, (short) 0, (short) 3), far, true, true);
            assertTrue(s.run(40_000, () -> held(s.self) >= 3), "he took the three coupons the player dropped: holds " + held(s.self) + " at " + s.bot.getPosition() + " drop at " + far + " " + s.tickErrors);
        }
    }

    /** One bot has his pass, the other still needs coupons: the finished one gives his spares and keeps killing Ligators for him until the pass is at the leader. */
    @Test
    void aFinishedBotKeepsHuntingAndHandsHisSparesOver() throws Exception {
        Point spawn;
        try (BotSim probe = new BotSim(STAGE1, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        try (BotSim s = new BotSim(false, STAGE1, spawn, spawn, Job.WARRIOR, 40)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            Character lead = s.player(7, new Point(spawn));
            Mockito.when(lead.getClient().getPlayer()).thenReturn(lead);
            Bot done = s.self, needy = s.addBot(54, "SimNeedy", new Point(spawn), Job.WARRIOR, 40);
            int q = 3, need = BotKpq.script().answers()[q - 1];
            Map<Integer, Integer> grid = new HashMap<>(Map.of(done.bot.getId(), 0, needy.bot.getId(), q));
            EventInstanceManager eim = grid(grid);
            Mockito.when(eim.isEventLeader(Mockito.any())).thenAnswer(i -> i.getArgument(0) == lead);
            net.server.world.Party party = new net.server.world.Party(1, new net.server.world.PartyCharacter(lead));
            party.addMember(new net.server.world.PartyCharacter(lead));
            lead.setParty(party);
            lead.setLevel(200);
            for (Bot b : new Bot[]{done, needy}) {
                b.leader = lead;
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim);
                BotKpqRunSimTest.liveGear(b.bot);
                party.addMember(new net.server.world.PartyCharacter(b.bot));
                b.bot.setParty(party);
            }
            done.bot.getInventory(client.inventory.InventoryType.ETC).addItem(new Item(BotKpq.COUPON, (short) 0, (short) 5));
            BotKpqTest.realDrops(9300001);
            s.live(11).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            int[] most = {0};
            long[] kills = {0};
            boolean got = s.run(10 * 60_000, () -> {
                most[0] = Math.max(most[0], held(needy));
                kills[0] = done.stats.killsEver;
                return needy.bot.getItemQuantity(BotKpq.PASS, false) > 0 || BotKpqRunSimTest.passesAtLeader(s, lead) > 0;
            });
            assertTrue(got, "the needy bot got his pass " + s.tickErrors + " holds " + held(needy) + " of " + need + " kills " + s.live.kills);
            assertTrue(most[0] >= 5, "he was handed the five spares, most held " + most[0]);
            assertTrue(kills[0] > 0, "the finished bot hunted: kills " + kills[0] + " at " + done.bot.getPosition() + " held " + held(done) + " kills " + s.live.kills + " mode " + done.mode() + " needy " + needy.bot.getPosition() + " plats " + BotNav.of(s.map).platformAt(done.bot.getPosition()) + "/" + BotNav.of(s.map).platformAt(needy.bot.getPosition()));
        }
    }

    /** "How many more?" is answered from Cloto's question and what he holds, whatever else his bag has (the model once said 232). */
    @Test
    void hisCouponCountIsTheRealOne() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1, new Point(21, -875), new Point(0, 0), Job.FIGHTER, 40)) {
            Map<Integer, Integer> grid = new HashMap<>(Map.of(s.bot.getId(), 7));
            s.bot.setEventInstance(grid(grid));
            s.bot.getInventory(client.inventory.InventoryType.ETC).addItem(new Item(4000000, (short) 0, (short) 200));
            s.bot.getInventory(client.inventory.InventoryType.ETC).addItem(new Item(4000001, (short) 0, (short) 32));
            int need = BotKpq.script().answers()[6];
            assertEquals(need + " more", BotKpq.couponReply(s.bot, "how many more?"));
            s.bot.getInventory(client.inventory.InventoryType.ETC).addItem(new Item(BotKpq.COUPON, (short) 0, (short) 3));
            assertEquals(need - 3 + " more", BotKpq.couponReply(s.bot, "how many tickets do u need"));
            s.bot.getInventory(client.inventory.InventoryType.ETC).addItem(new Item(BotKpq.COUPON, (short) 0, (short) (need - 3 + 2)));
            assertEquals("got all, 2 spare", BotKpq.couponReply(s.bot, "how many coupons"));
            assertNull(BotKpq.couponReply(s.bot, "go get pass"));
            grid.put(s.bot.getId(), 0);
            assertEquals("got my pass", BotKpq.couponReply(s.bot, "how many more?"));
            grid.put(s.bot.getId(), -1);
            assertNull(BotKpq.couponReply(s.bot, "how many more?"), "no question yet: the model answers");
        }
    }
}
