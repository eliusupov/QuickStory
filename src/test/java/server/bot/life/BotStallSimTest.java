package server.bot.life;

import client.Job;
import client.inventory.Equip;
import net.server.channel.handlers.PlayerInteractionHandler;
import server.ItemInformationProvider;
import server.bot.BotActs;
import server.bot.BotPackets;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import client.Character;
import net.server.Server;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.move.BotBody;
import server.bot.physics.BotPhysics;
import server.bot.shop.BotTrade;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot with a permit and spare valuables in a Free Market room: an open player shop listing them at BotTrade prices, closed at the end. */
@Tag("sim")
class BotStallSimTest {
    private static final BotTrade.Values V = new BotTrade.Values() {
        public int shopPrice(int id) {
            return -1;
        }

        public long value(Item item, int job) {
            return 150_000;
        }

        public boolean valuable(int id) {
            return true;
        }

        public int reqJob(int id) {
            return 0;
        }

        public int reqLevel(int id) {
            return 0;
        }
    };

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void opensAndClosesAShop() throws Exception {
        try (BotSim s = new BotSim(true, 910000001, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            s.bot.getInventory(InventoryType.CASH).addItem(new Item(5140000, (short) 0, (short) 1));
            s.bot.getInventory(InventoryType.EQUIP).addItem(ItemInformationProvider.getInstance().getEquipById(1812004));
            s.bot.getInventory(InventoryType.USE).addItem(new Item(2070000, (short) 0, (short) 300));
            s.bot.getInventory(InventoryType.USE).addItem(new Item(2070001, (short) 0, (short) 300));
            assertTrue(BotStall.worthy(s.bot, V));

            Point spot = BotStall.spot(s.map);
            assertNotNull(spot);
            s.bot.setPosition(spot);
            BotStall stall = new BotStall(V, 1, s.map, spot);
            BotBody onRope = new BotBody(BotPhysics.Field.of(new int[][]{{1, -400, 0, 400, 0, 0, 0}}, new int[][]{{0, -298, 0, 1}}, false, 1.0, null), 0, 0, 0);
            for (int i = 1; i <= 40 && !onRope.phys.climbing(); i++) {
                onRope.advance(i * 50L, BotPhysics.UP);
            }
            assertTrue(onRope.phys.climbing());
            s.self.body = onRope;
            assertTrue(stall.tick(s.self, s.bot, s.map, spot, BotClock.now()));
            assertNull(s.bot.getPlayerShop(), "no shop on a rope");

            s.self.body = new BotBody(BotPhysics.forMap(s.map), spot.x, spot.y, BotClock.now());
            assertTrue(stall.tick(s.self, s.bot, s.map, spot, BotClock.now()));

            PlayerShop shop = s.bot.getPlayerShop();
            assertNotNull(shop);
            assertTrue(shop.isOpen());
            assertEquals(java.util.Set.of(2070000, 2070001, 1412001), shop.getItems().stream().map(i -> i.getItem().getItemId()).collect(java.util.stream.Collectors.toSet()),
                    "both stars and his spare axe: before, naming its price once (BotEcon.sells) was its one unsold session and the NPC had it");
            for (PlayerShopItem it : shop.getItems()) {
                assertTrue(it.getPrice() > 0, "priced by BotAsk");
            }
            assertEquals(0, s.bot.getInventory(InventoryType.USE).countById(2070000), "stars moved into the shop");
            assertEquals(1, s.bot.getInventory(InventoryType.EQUIP).countById(1812004), "a cash item stays out of the shop");
            byte[] room = tools.PacketCreator.getPlayerShop(shop, 1).getBytes();
            byte[] name = s.bot.getName().getBytes();
            int at = indexOf(room, name) + name.length;
            assertEquals(s.bot.getJob().getId(), (room[at] & 0xFF) | (room[at + 1] & 0xFF) << 8, "v84 reads the job code after each occupant's name");

            BotStall.close(s.bot);
            assertNull(s.bot.getPlayerShop());
            assertTrue(s.bot.getInventory(InventoryType.USE).countById(2070000) > 0, "unsold stars came back");
        }
    }

    /** Owner: bots never leave a stall overnight; ten minutes with no sale and he closes and reopens it a markdown lower. */
    @Test
    void anUnsoldStallReopensCheaperAfterTenMinutes() throws Exception {
        try (BotSim s = new BotSim(true, 910000001, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            s.bot.getInventory(InventoryType.CASH).addItem(new Item(5140000, (short) 0, (short) 1));
            s.bot.getInventory(InventoryType.USE).addItem(new Item(2070001, (short) 0, (short) 300));
            Point spot = BotStall.spot(s.map);
            s.bot.setPosition(spot);
            BotStall stall = new BotStall(V, 1, s.map, spot);
            s.self.body = new BotBody(BotPhysics.forMap(s.map), spot.x, spot.y, BotClock.now());
            long t = BotClock.now();
            assertTrue(stall.tick(s.self, s.bot, s.map, spot, t));
            assertTrue(stall.tick(s.self, s.bot, s.map, spot, t + 1000));
            int first = s.bot.getPlayerShop().getItems().get(0).getPrice();
            assertTrue(stall.tick(s.self, s.bot, s.map, spot, t + BotStall.REPRICE_MS / 2));
            assertEquals(first, s.bot.getPlayerShop().getItems().get(0).getPrice(), "not yet");
            assertTrue(stall.tick(s.self, s.bot, s.map, spot, t + 1000 + BotStall.REPRICE_MS));
            int second = s.bot.getPlayerShop().getItems().get(0).getPrice();
            assertTrue(s.bot.getPlayerShop().isOpen());
            assertTrue(second < first, first + " -> " + second);
            BotStall.close(s.bot);
        }
    }

    /** Stalls fill room 1 outward from its door, then room 2; channel 2 only once every room of channel 1 is full. */
    @Test
    void stallsFillNearestTheDoorThenTheNextRoomThenTheNextChannel() throws Exception {
        try (BotSim s = new BotSim(true, 910000001, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Point door = s.map.getPortal("out00").getPosition();
            double last = 0;
            int n = 0;
            BotWorld.Res r;
            BotStall st;
            do {
                r = new BotWorld.Res(1000 + n, 1, "stall" + n, 100);
                r.on = true;
                BotWorld.RES.put(r.charId, r);
                st = BotStall.claim(r, V, 1);
                n++;
            } while (st != null && st.room.getId() == BotStall.FIRST_ROOM);
            for (int i = 0; i < n - 1; i++) {
                BotStall k = BotWorld.RES.get(1000 + i).stall;
                assertTrue(k.spot.distance(door) >= last, "outward from the door");
                last = k.spot.distance(door);
            }
            assertTrue(n - 1 >= 15, "room 1 packed tight: " + (n - 1));
            assertNull(BotStall.spot(s.map), "no spot left in room 1 before room 2 is used");
            assertEquals(BotStall.FIRST_ROOM + 1, st.room.getId(), "room 2 once room 1 is full");
            BotWorld.RES.keySet().removeIf(id -> id >= 1000);

            BotStall.Place p = BotStall.place(2, (ch, id) -> ch == 2 && id == BotStall.FIRST_ROOM ? new Point() : null);
            assertEquals(2, p.channel());
            assertEquals(BotStall.FIRST_ROOM, p.room());
            p = BotStall.place(3, (ch, id) -> id == BotStall.FIRST_ROOM + 1 || ch == 2 ? new Point() : null);
            assertEquals(1, p.channel(), "channel 1 before 2, even in a later room");
            assertEquals(BotStall.FIRST_ROOM + 1, p.room());
            assertNull(BotStall.place(3, (ch, id) -> null), "every room of every channel full");
        }
    }

    /** From a town: the activity roll sends him to a Free Market room (the route exists), he walks there through the real tick and opens a shop. */
    @Test
    void walksFromATownToAFreeMarketRoomAndOpensAShop() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            s.self.lead(null);
            s.kit(4000, 1500, 100, 100);
            s.bot.gainMeso(5_000_000, false); // above his reserve: a bot under it opens no stall
            s.bot.setMapTransitionComplete();
            s.bot.getInventory(InventoryType.CASH).addItem(new Item(5140000, (short) 0, (short) 1));
            for (int id : new int[]{2070005, 2070006, 2070007}) {
                s.bot.getInventory(InventoryType.USE).addItem(new Item(id, (short) 0, (short) 800));
            }
            BotWorld.Res r = new BotWorld.Res(s.bot.getId(), 1, s.bot.getName(), s.bot.getJob().getId());
            r.on = true;
            BotWorld.RES.put(s.bot.getId(), r);
            Method decide = BotWorld.class.getDeclaredMethod("decide", Bot.class, BotWorld.Res.class, Character.class, long.class);
            decide.setAccessible(true);
            for (int i = 0; i < 300 && r.act != BotLife.Activity.FMSHOP; i++) {
                decide.invoke(null, s.self, r, s.bot, BotClock.now());
            }
            assertEquals(BotLife.Activity.FMSHOP, r.act);
            assertTrue(r.stallDue, "he claims his place on reaching the Free Market");
            assertEquals(constants.id.MapId.FM_ENTRANCE, r.townMap);
            r.actEnd = Long.MAX_VALUE;
            assertNotNull(BotTravelMap.route(100000000, r.townMap, true), "a way to the room");
            assertTrue(s.run(600_000, () -> s.bot.getPlayerShop() != null && s.bot.getPlayerShop().isOpen()),
                    "no shop; at " + s.bot.getMapId() + " " + s.bot.getPosition() + " mode " + s.self.mode());
            assertEquals(r.stall.room.getId(), s.bot.getMapId());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            BotWorld.RES.remove(s.bot.getId());
        }
    }

    /** A stall run that ends before he opens (here: the next decision) leaves a REJECT row, not nothing. */
    @Test
    void aStallRunThatEndsBeforeOpeningIsLogged() throws Exception {
        java.util.List<server.bot.BotEvents.Row> rows = new java.util.ArrayList<>();
        server.bot.BotEvents.capture(rows::addAll);
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            s.self.lead(null);
            s.bot.setMapTransitionComplete();
            BotWorld.Res r = new BotWorld.Res(s.bot.getId(), 1, s.bot.getName(), s.bot.getJob().getId());
            r.on = true;
            r.act = BotLife.Activity.FMSHOP;
            r.stallDue = true;
            Method decide = BotWorld.class.getDeclaredMethod("decide", Bot.class, BotWorld.Res.class, Character.class, long.class);
            decide.setAccessible(true);
            decide.invoke(null, s.self, r, s.bot, BotClock.now());
            server.bot.BotEvents.flush();
            assertTrue(rows.stream().anyMatch(w -> w.kind() == server.bot.BotEvents.Kind.REJECT.ordinal() && "shop open: left before it opened".equals(w.txt())), rows.toString());
        } finally {
            server.bot.BotEvents.capture(null);
        }
    }

    /** One bot's open stall holds an equip better than the weapon another wears; the other, browsing the room, buys it through the shop handler. */
    @Test
    void aBrowsingBotBuysAnUpgradeFromAStall() throws Exception {
        try (BotSim s = new BotSim(true, 910000001, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Bot buyerBot = s.addBot(54, "Buyer", new Point(0, 0), Job.FIGHTER, 40);
            Character buyer = buyerBot.bot;
            Equip worn = (Equip) buyer.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
            Equip better = (Equip) ItemInformationProvider.getInstance().getEquipById(worn.getItemId());
            better.setWatk((short) (worn.getWatk() + 20));
            s.bot.getInventory(InventoryType.CASH).addItem(new Item(5140000, (short) 0, (short) 1));
            s.bot.getInventory(InventoryType.EQUIP).addItem(better);
            PlayerInteractionHandler h = new PlayerInteractionHandler();
            h.handlePacket(BotPackets.in(BotActs.shopCreate("sword", 5140000)), s.bot.getClient());
            h.handlePacket(BotPackets.in(BotActs.shopAddItem(InventoryType.EQUIP, better.getPosition(), (short) 1, (short) 1, 5000)), s.bot.getClient());
            h.handlePacket(BotPackets.in(BotActs.shopOpen()), s.bot.getClient());
            assertTrue(s.bot.getPlayerShop().isOpen());
            buyer.gainMeso(100_000 - buyer.getMeso(), false);
            s.mob(1210100, 0, 0); // his gear is scored against the mobs he trains on

            BotBrowse.browse(buyerBot, buyer, s.map);

            assertEquals(95_000, buyer.getMeso());
            assertEquals(1, buyer.getInventory(InventoryType.EQUIP).countById(worn.getItemId()), "the upgrade is in his bag");
            assertNull(buyer.getPlayerShop(), "he left the shop");
            BotStall.close(s.bot);
        }
    }

    private static int indexOf(byte[] a, byte[] b) {
        outer:
        for (int i = 0; i + b.length <= a.length; i++) {
            for (int j = 0; j < b.length; j++) {
                if (a[i + j] != b[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
