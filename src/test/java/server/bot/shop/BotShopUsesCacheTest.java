package server.bot.shop;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.SQLException;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class BotShopUsesCacheTest {
    private static final int[] IDS = {2000000, 2000001, 2000002, 2000003, 2010000, 2022000, 2040001, 2330000, 4000000};

    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
    }

    private static Character bot(Inventory inv) {
        Character bot = Mockito.mock(Character.class, Mockito.withSettings().stubOnly());
        Mockito.when(bot.getInventory(InventoryType.USE)).thenReturn(inv);
        return bot;
    }

    @Test
    void cachedUsesEqualAFreshScanAfterEveryRandomChange() {
        Random rnd = new Random(84);
        for (int round = 0; round < 40; round++) {
            Inventory inv = new Inventory(null, InventoryType.USE, (byte) 24);
            Character bot = bot(inv);
            for (int step = 0; step < 60; step++) {
                short slot = (short) (1 + rnd.nextInt(26));
                switch (rnd.nextInt(7)) {
                    case 0 -> inv.addItem(new Item(IDS[rnd.nextInt(IDS.length)], (short) 0, (short) (1 + rnd.nextInt(50))));
                    case 1 -> inv.addItemFromDB(new Item(IDS[rnd.nextInt(IDS.length)], slot, (short) (1 + rnd.nextInt(50))));
                    case 2 -> inv.removeSlot(slot);
                    case 3 -> inv.removeItem(slot, (short) (1 + rnd.nextInt(5)), rnd.nextBoolean());
                    case 4 -> inv.move(slot, (short) (1 + rnd.nextInt(26)), (short) 100);
                    case 5 -> {
                        Item it = inv.getItem(slot);
                        if (it != null) {
                            it.setQuantity((short) (1 + rnd.nextInt(90)));
                        }
                    }
                    default -> inv.setSlotLimit(rnd.nextInt(4) == 0 ? 8 + rnd.nextInt(17) : inv.getSlotLimit());
                }
                if (rnd.nextBoolean()) {
                    assertEquals(BotShopData.scanUses(bot), BotShopData.uses(bot), "round " + round + " step " + step);
                }
            }
            assertEquals(BotShopData.scanUses(bot), BotShopData.uses(bot));
        }
    }

    @Test
    void unchangedBagReusesTheScanAndAChangeDropsIt() {
        Inventory inv = new Inventory(null, InventoryType.USE, (byte) 24);
        inv.addItem(new Item(2000000, (short) 0, (short) 5));
        Character bot = bot(inv);
        var first = BotShopData.uses(bot);
        assertSame(first, BotShopData.uses(bot));
        inv.getItem((short) 1).setQuantity((short) 4);
        var second = BotShopData.uses(bot);
        assertEquals(4, second.get(0).qty());
        assertSame(second, BotShopData.uses(bot));
        inv.addItem(new Item(2000001, (short) 0, (short) 1));
        assertEquals(2, BotShopData.uses(bot).size());
    }

    @Test
    void microMeasure() {
        Inventory inv = new Inventory(null, InventoryType.USE, (byte) 96);
        for (int i = 0; i < 60; i++) {
            inv.addItem(new Item(IDS[i % IDS.length], (short) 0, (short) 5));
        }
        Character bot = bot(inv);
        int n = 200_000;
        long sink = 0;
        for (int i = 0; i < n; i++) {
            sink += BotShopData.scanUses(bot).size() + BotShopData.uses(bot).size();
        }
        long b0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += bot.getInventory(InventoryType.USE).getSlotLimit();
        }
        long base = (System.nanoTime() - b0) / n;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += BotShopData.scanUses(bot).size();
        }
        long t1 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += BotShopData.uses(bot).size();
        }
        long t2 = System.nanoTime();
        System.out.println("USES-MICRO scan " + ((t1 - t0) / n - base) + " ns, cached " + ((t2 - t1) / n - base) + " ns per call (mock lookup " + base + " ns removed), 60 stacks (" + sink + ")");
    }
}
