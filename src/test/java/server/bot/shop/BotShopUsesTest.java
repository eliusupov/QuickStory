package server.bot.shop;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.SQLException;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotShopUsesTest {
    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
    }

    @Test
    void oneLockedPassListsTheSameUsesInSlotOrder() {
        Inventory inv = new Inventory(null, InventoryType.USE, (byte) 24);
        inv.addItemFromDB(new Item(2000000, (short) 7, (short) 5));
        inv.addItemFromDB(new Item(2000001, (short) 2, (short) 9));
        inv.addItemFromDB(new Item(2000003, (short) 20, (short) 1));
        Character bot = Mockito.mock(Character.class);
        Mockito.when(bot.getInventory(InventoryType.USE)).thenReturn(inv);
        List<BotShopData.Use> old = new ArrayList<>();
        for (short s = 1; s <= inv.getSlotLimit(); s++) {
            Item it = inv.getItem(s);
            if (it != null) {
                old.add(new BotShopData.Use(s, it.getQuantity(), BotShopData.kind(it.getItemId())));
            }
        }
        assertEquals(3, old.size());
        assertEquals(old, BotShopData.uses(bot));
    }
}
