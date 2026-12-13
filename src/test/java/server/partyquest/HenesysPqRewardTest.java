package server.partyquest;

import org.junit.jupiter.api.Test;
import server.ItemInformationProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HenesysPqRewardTest {
    @Test
    void theRollIsMostlyPotionsAndMesosSometimesGearRarelyAScroll() {
        Map<HenesysPqReward.Kind, Integer> n = new EnumMap<>(HenesysPqReward.Kind.class);
        Random rnd = new Random(1);
        for (int i = 0; i < 100_000; i++) {
            n.merge(HenesysPqReward.roll(rnd), 1, Integer::sum);
        }
        assertEquals(40_000, n.get(HenesysPqReward.Kind.POTIONS), 1000);
        assertEquals(30_000, n.get(HenesysPqReward.Kind.MESOS), 1000);
        assertEquals(22_000, n.get(HenesysPqReward.Kind.GEAR), 1000);
        assertEquals(8_000, n.get(HenesysPqReward.Kind.SCROLL), 1000);
    }

    /** Each class (and the Beginner) has monster-dropped level 10-20 gear of its own, and nothing else, in the seed drop table. */
    @Test
    void theGearIsLevelTenToTwentyOfHisClass() throws Exception {
        ItemInformationProvider ii;
        try (var db = org.mockito.Mockito.mockStatic(tools.DatabaseConnection.class)) { // the item data loads one DB table: no rows here
            db.when(tools.DatabaseConnection::getConnection).thenAnswer(i -> org.mockito.Mockito.mock(java.sql.Connection.class, org.mockito.Mockito.RETURNS_DEEP_STUBS));
            ii = ItemInformationProvider.getInstance();
        }
        assertEquals(1, HenesysPqReward.classBit(110));
        assertEquals(2, HenesysPqReward.classBit(230));
        assertEquals(16, HenesysPqReward.classBit(520));
        assertEquals(0, HenesysPqReward.classBit(0));
        String sql = Files.readString(Path.of("src", "main", "resources", "db", "data", "152-drop-data.sql"));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\((\\d+), (1\\d{6}), ").matcher(sql);
        java.util.Set<Integer> pool = new java.util.TreeSet<>();
        while (m.find()) {
            pool.add(Integer.parseInt(m.group(2)));
        }
        for (int bit : new int[]{0, 1, 2, 4, 8, 16}) {
            List<Integer> g = HenesysPqReward.gear(bit, List.copyOf(pool), ii);
            assertTrue(g.size() >= 3, "class " + bit + ": " + g);
            for (int id : g) {
                int lv = ii.getEquipLevelReq(id), req = ii.getEquipStats(id).get("reqJob");
                assertTrue(lv >= 10 && lv <= 20, id + " level " + lv);
                assertTrue(bit == 0 ? req == 0 : (req & bit) != 0, id + " reqJob " + req);
            }
        }
    }

    @Test
    void toryGivesThisPrizeAndOneHatForTwentyCakes() throws Exception {
        String tory = Files.readString(Path.of("scripts", "npc", "1012112.js"));
        assertEquals(2, tory.split("Java.type\\('server.partyquest.HenesysPqReward'\\).give\\(cm.getPlayer\\(\\)\\)", -1).length - 1);
        assertFalse(tory.contains("giveEventReward"));
        assertTrue(tory.contains("cm.gainItem(1002798, 1);"));
    }
}
