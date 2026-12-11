package server.bot.shop;

import client.inventory.Equip;
import client.inventory.Item;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Owner-reported value failures, on the real item index (live database, select only, so tagged eval; no BotSim, which mocks the database). */
@Tag("eval")
class BotWorthFailuresTest {
    private static final int WHITE = 2340000, CHAOS = 2049100, WORK_GLOVES = 1082002, BROWN_WORK_GLOVES = 1082149;

    /** The index is read once per JVM; later classes must see their own (empty) one. */
    @AfterEach
    void forgetTheRealIndex() throws Exception {
        for (String f : new String[]{"index", "placed"}) {
            java.lang.reflect.Field x = BotValue.class.getDeclaredField(f);
            x.setAccessible(true);
            x.set(null, null);
        }
        BotPrices.reset();
    }

    private static Equip equip(int id) {
        return (Equip) ItemInformationProvider.getInstance().getEquipById(id);
    }

    // ---- b. bSenpai: a white scroll bought at 4.5m ----

    /** No bot limit or quote for a White Scroll (2.5m at Inkwell) or a Chaos Scroll (1m) goes above the NPC price, whatever the farm value says. */
    @Test
    void neverPaysMoreForAScrollThanTheNpcSellsIt() throws Exception {
        try (MockedStatic<DatabaseConnection> db = realDb()) {
            Item white = new Item(WHITE, (short) 0, (short) 1);
            Item chaos = new Item(CHAOS, (short) 0, (short) 1);
            int job = client.Job.FIGHTER.getId();
            assertTrue(BotTrade.band(BotTrade.Trader.FAIR, BotTrade.REAL, white, job).ceil() <= 2_499_999, "the limit he can agree to");
            assertTrue(BotTrade.band(BotTrade.Trader.FAIR, BotTrade.REAL, chaos, job).ceil() <= 999_999);
            assertTrue(BotWorth.quote(white, null).high() <= 2_499_999);
            assertTrue(BotWorth.quote(chaos, null).high() <= 999_999);
        }
    }

    // ---- f. 3.8m work gloves ----

    /** Clean Brown Work Gloves never above 2.3m (fair about 570k); Work Gloves never above 99,999. */
    @Test
    void aCleanWorkGloveIsNeverQuotedAboveWhatTheNpcRouteCosts() throws Exception {
        try (MockedStatic<DatabaseConnection> db = realDb()) {
            BotWorth.Quote brown = BotWorth.quote(equip(BROWN_WORK_GLOVES), null);
            assertTrue(brown.low() >= 140_000, "low " + brown);
            assertTrue(brown.high() <= 2_300_000, "high " + brown);
            assertEquals(570_000, brown.fair(), 570_000 * 0.05, "fair " + brown);
            assertTrue(BotWorth.quote(equip(WORK_GLOVES), null).high() <= 99_999);
        }
    }

    /** What the live trade code calls: no trader type's ceiling for a clean Brown Work Gloves, White or Chaos goes over what Inkwell or the owner allows. */
    @Test
    void theLiveBandNeverGoesAboveTheRulings() throws Exception {
        try (MockedStatic<DatabaseConnection> db = realDb()) {
            int job = client.Job.FIGHTER.getId();
            Item brown = equip(BROWN_WORK_GLOVES);
            Item white = new Item(WHITE, (short) 0, (short) 1);
            Item chaos = new Item(CHAOS, (short) 0, (short) 1);
            for (BotTrade.Trader t : BotTrade.Trader.values()) {
                assertTrue(BotTrade.band(t, BotTrade.REAL, brown, job).ceil() <= 2_300_000, t + " brown " + BotTrade.band(t, BotTrade.REAL, brown, job));
                assertTrue(BotTrade.band(t, BotTrade.REAL, white, job).ceil() <= 2_499_999, t + " white");
                assertTrue(BotTrade.band(t, BotTrade.REAL, chaos, job).ceil() <= 999_999, t + " chaos");
            }
            for (Item it : new Item[]{brown, white, chaos}) {
                BotTrade.Band r = BotPrices.range(it);
                assertTrue(r.ceil() <= BotWorth.quote(it, null).high() && BotPrices.fair(it) == BotWorth.quote(it, null).fair(), "BotPrices reads BotWorth");
            }
        }
    }

    private static MockedStatic<DatabaseConnection> realDb() {
        MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class);
        db.when(DatabaseConnection::getConnection).thenAnswer(i -> DriverManager.getConnection("jdbc:mysql://localhost:3306/cosmic?useSSL=false&allowPublicKeyRetrieval=true", "root", "root"));
        return db;
    }
}
