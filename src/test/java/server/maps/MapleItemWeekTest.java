package server.maps;

import config.YamlConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapleItemWeekTest {
    private static final int MAPLE_CLAW = 1472030, GARNIER = 1472000;

    @BeforeAll
    static void init() {
        try (org.mockito.MockedStatic<tools.DatabaseConnection> db = org.mockito.Mockito.mockStatic(tools.DatabaseConnection.class, org.mockito.Mockito.RETURNS_DEEP_STUBS)) {
            server.ItemInformationProvider.getInstance(); // its constructor reads the DB
        }
    }

    @Test
    void mapleEquipsDropEveryOtherWeekFromSunday() {
        boolean was = YamlConfig.config.server.USE_MAPLE_ITEMS_EVERY_OTHER_WEEK;
        LocalDate sunday = LocalDate.of(2027, 1, 3);
        try {
            YamlConfig.config.server.USE_MAPLE_ITEMS_EVERY_OTHER_WEEK = true;
            for (int d = -7; d < 21; d++) {
                assertEquals(d >= 0 && d < 7 || d >= 14, MapleMap.mapleItemOff(MAPLE_CLAW, sunday.plusDays(d)), "day " + sunday.plusDays(d));
            }
            assertFalse(MapleMap.mapleItemOff(GARNIER, sunday), "other equips always drop");
            YamlConfig.config.server.USE_MAPLE_ITEMS_EVERY_OTHER_WEEK = false;
            assertFalse(MapleMap.mapleItemOff(MAPLE_CLAW, sunday), "flag off: always");
            assertTrue(was, "config.yaml has it on");
        } finally {
            YamlConfig.config.server.USE_MAPLE_ITEMS_EVERY_OTHER_WEEK = was;
        }
    }
}
