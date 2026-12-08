package server.bot;

import client.Client;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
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
            int hpBefore = BotShop.count(BotShop.uses(s.bot), BotShop.Kind.HP);

            BotShop shopper = s.self.shopper;
            assertTrue(shopper.start(s.bot, s.owner, BotClock.now(), shop, new Point(0, 0), false));
            shopper.arrived(BotClock.now());
            for (int i = 0; i < 600 && shopper.running(); i++) {
                BotClock.advance(100);
                shopper.tick(s.bot, s.owner, BotClock.now());
            }

            assertFalse(shopper.running());
            assertEquals(0, s.bot.getInventory(InventoryType.ETC).countById(4000000), "junk sold");
            assertTrue(BotShop.count(BotShop.uses(s.bot), BotShop.Kind.HP) > hpBefore, "potions bought");
            assertEquals(worn.getWatk() + 20, ((Equip) s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11)).getWatk(), "upgrade worn");
        }
    }
}
