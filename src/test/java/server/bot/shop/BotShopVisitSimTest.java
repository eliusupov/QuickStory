package server.bot.shop;

import client.Client;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.life.BotTravelMap;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A shop visit with junk, a better unequipped weapon and few potions: junk sold, potions bought, the upgrade worn, all through the real handlers. */
@Tag("sim")
class BotShopVisitSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @BeforeEach
    void forgetShops() throws Exception {
        var cache = BotShopData.class.getDeclaredField("EQUIP_SHOPS");
        cache.setAccessible(true);
        ((java.util.Map<?, ?>) cache.get(null)).clear();
        BotShopData.SHOPS.clear();
    }

    @Test
    void visitSellsBuysAndWears() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            Mockito.doAnswer(i -> {
                Client c = i.getArgument(0);
                short slot = i.getArgument(2);
                Item it = c.getPlayer().getInventory(i.<InventoryType>getArgument(1)).getItem(slot);
                c.getPlayer().gainMeso(ItemInformationProvider.getInstance().getPrice(it.getItemId(), it.getQuantity()), false);
                c.getPlayer().getInventory(i.<InventoryType>getArgument(1)).removeSlot(slot);
                return null;
            }).when(shop).sell(Mockito.any(Client.class), Mockito.any(InventoryType.class), Mockito.anyShort(), Mockito.anyShort());
            int[] n = s.natives.get(0);
            s.mob(n[0], n[1], n[2]);

            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            use.addItem(new Item(2000002, (short) 0, (short) 5));
            use.addItem(new Item(2000003, (short) 0, (short) 5));
            s.bot.getInventory(InventoryType.ETC).addItem(new Item(4000000, (short) 0, (short) 20));
            Equip worn = (Equip) s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
            assertNotNull(worn, "a seeded fighter wields a weapon");
            Equip better = (Equip) ItemInformationProvider.getInstance().getEquipById(worn.getItemId());
            better.setWatk((short) (worn.getWatk() + 20));
            s.bot.getInventory(InventoryType.EQUIP).addItem(better);
            s.bot.gainMeso(200_000, false);
            int hpBefore = BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP);

            BotShop shopper = s.self.shopper;
            assertTrue(shopper.start(s.bot, s.owner, BotClock.now(), shop, new Point(0, 0), false));
            shopper.arrived(BotClock.now());
            for (int i = 0; i < 600 && shopper.running(); i++) {
                BotClock.advance(100);
                shopper.tick(s.bot, s.owner, BotClock.now());
            }

            assertFalse(shopper.running());
            assertEquals(0, s.bot.getInventory(InventoryType.ETC).countById(4000000), "junk sold");
            assertTrue(BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP) > hpBefore, "potions bought");
            assertEquals(worn.getWatk() + 20, ((Equip) s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11)).getWatk(), "upgrade worn");
        }
    }

    @Test
    void aSellActivityWithPotionsInOrderStillSellsTheJam() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            Mockito.doAnswer(i -> {
                Client c = i.getArgument(0);
                short slot = i.getArgument(2);
                c.getPlayer().getInventory(i.<InventoryType>getArgument(1)).removeSlot(slot);
                return null;
            }).when(shop).sell(Mockito.any(Client.class), Mockito.any(InventoryType.class), Mockito.anyShort(), Mockito.anyShort());
            int[] n = s.natives.get(0);
            s.mob(n[0], n[1], n[2]);
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            use.addItem(new Item(2000002, (short) 0, (short) 300));
            use.addItem(new Item(2000003, (short) 0, (short) 300));
            var etc = s.bot.getInventory(InventoryType.ETC);
            for (int id = 4000000; etc.getNumFreeSlot() >= BotSupply.TIGHT; id++) {
                etc.addItem(new Item(id, (short) 0, (short) 1));
            }
            assertFalse(BotShop.lowOnSupplies(s.bot));
            assertTrue(BotSupply.sellDue(s.bot));
            int junk = etc.list().size();

            BotShop shopper = s.self.shopper;
            assertTrue(shopper.restock(s.bot));
            assertTrue(shopper.pending());
            BotClock.advance(100);
            shopper.tick(s.bot, s.owner, BotClock.now());
            assertFalse(shopper.pending());
            assertTrue(shopper.running(), "the sell run starts");
            for (int i = 0; i < 600 && shopper.running(); i++) {
                BotClock.advance(100);
                shopper.tick(s.bot, s.owner, BotClock.now());
                shopper.arrived(BotClock.now());
            }
            assertTrue(etc.list().size() < junk, "junk sold");
        }
    }

    /** Low on MP with mesos, right after a run: the next one waits its cooldown, so it holds no training (it did: bots stood in the shop for good). */
    @Test
    void aRunHeCannotStartYetHoldsNoTraining() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            use.addItem(new Item(2000002, (short) 0, (short) 300));
            s.bot.gainMeso(100_000 - s.bot.getMeso(), false);
            BotShop shopper = s.self.shopper;
            assertTrue(shopper.holdsTraining(), "no MP potion, mesos: a run is due");
            java.lang.reflect.Field f = BotShop.class.getDeclaredField("cooldownUntil");
            f.setAccessible(true);
            f.setLong(shopper, BotClock.now() + 60_000);
            assertFalse(shopper.holdsTraining(), "the run waits its cooldown: he trains meanwhile");
        }
    }

    @Test
    void aBotWithNothingToDoStartsNoRun() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            use.addItem(new Item(2000002, (short) 0, (short) 300));
            use.addItem(new Item(2000003, (short) 0, (short) 300));
            BotShop shopper = s.self.shopper;
            assertFalse(shopper.restock(s.bot));
            assertFalse(shopper.pending());
        }
    }

    @Test
    void aPartyQuestMemberDropsTheRunAndSellsNothing() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            s.bot.getInventory(InventoryType.ETC).addItem(new Item(4000000, (short) 0, (short) 20));
            BotShop shopper = s.self.shopper;
            assertTrue(shopper.start(s.bot, s.owner, BotClock.now(), shop, new Point(0, 0), false));
            s.bot.setEventInstance(Mockito.mock(scripting.event.EventInstanceManager.class));
            BotClock.advance(100);
            assertEquals(null, shopper.tick(s.bot, s.owner, BotClock.now()));
            assertFalse(shopper.running());
            assertEquals(20, s.bot.getInventory(InventoryType.ETC).countById(4000000));
        }
    }

    @Test
    void aFreshMagicianBuysAndWearsAWandInsteadOfTheBeginnersSword() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.MAGICIAN, 8)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            int wand = 1372005;
            Mockito.when(shop.getItems()).thenReturn(java.util.List.of(new server.ShopItem((short) 1000, wand, 2000, 0)));
            Mockito.doAnswer(i -> {
                s.bot.getInventory(InventoryType.EQUIP).addItem(ii.getEquipById(wand));
                s.bot.gainMeso(-2000, false);
                return null;
            }).when(shop).buy(Mockito.any(Client.class), Mockito.anyShort(), Mockito.anyInt(), Mockito.anyShort());
            int[] n = s.natives.get(0);
            s.mob(n[0], n[1], n[2]);
            s.bot.getInventory(InventoryType.EQUIPPED).removeSlot((short) -11);
            for (short slot = 1; slot <= 96; slot++) {
                s.bot.getInventory(InventoryType.EQUIP).removeSlot(slot);
            }
            Equip sword = (Equip) ii.getEquipById(1302000);
            sword.setPosition((short) -11);
            s.bot.getInventory(InventoryType.EQUIPPED).addItemFromDB(sword);
            s.bot.gainMeso(50_000 - s.bot.getMeso(), false);

            BotShop shopper = s.self.shopper;
            for (int i = 0; i < 600 && (i == 0 || shopper.running()); i++) {
                BotClock.advance(100);
                shopper.tick(s.bot, s.owner, BotClock.now());
                shopper.arrived(BotClock.now());
            }

            assertFalse(shopper.running());
            assertEquals(wand, s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId(), "wand worn");
            assertEquals(48_000, s.bot.getMeso());
        }
    }
    private static void bare(BotSim s) {
        s.bot.getInventory(InventoryType.EQUIPPED).removeSlot((short) -11);
        for (short slot = 1; slot <= 96; slot++) {
            s.bot.getInventory(InventoryType.EQUIP).removeSlot(slot);
        }
    }

    private static void runShopper(BotSim s) {
        BotShop shopper = s.self.shopper;
        for (int i = 0; i < 600 && (i == 0 || shopper.running()); i++) {
            BotClock.advance(100);
            shopper.tick(s.bot, s.owner, BotClock.now());
            shopper.arrived(BotClock.now());
        }
    }


    @Test
    void aBareHandedBotWithAFullBagSpendsAllHisMesosOnAClaw() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.ASSASSIN, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            int claw = 1472000;
            Mockito.when(shop.getItems()).thenReturn(java.util.List.of(new server.ShopItem((short) 1000, claw, 3000, 0)));
            Mockito.doAnswer(i -> {
                s.bot.getInventory(InventoryType.EQUIP).addItem(ii.getEquipById(claw));
                s.bot.gainMeso(-3000, false);
                return null;
            }).when(shop).buy(Mockito.any(Client.class), Mockito.anyShort(), Mockito.anyInt(), Mockito.anyShort());
            Mockito.doAnswer(i -> {
                short slot = i.getArgument(2);
                s.bot.getInventory(InventoryType.EQUIP).removeSlot(slot);
                return null;
            }).when(shop).sell(Mockito.any(Client.class), Mockito.any(InventoryType.class), Mockito.anyShort(), Mockito.anyShort());
            int[] n = s.natives.get(0);
            s.mob(n[0], n[1], n[2]);
            bare(s);
            for (int i = 0; i < 96; i++) {
                s.bot.getInventory(InventoryType.EQUIP).addItem(ii.getEquipById(1302000));
            }
            assertTrue(s.bot.getInventory(InventoryType.EQUIP).isFull());
            s.bot.gainMeso(4_000 - s.bot.getMeso(), false);

            runShopper(s);

            assertEquals(claw, s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId(), "claw bought and worn");
            assertEquals(1_000, s.bot.getMeso());
        }
    }

    @Test
    void gearSoldOnlyInAnotherTownIsATripThere() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.MAGICIAN, 8)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now());
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            int wand = 1372005;
            Shop perion = Mockito.mock(Shop.class);
            Mockito.when(perion.getNpcId()).thenReturn(1022002);
            Mockito.when(perion.getItems()).thenReturn(java.util.List.of(new server.ShopItem((short) 1000, wand, 2000, 0)));
            ShopFactory sf = ShopFactory.getInstance();
            Mockito.when(sf.getShopForNPC(Mockito.anyInt())).thenReturn(null);
            Mockito.when(sf.getShopForNPC(1022002)).thenReturn(perion);
            Mockito.doAnswer(i -> {
                s.bot.getInventory(InventoryType.EQUIP).addItem(ii.getEquipById(wand));
                s.bot.gainMeso(-2000, false);
                return null;
            }).when(perion).buy(Mockito.any(Client.class), Mockito.anyShort(), Mockito.anyInt(), Mockito.anyShort());
            s.bot.getInventory(InventoryType.EQUIPPED).removeSlot((short) -11);
            for (short slot = 1; slot <= 96; slot++) {
                s.bot.getInventory(InventoryType.EQUIP).removeSlot(slot);
            }
            Equip sword = (Equip) ii.getEquipById(1302000);
            sword.setPosition((short) -11);
            s.bot.getInventory(InventoryType.EQUIPPED).addItemFromDB(sword);
            s.bot.gainMeso(50_000 - s.bot.getMeso(), false);
            s.warp(s.bot, s.map, s.map.getPortal(0).getPosition());
            s.self.leader = null;
            s.self.solo.off = true;
            s.bot.setMapTransitionComplete();
            BotTravelMap.route(100000000, 102000000, true);
            BotTravelMap.route(102000000, 100000000, true);

            assertTrue(s.run(300_000, () -> s.bot.getMapId() == 102000000), "never travelled to Perion");
            assertTrue(s.run(300_000, () -> s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId() == wand), "no wand bought in Perion");
            assertTrue(s.run(300_000, () -> s.bot.getMapId() == 100000000), "never came back");
            assertEquals(48_000, s.bot.getMeso());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void aFieldBotOutOfPotionsWalksToTheTownShopAndBack() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now());
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            Shop pharmacy = Mockito.mock(Shop.class);
            Mockito.when(pharmacy.getNpcId()).thenReturn(1011100);
            Mockito.when(pharmacy.getItems()).thenReturn(java.util.List.of(new server.ShopItem((short) 1000, 2000002, ii.getPrice(2000002, 1), 0)));
            ShopFactory sf = ShopFactory.getInstance();
            Mockito.when(sf.getShopForNPC(Mockito.anyInt())).thenReturn(null);
            Mockito.when(sf.getShopForNPC(1011100)).thenReturn(pharmacy);
            Mockito.doAnswer(i -> {
                short qty = i.getArgument(3);
                s.bot.getInventory(InventoryType.USE).addItem(new Item(2000002, (short) 0, qty));
                s.bot.gainMeso(-ii.getPrice(2000002, 1) * qty, false);
                return null;
            }).when(pharmacy).buy(Mockito.any(Client.class), Mockito.anyShort(), Mockito.anyInt(), Mockito.anyShort());
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            s.bot.gainMeso(50_000 - s.bot.getMeso(), false);
            int[] n = s.natives.get(0);
            s.warp(s.bot, s.map, new Point(n[1], n[2]));
            s.self.leader = null;
            s.self.solo.off = true;
            s.bot.setMapTransitionComplete();
            BotTravelMap.route(100020000, 100000102, true);
            BotTravelMap.route(100000102, 100020000, true);

            assertTrue(s.run(300_000, () -> s.bot.getMapId() == 100000102), "never went to the shop's map");
            assertTrue(s.run(300_000, () -> BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP) > 0), "no potions bought");
            assertTrue(s.run(300_000, () -> s.bot.getMapId() == 100020000), "never came back");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }


    @Test
    void aFullUseTabOfKeepersIsSoldDownOnTheVisitSoLootFitsAgain() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            Mockito.doAnswer(i -> {
                InventoryType t = i.getArgument(1);
                short slot = i.getArgument(2);
                s.bot.getInventory(t).removeSlot(slot);
                return null;
            }).when(shop).sell(Mockito.any(Client.class), Mockito.any(InventoryType.class), Mockito.anyShort(), Mockito.anyShort());
            int[] n = s.natives.get(0);
            s.mob(n[0], n[1], n[2]);
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            for (int i = 0; i < use.getSlotLimit(); i++) {
                use.addItem(new Item(2070000, (short) 0, (short) 1));
            }
            assertTrue(use.isFull());
            for (short slot = 1; slot <= 96; slot++) {
                s.bot.getInventory(InventoryType.EQUIP).removeSlot(slot);
            }
            assertTrue(BotSupply.sellList(s.bot).isEmpty(), "setup: the bag holds sellable junk");

            runShopper(s);

            assertTrue(use.getNumFreeSlot() >= BotSupply.ROOM / 2, "free " + use.getNumFreeSlot());
        }
    }

    @Test
    void aBotThatBurnsMoreThanOneBagIsNotSentBackEveryMinute() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            s.bot.gainMeso(50_000_000, false);
            BotShop shopper = s.self.shopper;
            int burn = BotShopData.carry(s.bot) / 4;
            for (int i = 0; i < 2 * burn; i++) {
                shopper.drank(1, 0);
            }
            BotClock.advance(100);
            assertTrue(shopper.start(s.bot, s.owner, BotClock.now(), shop, new Point(0, 0), false));
            shopper.arrived(BotClock.now());
            for (int i = 0; i < 600 && shopper.running(); i++) {
                BotClock.advance(100);
                shopper.tick(s.bot, s.owner, BotClock.now());
            }
            assertFalse(shopper.running());
            int stocked = BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP);
            assertTrue(stocked >= BotShopData.carry(s.bot) - 1, "one run fills the bag: " + stocked);
            BotClock.advance(61_000);
            for (int i = 0; i < burn; i++) {
                shopper.drank(1, 0);
            }
            short hpSlot = BotShopData.uses(s.bot).stream().filter(u -> u.kind() == BotShopData.Kind.HP).findFirst().orElseThrow().slot();
            InventoryManipulator.removeById(s.bot.getClient(), InventoryType.USE, use.getItem(hpSlot).getItemId(), burn, false, false);
            int left = BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP);
            assertTrue(left >= shopper.reserve(), "a minute of burn out of a full bag: " + left + " held, reserve " + shopper.reserve());
        }
    }
}
