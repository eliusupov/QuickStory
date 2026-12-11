package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.Storage;
import server.bot.BotClock;
import server.bot.BotSim;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G7: a jammed bag keeps its valuables in storage at the NPC's fee, sells the junk to the NPC and leaves the sellables for the store. */
@Tag("sim")
class BotStorageSimTest {
    static final int KEEPER = 1012009, FEE = 100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void reset() {
        BotStorage.keeper = BotStorage::find;
    }

    /** Plain etc items: the first n ids are the valuables, the next m the junk. */
    static List<Integer> ids(int from, int n) {
        List<Integer> out = new ArrayList<>();
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (int id = 4000000 + from; id < 4032000 && out.size() < n; id++) {
            if (ii.getName(id) != null && constants.inventory.ItemConstants.getInventoryType(id) == InventoryType.ETC && !ii.isQuestItem(id) && !ii.isPartyQuestItem(id)) {
                out.add(id);
            }
        }
        return out;
    }

    static List<Integer> valuables = List.of();

    static BotValue.Fate fateOf(int id) {
        return valuables.contains(id) ? BotValue.Fate.KEEP : BotValue.Fate.SELL;
    }

    @Test
    void aFullBagStoresItsValuablesSellsTheJunkAndKeepsTheRestForTheStall() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotValue> value = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            List<Integer> sold = new ArrayList<>();
            Mockito.doAnswer(i -> {
                Client c = i.getArgument(0);
                short slot = i.getArgument(2);
                Item it = c.getPlayer().getInventory(i.<InventoryType>getArgument(1)).getItem(slot);
                sold.add(it.getItemId());
                c.getPlayer().getInventory(i.<InventoryType>getArgument(1)).removeSlot(slot);
                return null;
            }).when(shop).sell(Mockito.any(Client.class), Mockito.any(InventoryType.class), Mockito.anyShort(), Mockito.anyShort());
            int[] n = s.natives.get(0);
            s.mob(n[0], n[1], n[2]);

            List<Item> stored = new ArrayList<>();
            Storage storage = Mockito.mock(Storage.class);
            Mockito.when(storage.getStoreFee()).thenReturn(FEE);
            Mockito.when(storage.getItems()).thenAnswer(i -> stored);
            Mockito.when(storage.store(Mockito.any())).thenAnswer(i -> stored.add(i.getArgument(0)));
            var field = Character.class.getDeclaredField("storage");
            field.setAccessible(true);
            field.set(s.bot, storage);
            BotStorage.keeper = c -> KEEPER;
            value.when(() -> BotValue.fate(Mockito.any(), Mockito.any())).thenAnswer(i -> BotStorageSimTest.fateOf(i.<Item>getArgument(1).getItemId()));

            List<Integer> valuable = ids(0, 20), junk = ids(500, 4);
            assertTrue(valuable.size() == 20 && junk.size() == 4);
            valuables = valuable;
            Inventory etc = s.bot.getInventory(InventoryType.ETC);
            for (short slot = 1; slot <= etc.getSlotLimit(); slot++) {
                etc.removeSlot(slot);
            }
            etc.setSlotLimit(24);
            int fill = etc.getSlotLimit() - junk.size();
            valuable.subList(0, Math.min(fill, valuable.size())).forEach(id -> etc.addItem(new Item(id, (short) 0, (short) 1)));
            junk.forEach(id -> etc.addItem(new Item(id, (short) 0, (short) 1)));
            assertTrue(etc.getNumFreeSlot() < BotSupply.ROOM, "a jammed bag");
            s.bot.gainMeso(200_000, false);
            long mesos = s.bot.getMeso();

            BotShop shopper = s.self.shopper;
            assertTrue(shopper.start(s.bot, s.owner, BotClock.now(), shop, new Point(0, 0), false));
            shopper.arrived(BotClock.now());
            for (int i = 0; i < 600 && shopper.running(); i++) {
                BotClock.advance(100);
                shopper.tick(s.bot, s.owner, BotClock.now());
            }

            assertFalse(shopper.running());
            assertTrue(etc.getNumFreeSlot() >= BotSupply.ROOM, "the bag does not jam: free " + etc.getNumFreeSlot() + " stored " + stored.size() + " sold " + sold.size());
            assertFalse(stored.isEmpty(), "valuables went to storage");
            assertTrue(stored.stream().allMatch(it -> valuable.contains(it.getItemId())), "only valuables are stored");
            assertTrue(sold.stream().noneMatch(valuable::contains), "no valuable went to the NPC: " + sold);
            assertTrue(sold.containsAll(junk), "the junk went to the NPC");
            Mockito.verify(storage, Mockito.times(stored.size())).getStoreFee(); // each store paid the NPC's fee
            assertTrue(s.bot.getMeso() <= mesos - (long) FEE * stored.size());
            List<Integer> left = new ArrayList<>();
            etc.list().forEach(it -> left.add(it.getItemId()));
            assertTrue(BotEcon.forSale(s.bot).stream().map(Item::getItemId).anyMatch(left::contains), "what stays in the bag is listed for sale");
        }
    }
}
