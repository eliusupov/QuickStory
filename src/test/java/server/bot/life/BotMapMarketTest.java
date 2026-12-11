package server.bot.life;

import server.bot.Bot;
import server.bot.BotTrainingSpreadTest;
import server.life.MonsterDropEntry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotMapMarketTest {
    static final int HOME = 100000000, MUSHMOM = 6130101, MUSHMOM_MAP = 100000005, LEVEL = 30, BOSS_LEVEL = 55, ILBI = 2070006;
    static final server.bot.life.BotTravel.Fighter STRONG = BotTrainingSpreadTest.fighter(BOSS_LEVEL).withMaxHp(60000), WEAK = BotTrainingSpreadTest.fighter(45), F30 = BotTrainingSpreadTest.fighter(LEVEL).withMaxHp(60000);
    static final double GRINDER = BotMapMarket.GRINDER_WEIGHT, LEVELER = BotMapMarket.TYPE_WEIGHT[BotLife.Type.AGGRESSIVE.ordinal()];

    @AfterEach
    void clean() {
        BotMapMarket.reset();
        Bot.rng = null;
    }

    @Test
    void aMapWhoseDropIsWorthMoreAtLedgerPriceScoresHigherForAMerchantThanForALeveler() {
        double merchant = BotMapMarket.MERCHANT_WEIGHT;
        assertTrue(BotMapMarket.worth(100, 900, 100, 900, merchant) > BotMapMarket.worth(100, 0, 100, 900, merchant), "same exp, richer drop");
        double gap = BotMapMarket.worth(100, 900, 100, 900, merchant) - BotMapMarket.worth(100, 0, 100, 900, merchant);
        assertTrue(gap > BotMapMarket.worth(100, 900, 100, 900, LEVELER) - BotMapMarket.worth(100, 0, 100, 900, LEVELER), "a merchant weighs drops more");
        assertTrue(BotMapMarket.worth(100, 0, 100, 900, LEVELER) > BotMapMarket.worth(100, 0, 100, 900, merchant), "a leveler weighs exp more");
        assertEquals(1, BotMapMarket.worth(100, 900, 100, 900, 0.3), 1e-9);
        assertEquals(0.7, BotMapMarket.worth(100, 5, 100, 0, 0.3), 1e-9); // no drops anywhere: exp alone
    }

    @Test
    void personaWeightsRankMerchantGrinderThenTheTypes() {
        double merchant = BotMapMarket.weight(BotLife.Type.AGGRESSIVE, BotLife.Habit.CASUAL, true);
        double grinder = BotMapMarket.weight(BotLife.Type.AGGRESSIVE, BotLife.Habit.HARDCORE, false);
        double pusher = BotMapMarket.weight(BotLife.Type.AGGRESSIVE, BotLife.Habit.REGULAR, false);
        assertTrue(merchant > grinder && grinder > BotMapMarket.weight(BotLife.Type.LAZY, BotLife.Habit.CASUAL, false) && BotMapMarket.weight(BotLife.Type.LAZY, BotLife.Habit.CASUAL, false) > pusher);
    }

    @Test
    void aKillIsWorthItsMesosAndItsDropsAtThePriceAfterTheNpcFloor() {
        List<MonsterDropEntry> drops = List.of(new MonsterDropEntry(0, 500000, 10, 30, (short) 0), new MonsterDropEntry(ILBI, 1000, 1, 1, (short) 0),
                new MonsterDropEntry(4000000, 500000, 1, 1, (short) 5));
        double cheap = BotMapMarket.kill(drops, false, 1, 2, id -> 100);
        double dear = BotMapMarket.kill(drops, false, 1, 2, id -> 5_000_000);
        assertEquals(500000 * server.maps.MapleMap.dropMultiplier(0, false, true) / 999999 * 20 * 2, cheap - 1000 * server.maps.MapleMap.dropMultiplier(ILBI, false, true) / 999999.0 * 100, 0.01, "mesos by rate, the quest drop not counted");
        assertEquals(1000 * server.maps.MapleMap.dropMultiplier(ILBI, false, true) / 999999.0 * (5_000_000 - 100), dear - cheap, 0.5);
    }

    @Tag("sim")
    @Test
    void aFarmGoalForADropOnlyItemSendsTheBotToAMapThatDropsItWithinTheCaps() {
        Bot.rng = new Random(7);
        int item = 2040000, dropper = 2110200;
        BotMapMarket.Market goal = new BotMapMarket.Market(LEVELER, (m, mob) -> 0, mob -> mob == dropper ? item : 0);
        assertEquals(item, BotMapMarket.target(MUSHMOM_MAP, goal));
        Map<Integer, Integer> load = new HashMap<>();
        for (int i = 0; i < 30; i++) {
            int m = BotSolo.choose(HOME, LEVEL, F30, true, Set.of(), Set.of(), Set.of(), load, i * 31L, -1, null, 0, goal);
            assertTrue(m >= 0);
            assertEquals(item, BotMapMarket.target(m, goal), "bot " + i + " went to map " + m + ", which does not drop it");
            load.merge(m, 1, Integer::sum);
        }
        load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n));
    }

    @Tag("sim")
    @Test
    void raisingOnePriceShiftsSomePicksToItsMapWithinTheCaps() {
        Bot.rng = new Random(11);
        var f = F30;
        Map<Integer, Integer> base = new HashMap<>();
        for (int i = 0; i < 1500; i++) {
            base.merge(BotSolo.choose(HOME, LEVEL, f, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L), 1, Integer::sum);
        }
        int x = base.entrySet().stream().min(Map.Entry.comparingByValue()).get().getKey();
        for (int i = 0; i < 1500; i++) { // same market, price 0 everywhere
            BotSolo.choose(HOME, LEVEL, f, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, -1, null, 0, new BotMapMarket.Market(0.6, (m, mob) -> 0, mob -> 0));
        }
        Map<Integer, Integer> hot = new HashMap<>();
        BotMapMarket.Market market = new BotMapMarket.Market(0.6, (m, mob) -> m == x ? 1e7 : 0, mob -> 0);
        for (int i = 0; i < 1500; i++) {
            hot.merge(BotSolo.choose(HOME, LEVEL, f, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, -1, null, 0, market), 1, Integer::sum);
        }
        assertTrue(hot.getOrDefault(x, 0) > 1.1 * base.get(x), "map " + x + " drawn " + base.get(x) + " -> " + hot.getOrDefault(x, 0));
        assertTrue(hot.getOrDefault(x, 0) < 1500 / 2, "some bots, not all: " + hot.get(x));
        Map<Integer, Integer> load = new HashMap<>();
        for (int i = 0; i < 300; i++) {
            int m = BotSolo.choose(HOME, LEVEL, f, true, Set.of(), Set.of(), Set.of(), load, i * 31L, -1, null, 0, market);
            if (m >= 0) {
                load.merge(m, 1, Integer::sum);
            }
        }
        load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n));
        assertTrue(load.getOrDefault(x, 0) > 0);
    }

    @Tag("sim")
    @Test
    void aStrongGrinderCampsTheFieldBossNearItsRespawnAndAWeakOrAnExpFocusedBotDoesNot() {
        assertEquals(MUSHMOM, BotMapMarket.boss(MUSHMOM_MAP)[0]);
        assertEquals(1800, BotMapMarket.boss(MUSHMOM_MAP)[1]);
        long now = 1_000_000;
        BotMapMarket.Market near = BotMapMarket.market(GRINDER, mob -> mob == MUSHMOM ? 1e8 : 0, mob -> 0, map -> 0, map -> false);
        assertTrue(near.kill().applyAsDouble(MUSHMOM_MAP, MUSHMOM) > 0);
        assertEquals(0, BotMapMarket.market(GRINDER, mob -> 1e8, mob -> 0, map -> 1_800_000, map -> false).kill().applyAsDouble(MUSHMOM_MAP, MUSHMOM), "not due yet");
        assertEquals(0, BotMapMarket.market(LEVELER, mob -> 1e8, mob -> 0, map -> 0, map -> false).kill().applyAsDouble(MUSHMOM_MAP, MUSHMOM), "a leveler does not camp");
        Bot.rng = new Random(3);
        int strong = 0, weak = 0, idle = 0;
        for (int i = 0; i < 1000; i++) {
            strong += BotSolo.choose(HOME, BOSS_LEVEL, STRONG, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, -1, null, 0, near) == MUSHMOM_MAP ? 1 : 0;
            idle += BotSolo.choose(HOME, BOSS_LEVEL, STRONG, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L) == MUSHMOM_MAP ? 1 : 0;
            weak += BotSolo.choose(HOME, 45, WEAK, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, -1, null, 0, near) == MUSHMOM_MAP ? 1 : 0;
        }
        assertTrue(strong > 3 * idle && strong > 0, "strong " + strong + " vs without the market " + idle);
        assertEquals(0, weak, "a bot that cannot take the boss never goes to its map");
    }

    @Test
    void atMostOneBotCampsABoss() {
        long now = 5_000;
        BotMapMarket.Market first = BotMapMarket.market(GRINDER, mob -> 1e8, mob -> 0, map -> 0, map -> !BotMapMarket.free(map, 1, now));
        BotMapMarket.Market second = BotMapMarket.market(GRINDER, mob -> 1e8, mob -> 0, map -> 0, map -> !BotMapMarket.free(map, 2, now));
        assertTrue(second.kill().applyAsDouble(MUSHMOM_MAP, MUSHMOM) > 0);
        BotMapMarket.camp(MUSHMOM_MAP, 1, first, now);
        assertFalse(BotMapMarket.free(MUSHMOM_MAP, 2, now));
        assertEquals(0, second.kill().applyAsDouble(MUSHMOM_MAP, MUSHMOM), "he sees the camp and leaves it alone");
        assertTrue(first.kill().applyAsDouble(MUSHMOM_MAP, MUSHMOM) > 0, "the camper keeps it");
        BotMapMarket.camp(second.weight() > 0 ? 100000006 : 0, 1, first, now); // he moves on: the claim lapses
        assertTrue(BotMapMarket.free(MUSHMOM_MAP, 2, now));
        assertTrue(BotMapMarket.free(MUSHMOM_MAP, 2, now + BotMapMarket.CAMP_MS + 1));
    }
}
