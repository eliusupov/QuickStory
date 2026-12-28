package server.bot.shop;

import constants.inventory.ItemConstants;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotItemsTest {
    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
        BotTradeParse.parse("S> ilbis 8m", true);
    }

    private static final int TULCUS_DEX = 2040027;
    private static final int DEF = 2040000;

    @BeforeEach
    void sold() {
        BotItems.sold(Set.of(TULCUS_DEX, DEF));
    }

    @Test
    void cachedDefScrollFlagMatchesTheDirectCompute() {
        for (int id : new int[]{TULCUS_DEX, DEF, 2040003, 2000000}) {
            boolean direct = BotItems.defScroll(id);
            assertTrue(BotItems.exists(id) == BotItems.exists(id));
            assertTrue(direct == BotItems.defScroll(id));
            assertTrue(!direct || !BotItems.exists(id));
        }
    }

    @Test
    void anNpcSoldStatScrollIsAllowedAndADefScrollNever() {
        assertTrue(BotItems.exists(TULCUS_DEX));
        assertNotNull(BotScrolls.scroll(TULCUS_DEX));
        assertFalse(BotItems.exists(DEF));
        assertNull(BotScrolls.scroll(DEF));
        assertFalse(BotItems.exists(2040003));
    }

    @Test
    void whatAddsNoDamageCountsZero() {
        for (String k : new String[]{"PDD", "MDD", "MHP", "MMP", "EVA", "Speed", "Jump"}) {
            assertTrue(BotItems.useless(k), k);
        }
        for (String k : new String[]{"PAD", "MAD", "STR", "DEX", "INT", "LUK", "ACC"}) {
            assertFalse(BotItems.useless(k), k);
        }
    }

    @Test
    void removedItemsAreNeverPlannedWantedOrParsed() {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        Set<Integer> lexScrolls = BotTradeParse.scrolls(null, null, 0, true);
        lexScrolls.addAll(BotTradeParse.scrolls(null, null, 0, false));
        BotOrders.Target any = new BotOrders.Target(Set.of(), BotOrders.Cat.SCROLL, 0, 0, 0, null);
        for (int id : ItemConstants.ITEMS_TO_FILTER_OUT) {
            if (id == TULCUS_DEX) {
                continue;
            }
            assertFalse(BotItems.exists(id));
            assertNull(BotScrolls.scroll(id), "scroll plan " + id);
            assertFalse(lexScrolls.contains(id), "lexicon " + id);
            assertFalse(any.fits(id), "want " + id);
            assertFalse(new BotOrders.Target(Set.of(id), BotOrders.Cat.NONE, 0, 0, 0, "").fits(id), "want by id " + id);
            String name = ii.getName(id);
            if (name != null) {
                BotTradeParse.parse("S> " + name + " 1m", true).forEach(o -> assertFalse(o.target().ids().contains(id), "parsed " + name));
            }
        }
        assertTrue(BotItems.exists(2040801));
    }

    @Test
    void aScrollPlanNeverUsesOrBuysARemovedScroll() {
        Map<Integer, Integer> owned = new HashMap<>();
        Map<Integer, Long> price = new HashMap<>();
        for (int id : ItemConstants.ITEMS_TO_FILTER_OUT) {
            if (id == TULCUS_DEX) {
                continue;
            }
            owned.put(id, 3);
            price.put(id, 1000L);
        }
        owned.put(2040821, 3);
        price.put(2040821, 1000L);
        BotScrolls.Market mk = new BotScrolls.Market(owned, price, 1_000_000_000L, 5, BotScrolls::scroll, BotScrolls::scrollFits);
        Random rng = new Random(7);
        int steps = 0;
        int[] weapons = {1472000, 1302000, 1382000, 1452000, 1492000};
        for (int n = 0; n < 200; n++) {
            int w = weapons[rng.nextInt(weapons.length)];
            var me = new BotGear.Me(100 * (1 + rng.nextInt(5)) + 10, 30 + rng.nextInt(70), 0, w, 5, 10, new BotGear.Stats(40, 40, 40, 40, 30, 30, 0, 0, 0, 0), List.of(new BotGear.Mob(70, 20, 20, 0, 100, 100, 0)), 100 * (1 + rng.nextInt(5)) + 10, n);
            var weapon = new BotGear.Piece(w, -11, new BotGear.Stats(0, 0, 0, 0, 20, 0, 0, 0, 0, 0), 7, 0, 100_000, 0, false, null);
            var glove = new BotGear.Piece(1082002, -8, new BotGear.Stats(0, 0, 0, 0, 0, 0, 5, 0, 0, 0), 5, 0, 10_000, 0, false, null);
            for (BotGear.Dials play : List.of(BotGear.Dials.CAREFUL, BotGear.Dials.MID, BotGear.Dials.BOLD)) {
                var plan = BotScrolls.plan(me, List.of(weapon, glove), mk, play);
                plan.forEach(st -> assertTrue(BotItems.exists(st.scroll()), "plan " + st));
                steps += plan.size();
            }
        }
        assertTrue(steps > 0, "the plans used nothing, the check proved nothing");
    }
}
