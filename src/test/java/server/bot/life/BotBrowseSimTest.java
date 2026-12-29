package server.bot.life;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.id.MapId;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.shop.BotDeal;
import server.bot.shop.BotMarket;
import server.bot.shop.BotOrders;
import server.bot.shop.BotPlan;
import server.maps.HiredMerchant;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The FM trip on foot: he walks up to each stall, visits it, reads it a while, buys what judge wants, never from afar or at once. */
@Tag("sim")
class BotBrowseSimTest {
    private static final int ROOM = BotStall.FIRST_ROOM;
    private static final int SCROLL = 2040000, SWORD = 1302000, JUNK = 4000000, DEAR_SCROLL = 2040001;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static final List<PlayerShop> SHOPS = new java.util.ArrayList<>();

    @org.junit.jupiter.api.BeforeEach
    @org.junit.jupiter.api.AfterEach
    void noVisitorsYet() {
        SHOPS.forEach(s -> s.setOpen(false)); // an earlier sim's shops draw nobody
        SHOPS.clear();
        BotWorld.RES.clear();
        server.bot.shop.BotAsk.reset(); // nor do the prices he saw there
        BotBrowse.MIX.clear();
        BotBrowse.LINE.clear();
        BotBrowse.COMING.clear();
    }

    /** judge: the scroll up to 50k, the sword up to 100k, the dear scroll up to 50k (listed at 200k), the rest SKIP. */
    private static MockedStatic<BotPlan> plan(long allowance) {
        MockedStatic<BotPlan> m = Mockito.mockStatic(BotPlan.class, Mockito.CALLS_REAL_METHODS);
        BotPlan p = Mockito.mock(BotPlan.class);
        Mockito.when(p.allowance()).thenReturn(allowance);
        Mockito.when(p.spendable()).thenReturn(allowance);
        Mockito.when(p.wants()).thenReturn(List.of(new BotMarket.Want(null, 1, 1, 1)));
        m.when(() -> BotPlan.of(Mockito.any())).thenReturn(p);
        m.when(() -> BotPlan.judge(Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyLong(), Mockito.anyInt(), Mockito.anyDouble())).thenAnswer(i -> {
            int id = ((Item) i.getArgument(1)).getItemId();
            return id == SCROLL || id == DEAR_SCROLL ? new BotPlan.Verdict(BotPlan.Kind.USE, 50_000)
                    : id == SWORD ? new BotPlan.Verdict(BotPlan.Kind.USE, 100_000) : BotPlan.Verdict.SKIP;
        });
        return m;
    }

    /** A player's open shop at the next free stall spot of the room. */
    private static PlayerShop stall(BotSim s, MapleMap room, int id, Object... itemsAndPrices) throws Exception {
        Point at = BotStall.spot(room);
        Character seller = s.player(id, at);
        Mockito.when(seller.getClient().getChannel()).thenReturn(BotWorld.FM_CHANNEL);
        if (room != s.map) {
            s.warp(seller, room, at);
        }
        PlayerShop shop = new PlayerShop(seller, "s", 5140000);
        for (int i = 0; i < itemsAndPrices.length; i += 2) {
            shop.addItem(new PlayerShopItem((Item) itemsAndPrices[i], (short) 1, (Integer) itemsAndPrices[i + 1]));
        }
        seller.setPlayerShop(shop);
        SHOPS.add(shop);
        shop.setOpen(true);
        room.addMapObject(shop);
        return shop;
    }

    private static BotWorld.Res errand(BotSim s, int at) {
        BotWorld.Res r = new BotWorld.Res(s.bot.getId(), 1, s.bot.getName(), s.bot.getJob().getId());
        r.on = true;
        r.act = BotLife.Activity.TOWN;
        r.actEnd = Long.MAX_VALUE;
        r.townMap = at;
        r.errandMap = at;
        r.errandHome = at;
        BotWorld.RES.put(r.charId, r);
        return r;
    }

    private static Item scroll(int id) {
        return new Item(id, (short) 0, (short) 1);
    }

    @Test
    void walksToEachOfThreeStallsAndBuysTheWantedOnesAfterReading() throws Exception {
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000)) {
            s.self.lead(null);
            s.bot.setPosition(s.map.getPortal("out00").getPosition());
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            PlayerShop a = stall(s, s.map, 9001, scroll(SCROLL), 30_000, new Item(JUNK, (short) 0, (short) 1), 1_000);
            PlayerShop b = stall(s, s.map, 9002, ii.getEquipById(SWORD), 60_000, scroll(JUNK), 500);
            BotWorld.RES.put(9003, Mockito.mock(BotWorld.Res.class)); // a bot's stall: read at leisure
            PlayerShop c = stall(s, s.map, 9003, scroll(DEAR_SCROLL), 200_000, new Item(JUNK, (short) 0, (short) 2), 900);
            s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
            BotWorld.Res r = errand(s, ROOM);
            Map<PlayerShop, Long> entered = new HashMap<>();
            long[] meso = {s.bot.getMeso()};
            List<String> bad = new java.util.ArrayList<>();
            boolean done = s.run(300_000, () -> {
                PlayerShop in = s.bot.getPlayerShop();
                if (in != null) {
                    entered.putIfAbsent(in, BotClock.now());
                    Point me = s.bot.getPosition(), st = in.getPosition();
                    if (Math.abs(me.x - st.x) > 40 || Math.abs(me.y - st.y) > 60) {
                        bad.add("inside a shop from " + me + " to " + st);
                    }
                }
                if (s.bot.getMeso() < meso[0]) {
                    meso[0] = s.bot.getMeso();
                    if (in == null || BotClock.now() - entered.get(in) < 1_000) {
                        bad.add("bought without reading first");
                    }
                }
                return entered.size() == 3 && r.trip == null && s.bot.getPlayerShop() == null;
            });
            assertTrue(done, "trip not over; looked at " + entered.size() + " at " + s.bot.getPosition() + " mode " + s.self.mode());
            assertTrue(bad.isEmpty(), bad.toString());
            assertTrue(entered.keySet().containsAll(Set.of(a, b, c)), "he walked up to each stall");
            assertEquals(1_000_000 - 30_000 - 60_000, s.bot.getMeso(), "the scroll and the sword, not the junk nor the dear scroll");
            assertEquals(1, s.bot.getInventory(InventoryType.USE).countById(SCROLL));
            assertEquals(1, s.bot.getInventory(InventoryType.EQUIP).countById(SWORD));
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            BotWorld.RES.remove(r.charId);
            BotWorld.RES.remove(9003);
        }
    }

    @Test
    void buysFromAPlayersHiredMerchantThroughTheHandler() throws Exception {
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000)) {
            s.self.lead(null);
            Point at = BotStall.spot(s.map);
            Character seller = s.player(9010, at);
            HiredMerchant hm = new HiredMerchant(seller, "m", 5030000);
            hm.addItem(new PlayerShopItem(scroll(SCROLL), (short) 1, 30_000));
            hm.setOpen(true);
            s.map.addMapObject(hm);
            s.bot.setPosition(s.map.getPortal("out00").getPosition());
            s.bot.gainMeso(100_000 - s.bot.getMeso(), false);
            BotWorld.Res r = errand(s, ROOM);
            boolean done = s.run(300_000, () -> s.bot.getMeso() < 100_000 && r.trip == null && s.bot.getHiredMerchant() == null);
            assertTrue(done, "no purchase; mode " + s.self.mode());
            assertEquals(70_000, s.bot.getMeso());
            assertEquals(1, s.bot.getInventory(InventoryType.USE).countById(SCROLL));
            BotWorld.RES.remove(r.charId);
        }
    }

    /** owner: a player's shop with no free seat: who wants its item looks at the room's other shop, comes back, waits beside it and buys once a seat is free. */
    @Test
    void aFullShopIsWaitedForByWhoWantsItsItemAndPassedByWhoDoesNot() throws Exception {
        for (boolean wanted : new boolean[]{true, false}) {
            noVisitorsYet();
            BotBrowse.MIX.put(9001, new int[]{20, 0}); // interested ones came before: one who wants nothing may come too
            try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
                 MockedStatic<BotPlan> ignored = plan(1_000_000)) {
                s.self.lead(null);
                s.bot.setPosition(s.map.getPortal("out00").getPosition());
                PlayerShop full = stall(s, s.map, 9001, scroll(wanted ? SCROLL : JUNK), 30_000);
                BotWorld.RES.put(9002, Mockito.mock(BotWorld.Res.class));
                PlayerShop other = stall(s, s.map, 9002, scroll(JUNK), 500);
                Character[] in = new Character[3];
                for (int i = 0; i < 3; i++) {
                    in[i] = s.player(9101 + i, full.getPosition());
                    assertTrue(full.visitShop(in[i]));
                }
                s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
                BotWorld.Res r = errand(s, ROOM);
                boolean[] sawOther = {false};
                boolean over = s.run(120_000, () -> {
                    sawOther[0] |= s.bot.getPlayerShop() == other;
                    return r.trip == null && r.looked.containsKey(9001);
                });
                assertTrue(sawOther[0], "he looked at the other shop meanwhile");
                assertEquals(!wanted, over, "only who wants nothing there leaves");
                assertEquals(1_000_000, s.bot.getMeso());
                if (wanted) {
                    assertTrue(Math.abs(s.bot.getPosition().x - full.getPosition().x) <= 40, "he waits beside it");
                    full.removeVisitor(in[1]);
                    assertTrue(s.run(60_000, () -> s.bot.getMeso() == 970_000), "the free seat is his and he buys");
                }
                assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
                BotWorld.RES.remove(r.charId);
                BotWorld.RES.remove(9002);
            }
        }
    }

    /** owner: a player opens a shop: who wants something in it sets off at once from the Free Market entrance, whatever he was at; who does not stays. */
    @Test
    void aPlayersOpeningDrawsTheInterestedAtOnce() throws Exception {
        for (boolean wanted : new boolean[]{true, false}) {
            noVisitorsYet();
            try (BotSim s = new BotSim(true, MapId.FM_ENTRANCE, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
                 MockedStatic<BotPlan> ignored = plan(1_000_000)) {
                s.self.lead(null);
                s.bot.setPosition(s.map.getPortal(0).getPosition());
                s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
                BotWorld.Res r = errand(s, MapId.FM_ENTRANCE);
                r.errandMap = -1;
                r.wantOpen = BotBrowse.openedAt;
                r.wantAt = Long.MAX_VALUE; // nothing but the opening sets him off
                assertTrue(!s.run(3_000, () -> r.wantRoom == ROOM), "no shop yet");
                r.wantAt = Long.MAX_VALUE;
                stall(s, s.mapOf(ROOM), 9001, scroll(wanted ? SCROLL : JUNK), 30_000);
                assertEquals(wanted, s.run(3_000, () -> r.wantRoom == ROOM), "mode " + s.self.mode());
                assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
                BotWorld.RES.remove(r.charId);
            }
        }
    }

    /** owner: sold before he gets there: he does not come to the shop; reopened with something he wants, he does. */
    @Test
    void soldOnTheWayHeTurnsAwayAndAReopenedShopIsLookedAtAgain() throws Exception {
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000)) {
            s.self.lead(null);
            PlayerShop shop = stall(s, s.map, 9001, scroll(SCROLL), 30_000, scroll(JUNK), 500);
            java.awt.Rectangle area = s.map.getMapArea();
            int x = shop.getPosition().x < area.x + area.width / 2 ? area.x + area.width - 150 : area.x + 150;
            s.bot.setPosition(s.map.getPointBelow(new Point(x, shop.getPosition().y - 20))); // the far end of the shop's floor
            s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
            BotWorld.Res r = errand(s, ROOM);
            s.self.solo.off = true; // as BotWorld.decide sets it for a town activity
            boolean[] in = {false};
            assertTrue(!s.run(400, () -> in[0] |= s.bot.getPlayerShop() == shop), "on his way");
            assertEquals(1, BotBrowse.MIX.get(9001)[0], "he comes for the scroll");
            shop.getItems().get(0).setDoesExist(false);
            assertTrue(s.run(60_000, () -> {
                in[0] |= s.bot.getPlayerShop() == shop;
                return r.trip == null;
            }), "trip over");
            assertTrue(!in[0] && !r.looked.containsKey(9001), "he never went in");
            assertEquals(0, BotBrowse.MIX.get(9001)[0]);

            r.looked.put(9001, BotClock.now());
            shop.addItem(new PlayerShopItem(scroll(SCROLL), (short) 1, 40_000));
            assertEquals(0, BotBrowse.wantedRoom(s.bot, id -> id == ROOM ? List.of(shop) : List.of()), "he was just there");
            BotClock.advance(1_000);
            shop.setOpen(true);
            assertEquals(ROOM, BotBrowse.wantedRoom(s.bot, id -> id == ROOM ? List.of(shop) : List.of()), "a new opening");
            assertTrue(s.run(60_000, () -> s.bot.getMeso() == 960_000), "he comes back and buys; at " + s.bot.getMapId() + s.bot.getPosition() + " mode " + s.self.mode());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            BotWorld.RES.remove(r.charId);
        }
    }

    /** owner: who wants nothing in a player's shop is out again within 1-2 s. */
    @Test
    void whoWantsNothingLeavesWithinTwoSeconds() throws Exception {
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000)) {
            s.self.lead(null);
            s.bot.setPosition(s.map.getPortal("out00").getPosition());
            BotBrowse.MIX.put(9001, new int[]{20, 0}); // enough interested ones came: he is the traffic
            PlayerShop shop = stall(s, s.map, 9001, scroll(JUNK), 500, new Item(JUNK, (short) 0, (short) 2), 900);
            BotWorld.Res r = errand(s, ROOM);
            assertTrue(s.run(60_000, () -> s.bot.getPlayerShop() == shop), "he comes; mode " + s.self.mode());
            long in = BotClock.now();
            assertTrue(s.run(5_000, () -> s.bot.getPlayerShop() == null));
            long ms = BotClock.now() - in;
            assertTrue(ms >= 900 && ms <= 2_200, "inside for " + ms + " ms");
            BotWorld.RES.remove(r.charId);
        }
    }

    /** owner: a real player's new listing is bought at once, no waiting time. */
    @Test
    void aNewListingOfARealPlayerIsBoughtAtOnceAndNotVisitedAgainRightAway() throws Exception {
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000)) {
            s.self.lead(null);
            s.bot.setPosition(s.map.getPortal("out00").getPosition());
            PlayerShop shop = stall(s, s.map, 9001, scroll(SCROLL), 30_000);
            s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
            BotWorld.Res r = errand(s, ROOM);
            assertEquals(ROOM, BotBrowse.wantedRoom(s.bot, id -> id == ROOM ? List.of(shop) : List.of()), "it draws him");
            assertTrue(s.run(120_000, () -> s.bot.getMeso() == 970_000), "bought on the first look");
            shop.addItem(new PlayerShopItem(scroll(DEAR_SCROLL), (short) 1, 30_000));
            assertEquals(0, BotBrowse.wantedRoom(s.bot, id -> id == ROOM ? List.of(shop) : List.of()), "he was just there");
            BotWorld.RES.remove(r.charId);
        }
    }

    /** A listing a little over his limit at a player's stall: one ask in the shop chat, nothing bought. */
    @Test
    void aListingJustOverTheLimitGetsOneAskInTheShopChat() throws Exception {
        server.bot.brain.BotVoice.live = false;
        java.lang.reflect.Field run = BotDeal.class.getDeclaredField("run");
        run.setAccessible(true);
        Object was = run.get(null);
        run.set(null, (java.util.concurrent.Executor) Runnable::run);
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000);
             MockedStatic<server.bot.shop.BotPrices> pr = Mockito.mockStatic(server.bot.shop.BotPrices.class, Mockito.CALLS_REAL_METHODS)) {
            pr.when(() -> server.bot.shop.BotPrices.fair(Mockito.argThat(it -> it != null && it.getItemId() == SWORD))).thenReturn(100_000L); // worth his limit: the offer is near it
            s.self.lead(null);
            s.bot.setPosition(s.map.getPortal("out00").getPosition());
            PlayerShop shop = stall(s, s.map, 9001, ItemInformationProvider.getInstance().getEquipById(SWORD), 120_000);
            s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
            int meso = s.bot.getMeso();
            BotWorld.Res r = errand(s, ROOM);
            assertTrue(s.run(300_000, () -> r.looked.containsKey(9001) && r.trip == null), "he looked at the stall");
            long asks = 0;
            for (int k = 0; k < 60 && asks == 0; k++) {
                Thread.sleep(50);
                org.mockito.ArgumentCaptor<net.packet.Packet> got = org.mockito.ArgumentCaptor.forClass(net.packet.Packet.class);
                Mockito.verify(shop.getOwner().getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
                asks = got.getAllValues().stream().filter(p -> new String(p.getBytes(), java.nio.charset.StandardCharsets.ISO_8859_1).contains(s.bot.getName() + " : ")).count();
            }
            assertEquals(1, asks, "one ask in the shop chat");
            assertEquals(meso, s.bot.getMeso(), "nothing bought over the limit");
            BotWorld.RES.remove(r.charId);
        } finally {
            run.set(null, was);
            server.bot.brain.BotVoice.live = true;
        }
    }

    /** Owner rule: a listing within 10% over his limit is just bought at its price, no offer. */
    @Test
    void aListingWithinTenPercentOverTheLimitIsBoughtNotOffered() throws Exception {
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000)) {
            s.self.lead(null);
            s.bot.setPosition(s.map.getPortal("out00").getPosition());
            stall(s, s.map, 9001, ItemInformationProvider.getInstance().getEquipById(SWORD), 105_000);
            s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
            BotWorld.Res r = errand(s, ROOM);
            assertTrue(s.run(300_000, () -> s.bot.getMeso() < 1_000_000 && r.trip == null), "bought it");
            assertEquals(1_000_000 - 105_000, s.bot.getMeso());
            BotWorld.RES.remove(r.charId);
        }
    }

    @Test
    void aFullBagBuysNothing() throws Exception {
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000)) {
            s.self.lead(null);
            s.bot.setPosition(s.map.getPortal("out00").getPosition());
            stall(s, s.map, 9001, scroll(SCROLL), 30_000, new Item(JUNK, (short) 0, (short) 1), 1_000);
            while (!s.bot.getInventory(InventoryType.USE).isFull()) {
                s.bot.getInventory(InventoryType.USE).addItem(new Item(2000000, (short) 0, (short) 1));
            }
            int meso = s.bot.getMeso();
            BotWorld.Res r = errand(s, ROOM);
            assertTrue(s.run(120_000, () -> r.looked.containsKey(9001) && r.trip == null), "he looked at the stall");
            assertEquals(meso, s.bot.getMeso());
            assertEquals(0, s.bot.getInventory(InventoryType.USE).countById(SCROLL));
            BotWorld.RES.remove(r.charId);
        }
    }

    @Test
    void anotherBotsBoardOrderLeadsToNoTradeBetweenThem() throws Exception {
        try (BotSim s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000);
             MockedStatic<BotOrders> board = Mockito.mockStatic(BotOrders.class);
             MockedStatic<BotDeal> deal = Mockito.mockStatic(BotDeal.class)) {
            Bot other = s.addBot(54, "Seller", new Point(0, 0), Job.FIGHTER, 40);
            BotOrders.Order o = new BotOrders.Order(7, other.bot.getId(), "Seller", true, BotOrders.Side.SELL,
                    new BotOrders.Target(Set.of(SCROLL), BotOrders.Cat.SCROLL, 0, 0, 0, ""), 1, 30_000, false, false, 1, ROOM, 0, "S> scroll 30k");
            board.when(() -> BotOrders.open(Mockito.anyInt(), Mockito.eq(ROOM), Mockito.anyLong())).thenReturn(List.of(o));
            BotMarket stub = Mockito.mock(BotMarket.class);
            Mockito.when(stub.interest(s.bot, o)).thenReturn(new BotMarket.Interest(BotOrders.Side.BUY, null, SCROLL, 1, 25_000, 30_000));
            BotMarket was = BotMarket.impl.getAndSet(stub);
            try {
                BotWorld.Res r = errand(s, ROOM);
                new BotBrowse(r, s.bot, new Random(1)).tick(s.self, s.bot, s.map, s.bot.getPosition(), BotClock.now());
                deal.verifyNoInteractions(); // owner: bots sell to bots only in shops
                BotWorld.RES.remove(r.charId);
            } finally {
                BotMarket.impl.set(was);
            }
        }
    }

    /** On channel 3 in a town with a want: the activity becomes an FM trip on channel 1 that ends in a room with a stall; FMSHOP lasts 20-60 min. */
    @Test
    void aTownActivityFromChannel3BecomesAChannel1FreeMarketTrip() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> ignored = plan(1_000_000)) {
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            s.self.lead(null);
            s.kit(4000, 1500, 100, 100);
            s.bot.setMapTransitionComplete();
            s.bot.setLevel(60); // past every PQ band: a short lobby takes each fit bot before any other town visit
            s.bot.getInventory(InventoryType.CASH).addItem(new Item(5140000, (short) 0, (short) 1)); // worth a stall: FMSHOP comes up
            for (int id : new int[]{2070005, 2070006, 2070007}) {
                s.bot.getInventory(InventoryType.USE).addItem(new Item(id, (short) 0, (short) 800));
            }
            stall(s, s.mapOf(ROOM), 9001, scroll(SCROLL), 30_000, new Item(JUNK, (short) 0, (short) 1), 1_000);
            BotWorld.Res r = new BotWorld.Res(s.bot.getId(), 1, s.bot.getName(), s.bot.getJob().getId());
            r.on = true;
            BotWorld.RES.put(r.charId, r);
            Method decide = BotWorld.class.getDeclaredMethod("decide", Bot.class, BotWorld.Res.class, Character.class, long.class);
            decide.setAccessible(true);
            boolean sawFmShop = false;
            for (int i = 0; i < 300 && (r.errandMap != MapId.FM_ENTRANCE || !sawFmShop); i++) {
                s.self.changeChannel(3);
                assertEquals(3, s.bot.getClient().getChannel());
                r.tripAt = 0;
                long now = BotClock.now();
                decide.invoke(null, s.self, r, s.bot, now);
                if (r.act == BotLife.Activity.FMSHOP) {
                    sawFmShop = true;
                    long min = (r.actEnd - now) / BotWorld.MINUTE_MS;
                    assertTrue(min >= BotWorld.FMSHOP_MIN_MIN && min <= BotWorld.FMSHOP_MAX_MIN, "FMSHOP lasts " + min + " min");
                }
            }
            assertTrue(sawFmShop);
            assertEquals(MapId.FM_ENTRANCE, r.errandMap, "a town activity became a Free Market trip");
            assertEquals(BotWorld.FM_CHANNEL, s.bot.getClient().getChannel());
            r.actEnd = Long.MAX_VALUE;
            s.self.shopper.gearVisit(false); // the opening gear visit is not under test
            assertNotNull(BotTravelMap.route(s.bot.getMapId(), MapId.FM_ENTRANCE, true), "a way to the Free Market"); // warms the route on this thread, where the sim's mocks live
            assertNotNull(BotTravelMap.route(MapId.FM_ENTRANCE, ROOM, true), "a way into room 1");
            assertTrue(s.run(600_000, () -> s.bot.getMapId() == ROOM), "at " + s.bot.getMapId() + " mode " + s.self.mode());
            assertEquals(BotWorld.FM_CHANNEL, s.bot.getClient().getChannel());
            assertNotNull(r.trip);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            BotWorld.RES.remove(r.charId);
        }
    }
}
