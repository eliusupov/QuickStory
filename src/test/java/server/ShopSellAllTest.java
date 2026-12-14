package server;

import client.inventory.Item;
import constants.inventory.ItemConstants;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tools.DatabaseConnection;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShopSellAllTest {
    private static ItemInformationProvider ii;

    @BeforeAll
    static void boot() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ii = ItemInformationProvider.getInstance();
        }
    }

    @Test
    void sellsPlainItemsAndKeepsLockedStarsCashAndMismatches() {
        Item potion = new Item(2000000, (short) 1, (short) 50);
        assertTrue(Shop.sellAllTakes(ii, potion, 2000000));
        assertFalse(Shop.sellAllTakes(ii, potion, 2000001), "item moved since the confirm");

        Item locked = new Item(2000000, (short) 2, (short) 50);
        locked.setFlag(ItemConstants.LOCK);
        assertFalse(Shop.sellAllTakes(ii, locked, 2000000));

        assertFalse(Shop.sellAllTakes(ii, new Item(2070000, (short) 3, (short) 500), 2070000), "stars");
        assertFalse(Shop.sellAllTakes(ii, new Item(2330000, (short) 4, (short) 500), 2330000), "bullets");
        assertFalse(Shop.sellAllTakes(ii, new Item(5000000, (short) 1, (short) 1), 5000000), "cash");
        assertFalse(Shop.sellAllTakes(ii, null, 2000000));
    }
}
