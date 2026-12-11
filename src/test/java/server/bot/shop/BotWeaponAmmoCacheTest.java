package server.bot.shop;

import client.Character;
import client.Job;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotWeaponAmmoCacheTest {
    private static final int[] WEAPONS = {1452000, 1472000, 1492000, 1302000};
    private static final Job[] JOBS = {Job.BOWMAN, Job.ASSASSIN, Job.GUNSLINGER, Job.WARRIOR};
    private static final int[] AMMO = {2060000, 2061000, 2070000, 2070005, 2330000, 2000000, 4000000};

    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
    }

    private static Character bot(Inventory use, Inventory worn, Job job, int level) {
        Character bot = Mockito.mock(Character.class, Mockito.withSettings().stubOnly());
        Mockito.when(bot.getInventory(InventoryType.USE)).thenReturn(use);
        Mockito.when(bot.getInventory(InventoryType.EQUIPPED)).thenReturn(worn);
        Mockito.when(bot.getJob()).thenReturn(job);
        Mockito.when(bot.getLevel()).thenReturn(level);
        return bot;
    }

    @Test
    void weaponAndLowAmmoEqualTheUncachedPathAfterEveryRandomChange() {
        Random rnd = new Random(2005);
        int low = 0, ok = 0, armed = 0;
        for (int round = 0; round < 40; round++) {
            Inventory use = new Inventory(null, InventoryType.USE, (byte) 24);
            Inventory worn = new Inventory(null, InventoryType.EQUIPPED, (byte) 96);
            int j = rnd.nextInt(JOBS.length);
            Character bot = bot(use, worn, JOBS[j], 10 + rnd.nextInt(120));
            for (int step = 0; step < 80; step++) {
                short slot = (short) (1 + rnd.nextInt(26));
                short wslot = (short) (rnd.nextBoolean() ? -11 : -5 - rnd.nextInt(3));
                switch (rnd.nextInt(10)) {
                    case 0 -> use.addItem(new Item(AMMO[rnd.nextInt(AMMO.length)], (short) 0, (short) (1 + rnd.nextInt(800))));
                    case 1 -> use.removeSlot(slot);
                    case 2 -> use.removeItem(slot, (short) (1 + rnd.nextInt(300)), rnd.nextBoolean());
                    case 3 -> use.move(slot, (short) (1 + rnd.nextInt(26)), (short) 800);
                    case 4 -> {
                        Item it = use.getItem(slot);
                        if (it != null) {
                            it.setQuantity((short) rnd.nextInt(900));
                        }
                    }
                    case 5 -> use.setSlotLimit(rnd.nextInt(3) == 0 ? 8 + rnd.nextInt(17) : use.getSlotLimit());
                    case 6, 7 -> worn.addItemFromDB(new Item(WEAPONS[rnd.nextInt(WEAPONS.length)], wslot, (short) 1));
                    case 8 -> worn.removeSlot(wslot);
                    default -> worn.move(wslot, (short) (rnd.nextBoolean() ? -11 : -6), (short) 1);
                }
                if (rnd.nextBoolean()) {
                    assertEquals(BotShopData.weaponIdUncached(bot), BotShopData.weaponId(bot), "weapon, round " + round + " step " + step);
                    boolean cached = BotShop.lowAmmo(bot);
                    assertEquals(BotShop.lowAmmoUncached(bot), cached, "ammo, round " + round + " step " + step);
                    low += cached ? 1 : 0;
                    ok += cached ? 0 : 1;
                    armed += BotShopData.weaponId(bot) / 10000 == 145 || BotShopData.weaponId(bot) / 10000 == 147 || BotShopData.weaponId(bot) / 10000 == 149 ? 1 : 0;
                }
            }
        }
        assertTrue(low > 20 && ok > 20 && armed > 100, "the walk reaches both answers: low " + low + " ok " + ok + " armed " + armed);
    }

    @Test
    void useItemsAreTheListInOrderAfterEveryChange() {
        Random rnd = new Random(1);
        Inventory use = new Inventory(null, InventoryType.USE, (byte) 24);
        Character bot = bot(use, new Inventory(null, InventoryType.EQUIPPED, (byte) 96), Job.BOWMAN, 50);
        for (int step = 0; step < 300; step++) {
            short slot = (short) (1 + rnd.nextInt(26));
            switch (rnd.nextInt(4)) {
                case 0 -> use.addItem(new Item(AMMO[rnd.nextInt(AMMO.length)], (short) 0, (short) (1 + rnd.nextInt(80))));
                case 1 -> use.removeSlot(slot);
                case 2 -> use.move(slot, (short) (1 + rnd.nextInt(26)), (short) 800);
                default -> use.addItemFromDB(new Item(AMMO[rnd.nextInt(AMMO.length)], slot, (short) 3));
            }
            assertEquals(new ArrayList<>(use.list()), List.of(BotShopData.useItems(bot)), "step " + step);
        }
    }

    @Test
    void microMeasure() {
        Inventory use = new Inventory(null, InventoryType.USE, (byte) 96);
        for (int i = 0; i < 60; i++) {
            use.addItem(new Item(AMMO[i % AMMO.length], (short) 0, (short) 500));
        }
        Inventory worn = new Inventory(null, InventoryType.EQUIPPED, (byte) 96);
        worn.addItemFromDB(new Item(1452000, (short) -11, (short) 1));
        Character bot = bot(use, worn, Job.BOWMAN, 50);
        int n = 200_000;
        long sink = 0;
        for (int i = 0; i < n; i++) {
            sink += (BotShop.lowAmmoUncached(bot) ? 1 : 0) + (BotShop.lowAmmo(bot) ? 1 : 0);
        }
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += BotShop.lowAmmoUncached(bot) ? 1 : 0;
        }
        long t1 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += BotShop.lowAmmo(bot) ? 1 : 0;
        }
        long t2 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += BotShopData.weaponIdUncached(bot);
        }
        long t3 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += BotShopData.weaponId(bot);
        }
        long t4 = System.nanoTime();
        System.out.println("AMMO-MICRO lowAmmo old " + (t1 - t0) / n + " ns, new " + (t2 - t1) / n + " ns; weaponId old " + (t3 - t2) / n + " ns, new " + (t4 - t3) / n + " ns, 60 stacks (" + sink + ")");
    }
}
