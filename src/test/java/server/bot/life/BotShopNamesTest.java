package server.bot.life;

import client.Character;
import client.Job;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.shop.BotTrade;
import server.bot.shop.BotTrade.Priced;
import tools.DatabaseConnection;

import java.sql.SQLException;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotShopNamesTest {
    static ItemInformationProvider ii;

    @BeforeAll
    static void bootItemData() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ii = ItemInformationProvider.getInstance();
        }
    }

    private static Priced line(int id, long price) {
        return new Priced(new Item(id, (short) 0, (short) 1), price);
    }

    private static String title(BotTrade.Trader t, long seed, Priced... stock) {
        return BotShopNames.fromStock(t, new Random(seed), List.of(stock), ii);
    }

    @Test
    void tagsAreTheShortNamesPlayersWrote() {
        assertEquals("Wolbi stars", BotShopNames.tag(2070001, ii));
        assertEquals("Gloves ATT 60%", BotShopNames.tag(2040826, ii));
        assertEquals("Gloves ATT 100%", BotShopNames.tag(2040830, ii), "percent in the name");
        assertEquals("Gloves ATT 10%", BotShopNames.tag(2040805, ii), "percent from the scroll's success");
        assertEquals("pots", BotShopNames.tag(2000000, ii));
    }

    @Test
    void starsAndScrollsTitleNamesBothAndFits() {
        for (BotTrade.Trader tr : BotTrade.Trader.values()) {
            for (long seed = 0; seed < 50; seed++) {
                String s = title(tr, seed, line(2070001, 900_000), line(2040826, 400_000), line(2000000, 1_000));
                assertTrue(s.startsWith("Wolbi stars") && s.contains("Gloves ATT 60%"), s);
                assertTrue(s.length() <= BotShopNames.MAX_LEN, s);
                assertTrue(isOk(s), s);
            }
        }
    }

    @Test
    void dearestKindsComeFirstAndOverflowIsDropped() {
        String s = title(BotTrade.Trader.FAIR, 3, line(2000000, 1_000), line(2070001, 900_000), line(2040826, 400_000), line(2070002, 800_000));
        assertTrue(s.length() <= BotShopNames.MAX_LEN && s.startsWith("Wolbi stars"), s);
    }

    @Test
    void nothingNamableFallsBackToTheOldList() {
        assertNull(title(BotTrade.Trader.FAIR, 1));
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getName()).thenReturn("Bob");
        Mockito.when(c.getJob()).thenReturn(Job.FP_MAGE);
        assertTrue(isOk(BotShopNames.pick(c, new Random(1), List.of())));
    }

    @Test
    void titlesAreAsciiAndFit() {
        for (String t : BotShopNames.TITLES) {
            assertTrue(isOk(t), t);
        }
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getName()).thenReturn("Stephanie1234");
        Mockito.when(c.getJob()).thenReturn(Job.FP_MAGE);
        Random rng = new Random(1);
        for (int i = 0; i < 5000; i++) {
            String t = BotShopNames.pick(c, rng);
            assertTrue(isOk(t), t);
        }
    }

    private static boolean isOk(String t) {
        return !t.isBlank() && t.length() <= BotShopNames.MAX_LEN && t.chars().allMatch(ch -> ch >= 32 && ch < 127);
    }
}
