package server.bot.shop;

import client.inventory.Equip;
import org.junit.jupiter.api.Test;
import server.ItemInformationProvider;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.maps.MapleMap;
import tools.DatabaseConnection;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotValueTest {
    @Test
    void aStoreClawMissingOnlyMinorStatsIsANearAlternative() {
        java.util.Map<String, Integer> store = java.util.Map.of("reqJob", 8, "reqLevel", 20, "reqDEX", 40, "reqLUK", 50, "PAD", 14, "tuc", 7);
        java.util.Map<String, Integer> drop = java.util.Map.of("reqJob", 8, "reqLevel", 20, "reqDEX", 40, "reqLUK", 50, "PAD", 14, "PDD", 1, "LUK", 1, "tuc", 7);
        assertTrue(BotValue.extra(store, drop) >= 1, "owner: a lv20 claw with +1 DEF +1 LUK asked 160k next to the store's 10k one");
        assertEquals(0, BotValue.extra(drop, store));
        assertEquals(-1, BotValue.extra(java.util.Map.of("reqJob", 8, "reqLevel", 20, "PAD", 13, "tuc", 7), drop), "less attack is no alternative");
        assertEquals(-1, BotValue.extra(java.util.Map.of("reqJob", 8, "reqLevel", 25, "PAD", 14, "tuc", 7), drop), "a higher requirement is no alternative");
        double near = BotWorth.rollPremium(store, 2);
        assertTrue(near > 1 && near < 1.5, "" + near);
    }

    @Test
    void dropMultiplierPinsEachClass() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class, Mockito.RETURNS_DEEP_STUBS)) {
            ItemInformationProvider.getInstance(); // its constructor reads the DB
        }
        assertEquals(0.75f, MapleMap.dropMultiplier(1472030, false, true), "Maple Claw");
        assertEquals(0.075f, MapleMap.dropMultiplier(1472030, true, true));
        assertEquals(1.5f, MapleMap.dropMultiplier(1472001, false, true));
        assertEquals(0.15f, MapleMap.dropMultiplier(1472001, true, true));
        assertEquals(1.5f, MapleMap.dropMultiplier(4000000, false, true));
        assertEquals(0.015f, MapleMap.dropMultiplier(4000000, false, false));
        assertEquals(0f, MapleMap.dropMultiplier(2060000, false, true), "arrows never drop");
        assertEquals(2f, MapleMap.dropMultiplier(2070000, false, true));
        assertEquals(0.2f, MapleMap.dropMultiplier(2070000, true, true));
        assertEquals(2.5f, MapleMap.dropMultiplier(2040501, false, true));
        assertEquals(0.25f, MapleMap.dropMultiplier(2040501, true, true));
        assertEquals(1f, MapleMap.dropMultiplier(2049100, false, true), "chaos 60%");
        assertEquals(2f, MapleMap.dropMultiplier(2290000, false, true));
        assertEquals(0.5f, MapleMap.dropMultiplier(2290000, true, true));
        assertEquals(4f, MapleMap.dropMultiplier(2380000, false, false), "monster card (ETC id): card rule overrides etc");
        assertEquals(1f, MapleMap.dropMultiplier(2380000, true, true));
        assertEquals(1f, MapleMap.dropMultiplier(0, false, true));
        assertEquals(1f, MapleMap.dropMultiplier(0, true, true));
        assertEquals(0f, MapleMap.dropMultiplier(constants.inventory.ItemConstants.ITEMS_TO_FILTER_OUT.iterator().next(), false, true));
    }

    @Test
    void rarityIsKillsTimesMesosPerKillBetweenNpcPriceAndCap() {
        assertEquals(1000, BotValue.rarityValue(0.01, 10, 5));
        assertEquals(1500, BotValue.rarityValue(0.01, 10, 1500), "never below the NPC price");
        assertEquals(BotValue.CAP, BotValue.rarityValue(1e-12, 1000, 0));
        assertEquals(40, BotValue.rarityValue(0, 10, 40), "no source: NPC price");
    }

    @Test
    void starValueRisesSteeplyWithTier() {
        long subi = BotValue.starValue(500, 15, 10);
        long steely = BotValue.starValue(-1, 25, 10);
        long ilbi = BotValue.starValue(-1, 27, 10);
        long hwabi = BotValue.starValue(-1, 27, 70);
        long fury = BotValue.starValue(-1, 30, 70);
        assertEquals(500, subi, "shop-sold: the NPC price, no premium");
        assertTrue(steely > 20 * subi);
        assertTrue(ilbi >= 3_000_000 && ilbi > 2 * steely);
        assertTrue(hwabi > 2 * ilbi && fury > 3 * hwabi && fury <= BotValue.CAP);
    }

    @Test
    void shopPriceSkipsUnplacedGmAndOutlierShops() {
        Map<Integer, List<int[]>> shops = Map.of(
                1, List.of(new int[]{2060001, 10}, new int[]{1, 5}),
                2, List.of(new int[]{2060001, 10}),
                3, List.of(new int[]{2060001, 2800}),
                4, List.of(new int[]{2060001, 10}, new int[]{3, 1}),
                5, List.of(new int[]{2060001, 1}, new int[]{9, 1}),
                6, List.of(new int[]{2000000, 50}));
        Map<Integer, Integer> npcOf = Map.of(1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 77);
        Map<Integer, Integer> p = BotValue.shopPrices(shops, npcOf, Set.of(1, 2, 3, 5));
        assertEquals(5, p.get(1));
        assertEquals(10, p.get(2060001), "shop 5 is all price 1, shop 4 unplaced, 2800 is an outlier");
        assertNull(p.get(2000000), "its NPC 77 stands nowhere");
    }

    @Test
    void placedNpcsComeFromMapWz() {
        assertTrue(BotValue.placedNpcs().contains(1012000));
        assertFalse(BotValue.placedNpcs().contains(9090000));
    }

    @Test
    void attackRollBeatsAnOffClassStatForAThief() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.RETURNS_DEEP_STUBS));
            claws();
        }
    }

    private static void claws() {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        Equip att = (Equip) ii.getEquipById(1472001);
        att.setWatk((short) (att.getWatk() + 2));
        Equip str = (Equip) ii.getEquipById(1472001);
        str.setStr((short) (str.getStr() + 2));
        assertTrue(BotValue.rollQuality(att, 410) > BotValue.rollQuality(str, 410));
        assertEquals(0, BotValue.rollQuality((Equip) ii.getEquipById(1472001), 410), 1e-9);
    }

    @org.junit.jupiter.api.Test
    void aPartyQuestPrizeStartsAtAShareOfTheRunsItTakes() {
        double colored = server.partyquest.KerningPqReward.perRun(1102080), black = server.partyquest.KerningPqReward.perRun(1102082);
        org.junit.jupiter.api.Assertions.assertEquals(0.13, colored, 1e-9);
        org.junit.jupiter.api.Assertions.assertEquals(211_538, BotValue.pqCost(colored, 5_000), "a quarter of ~7.7 runs of 22 min at 5k a minute");
        org.junit.jupiter.api.Assertions.assertTrue(BotValue.pqCost(black, 5_000) > 3 * BotValue.pqCost(colored, 5_000), "the rare cape is dearer");
        org.junit.jupiter.api.Assertions.assertEquals(-1, BotValue.pqCost(0, 5_000), "not a prize");
        org.junit.jupiter.api.Assertions.assertEquals(-1, BotValue.pqCost(colored, -1), "no training rate yet");
    }
}
