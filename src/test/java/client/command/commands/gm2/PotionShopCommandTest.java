package client.command.commands.gm2;

import client.Client;
import client.inventory.InventoryType;
import constants.inventory.ItemConstants;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import tools.DatabaseConnection;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PotionShopCommandTest {
    private static final Path DATA = Path.of("src", "main", "resources", "db", "data");
    private static final Pattern POTION_ROW = Pattern.compile("SELECT 9000070, (\\d+), (\\d+), 0, (\\d+) WHERE");
    private static final Pattern BASE_ROW = Pattern.compile("\\((\\d+), (\\d+), (\\d+), \\d+, \\d+\\)");
    // Shops that are not regular NPC shops: debug 1337, GM event 9999992-9999999, Inkwell, Tulcus, this shop.
    private static final Set<Integer> CUSTOM = Set.of(1337, 9000069, 1052104, 9000070);

    @BeforeAll
    static void bootItemDataWithoutTheUnrelatedMonsterCardDatabaseCache() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
    }

    private static Map<Integer, Integer> potionRows() throws Exception {
        Map<Integer, Integer> rows = new HashMap<>();
        Matcher m = POTION_ROW.matcher(Files.readString(DATA.resolve("191-potion-shop.sql")));
        while (m.find()) {
            assertEquals(null, rows.put(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))));
        }
        Matcher u = java.util.regex.Pattern.compile("price = (\\d+) WHERE shopid = 9000070 AND itemid = (\\d+)").matcher(Files.readString(DATA.resolve("194-round-shop-prices.sql")));
        while (u.find()) {
            rows.replace(Integer.parseInt(u.group(2)), Integer.parseInt(u.group(1)));
        }
        return rows;
    }

    @Test
    void commandOpensThePotionShop() {
        Client client = mock(Client.class);
        ShopFactory factory = mock(ShopFactory.class);
        Shop shop = mock(Shop.class);
        when(factory.getShop(PotionShopCommand.POTION_SHOP_ID)).thenReturn(shop);

        try (MockedStatic<ShopFactory> shops = Mockito.mockStatic(ShopFactory.class)) {
            shops.when(ShopFactory::getInstance).thenReturn(factory);
            new PotionShopCommand().execute(client, new String[0]);
        }

        verify(shop).sendShop(client);
    }

    @Test
    void everyListedItemExistsAndIsAUseItem() throws Exception {
        Map<Integer, Integer> rows = potionRows();
        assertTrue(rows.size() > 80);
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (Map.Entry<Integer, Integer> row : rows.entrySet()) {
            int id = row.getKey();
            assertNotNull(ii.getName(id), "no v84 name for " + id);
            assertEquals(InventoryType.USE, ItemConstants.getInventoryType(id), "not USE: " + id);
            assertTrue(row.getValue() > 0);
        }
    }

    @Test
    void npcSoldItemsCostWhatMostStoresChargeAndTheRestAreNotNpcSold() throws Exception {
        Map<Integer, Map<Integer, Integer>> seen = new HashMap<>();
        Matcher m = BASE_ROW.matcher(Files.readString(DATA.resolve("102-shopitems-data.sql")));
        while (m.find()) {
            int shop = Integer.parseInt(m.group(1));
            if (CUSTOM.contains(shop) || shop >= 9999990) {
                continue;
            }
            seen.computeIfAbsent(Integer.parseInt(m.group(2)), k -> new HashMap<>()).merge(Integer.parseInt(m.group(3)), 1, Integer::sum);
        }
        Map<Integer, Integer> lowest = new HashMap<>(); // the usual price: what most stores charge, the higher on a tie (Blue Potion 200)
        seen.forEach((id, prices) -> lowest.put(id, prices.entrySet().stream()
                .max(java.util.Comparator.<Map.Entry<Integer, Integer>>comparingInt(Map.Entry::getValue).thenComparingInt(Map.Entry::getKey)).get().getKey()));

        int npcSold = 0;
        for (Map.Entry<Integer, Integer> row : potionRows().entrySet()) {
            Integer npc = lowest.get(row.getKey());
            if (npc != null) {
                assertEquals(npc, row.getValue(), "NPC price for " + row.getKey());
                npcSold++;
            }
        }
        assertTrue(npcSold >= 60);
        assertFalse(lowest.containsKey(2000005) || lowest.containsKey(2000004));
    }
}
