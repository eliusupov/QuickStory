package server.bot.shop;

import client.Client;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.brain.BotData;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A first-job pirate planned as a Gunslinger keeps the 1000 bullets his job advance gave him through the shop visit that swaps the knuckle for the Pistol: live pirates sold them all and then stood at snails with nothing to shoot. */
@Tag("sim")
class BotGunAmmoSimTest {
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
    void aShopVisitThatSwapsInThePistolKeepsTheBullets() throws Exception {
        int id = 0;
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.PIRATE, 10)) {
            id = s.bot.getId();
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            Mockito.doAnswer(i -> {
                Client c = i.getArgument(0);
                short slot = i.getArgument(2);
                c.getPlayer().getInventory(i.<InventoryType>getArgument(1)).removeSlot(slot);
                return null;
            }).when(shop).sell(Mockito.any(Client.class), Mockito.any(InventoryType.class), Mockito.anyShort(), Mockito.anyShort());
            s.bot.getInventory(InventoryType.EQUIP).addItem(ItemInformationProvider.getInstance().getEquipById(1492000));
            BotData.notes(s.bot.getId(), "plan: 500 520 521 522\n");
            s.bot.gainMeso(5000, false);
            assertEquals(1482000, s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId(), "setup: the knuckle is worn, the Pistol in the bag");
            BotShop shopper = s.self.shopper;
            assertTrue(shopper.start(s.bot, s.owner, BotClock.now(), shop, new Point(0, 0), false));
            shopper.arrived(BotClock.now());
            for (int i = 0; i < 600 && shopper.running(); i++) {
                BotClock.advance(100);
                shopper.tick(s.bot, s.owner, BotClock.now());
            }
            assertEquals(1492000, s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId(), "the Pistol is on");
            assertEquals(1000, s.bot.getInventory(InventoryType.USE).countById(2330000), "the bullets were sold");
        } finally {
            BotData.notes(id, "");
        }
    }

    /** Live: ~75 pistol pirates had no bullet left; the visit bought only kinds already in the bag, so none, and they stood at snails. */
    @Test
    void aGunnerWithNoBulletsBuysSome() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.PIRATE, 10)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            s.bot.getInventory(InventoryType.EQUIPPED).removeSlot((short) -11);
            Item pistol = ItemInformationProvider.getInstance().getEquipById(1492000);
            pistol.setPosition((short) -11);
            s.bot.getInventory(InventoryType.EQUIPPED).addItemFromDB(pistol);
            for (Item it : new java.util.ArrayList<>(s.bot.getInventory(InventoryType.USE).list())) {
                if (it.getItemId() / 10000 == 233) {
                    s.bot.getInventory(InventoryType.USE).removeSlot(it.getPosition());
                }
            }
            Mockito.when(shop.getItems()).thenReturn(java.util.List.of(new ShopItem((short) 1, 2000000, 50, 0), new ShopItem((short) 1, 2330000, 600, 0)));
            var wants = BotShop.ammo(s.bot, shop);
            assertTrue(wants.stream().anyMatch(w -> w.itemId() == 2330000 && w.qty() > 0), "no bullets wanted: " + wants);
        }
    }
}
