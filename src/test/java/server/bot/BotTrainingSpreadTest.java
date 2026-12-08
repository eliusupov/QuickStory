package server.bot;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTrainingSpreadTest {
    private static BotTravel.Fighter fighter(int l) {
        return new BotTravel.Fighter(new BotFight.Attacker(3 * l + 10, l + 10, 4.0, 5 + 5 * l / 2, 3, 4 * l + 10, l, 1302000, 6, 0, 0),
                100 * l + 50, 2 * l, l, l, new BotHit.Body(l, 110, 3 * l + 10, l + 10, 4, 4));
    }

    /** Real Map.wz / Mob.wz: ~300 residents of mixed levels pick their training map one after the other, each seeing the load of the ones before. */
    @Test
    void threeHundredResidentsSpreadOverTheClassicMaps() {
        int[] levels = {5, 12, 20, 28, 35, 45, 55, 65, 80, 100};
        Map<Integer, Integer> load = new HashMap<>();
        int classic = 0, none = 0;
        Map<Integer, Integer> byLevel = new HashMap<>();
        for (int i = 0; i < 300; i++) {
            int level = levels[i % levels.length];
            int m = BotSolo.choose(100000000, level, fighter(level), true, Set.of(), Set.of(), Set.of(), load);
            if (m < 0) {
                none++;
                continue;
            }
            load.merge(m, 1, Integer::sum);
            assertTrue(BotZones.trainable(m, BotTravel.node(m).mobs()), "an excluded map: " + m);
            classic += BotZones.classic(level, m) ? 1 : 0;
            byLevel.merge(level * 1000 + (BotZones.classic(level, m) ? 1 : 0), 1, Integer::sum);
        }
        load.forEach((m, n) -> assertTrue(n <= BotZones.cap(BotTravel.node(m).mobs().size()), "map " + m + " has " + n));
        assertTrue(none <= 15, "no map for " + none);
        assertTrue(classic >= 0.8 * (300 - none), "classic picks " + classic + " of " + (300 - none) + " " + new java.util.TreeMap<>(byLevel));
        assertTrue(load.size() >= 60, "only " + load.size() + " maps: " + load);
    }

    /** A thousand fresh residents of level 1: maps fill to their cap and no further; the rest find no map and do something else until one frees up. */
    @Test
    void aThousandLevelOneResidentsFillMapsToTheirCapAndNoFurther() {
        Map<Integer, Integer> load = new HashMap<>();
        int none = 0;
        for (int i = 0; i < 1000; i++) {
            int m = BotSolo.choose(100000000, 1, fighter(1), true, Set.of(), Set.of(), Set.of(), load, i * 31L);
            if (m < 0) {
                none++;
            } else {
                load.merge(m, 1, Integer::sum);
            }
        }
        int cap = load.keySet().stream().mapToInt(m -> BotZones.cap(BotTravel.node(m).mobs().size())).sum();
        System.out.println("LEVEL1 none=" + none + " maps=" + load.size() + " placed=" + (1000 - none) + " capacity=" + cap + " top=" + load.entrySet().stream()
                .sorted((x, y) -> y.getValue() - x.getValue()).limit(6).map(e -> e.getKey() + ":" + e.getValue() + "/" + BotZones.cap(BotTravel.node(e.getKey()).mobs().size())).toList());
        load.forEach((m, n) -> assertTrue(n <= BotZones.cap(BotTravel.node(m).mobs().size()), "map " + m + " has " + n));
        assertTrue(1000 - none >= 0.9 * cap, "placed " + (1000 - none) + " of capacity " + cap);
    }

    @Test
    void highLevelsTrainWhereTheyBelongNotOnVictoriaIsland() {
        int[] levels = {100, 110, 120, 135, 150, 170};
        Map<Integer, Integer> load = new HashMap<>();
        int victoria = 0, picked = 0;
        for (int i = 0; i < 100; i++) {
            int level = levels[i % levels.length];
            int m = BotSolo.choose(100000000, level, fighter(level), true, Set.of(), Set.of(), Set.of(), load);
            if (m >= 0) {
                load.merge(m, 1, Integer::sum);
                picked++;
                victoria += m / 10_000_000 == 10 ? 1 : 0;
            }
        }
        assertTrue(picked >= 90, "picked " + picked);
        assertTrue(victoria <= 0.2 * picked + 1, "Victoria picks " + victoria + " of " + picked + " " + load);
    }

    /** A full map and its neighbours: nobody is sent to the full one, and the ones who leave it take the maps a few portals away on foot, none over its cap. */
    @Test
    void aFullMapSendsTheRestToItsWalkingNeighbours() {
        int full = 101040000;
        Map<Integer, Integer> load = new HashMap<>();
        load.put(full, BotZones.cap(BotTravel.node(full).mobs().size()));
        Set<Integer> near = BotTravel.reach(full, false, false).entrySet().stream().filter(e -> e.getValue().size() <= BotTravel.WALK_LEGS)
                .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
        int walked = 0;
        for (int i = 0; i < 60; i++) {
            int m = BotSolo.choose(full, 5, fighter(5), false, Set.of(full), Set.of(), Set.of(), load);
            assertTrue(m >= 0 && m != full, "picked " + m);
            load.merge(m, 1, Integer::sum);
            walked += near.contains(m) ? 1 : 0;
        }
        load.forEach((m, n) -> assertTrue(n <= BotZones.cap(BotTravel.node(m).mobs().size()), "map " + m + " has " + n));
        assertTrue(walked >= 10, "only " + walked + " of 60 walked to a neighbour: " + load);
    }

    private static int eligible(int level, BotTravel.Fighter f) {
        BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
        return (int) BotTravel.reach(100000000, true, true).keySet().stream()
                .filter(m -> BotZones.trainable(m, BotTravel.node(m).mobs()) && BotSolo.suits(m, level, f, tough)).count();
    }

    /** A seeded level 30 Wizard (no GM hat): wand main stat is STR 4, so only his bolt tells what he can kill. */
    @Test
    void aMageIsRatedByHisBoltNotByHisWand() {
        BotFight.Attacker wand = new BotFight.Attacker(4, 4, 4.4, 26, 0, 20, 30, 1382004, 0, 0, 0);
        BotHit.Body body = new BotHit.Body(30, 220, 4, 4, 133, 34);
        BotTravel.Fighter melee = new BotTravel.Fighter(wand, 774, 82, 61, 75, body);
        BotTravel.Fighter mage = new BotTravel.Fighter(wand, 774, 82, 61, 75, body, 100, new BotFight.Caster(30, 133, 34, 168, 0, 100, 0, new int[]{100, 100, 100, 100, 100}),
                new BotFight.MagicSkill(2001005, 80, 10, 0, 0, 0, 0));
        int before = eligible(30, melee);
        int after = eligible(30, mage);
        System.out.println("MAGE30 maps " + before + " -> " + after);
        assertTrue(after >= 150 && after >= 1.5 * before, before + " -> " + after);
    }

    @Test
    void noOneWarpsToMapleIsland() {
        assertTrue(BotTravel.reach(100000000, true, true).keySet().stream().noneMatch(m -> m < 100_000_000), "Maple Island is reachable");
        Map<Integer, Integer> load = new HashMap<>();
        for (int i = 0; i < 200; i++) {
            int level = 1 + i % 15;
            int m = BotSolo.choose(100000000, level, fighter(level), true, Set.of(), Set.of(), Set.of(), load, i * 17L);
            assertTrue(m >= 100_000_000, "level " + level + " picked " + m);
        }
    }

    @Test
    void aNewcomerNeverTrainsAmongMobsFarAboveHim() {
        for (int l = 1; l <= 3; l++) {
            int level = l;
            for (int i = 0; i < 100; i++) {
                int m = BotSolo.choose(102000000, level, fighter(level), true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L);
                assertTrue(m >= 0, "no map for level " + level);
                double avg = BotTravel.node(m).mobs().stream().mapToInt(id -> BotTravel.mob(id).level()).average().orElse(0);
                long over = BotTravel.node(m).mobs().stream().filter(id -> BotTravel.mob(id).level() > level + 6).count();
                assertTrue(avg <= level + 4 && over <= 0.1 * BotTravel.node(m).mobs().size(), "level " + level + " picked " + m + " mobs avg " + avg + " over " + over);
            }
        }
    }

    @Test
    void aLevelUpKeepsAMapThatIsStillTheBest() {
        BotTravel.Fighter f = fighter(20);
        BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
        int best = BotTravel.trainingMaps(100000000, f, true, m -> false, 60).stream()
                .filter(m -> BotZones.trainable(m, BotTravel.node(m).mobs()) && BotSolo.suits(m, 21, f, tough)).findFirst().orElse(-1);
        assertTrue(best > 0, "a best map");
        for (int i = 0; i < 20; i++) {
            assertEquals(best, BotSolo.choose(100000000, 21, f, true, Set.of(), Set.of(), Set.of(), Map.of(), Map.of(), i * 31L, best));
        }
        assertTrue(BotSolo.choose(100000000, 21, f, true, Set.of(best), Set.of(), Set.of(), Map.of(), Map.of(), 1, best) != best, "an avoided map is left");
    }

    @Test
    void theClassicListHoldsNoExcludedMap() {
        java.util.List<Integer> bad = new java.util.ArrayList<>();
        for (int m : BotZones.classic()) {
            if (!BotZones.trainable(m, BotTravel.node(m).mobs()) || BotTravel.node(m).mobs().isEmpty()) {
                bad.add(m);
            }
        }
        assertTrue(bad.isEmpty(), "excluded or empty classic maps: " + bad);
        assertTrue(!BotZones.walkable(230000000), "Aquarium is a swim map");
        assertTrue(BotZones.classic(10, 104040000), "Henesys Hunting Ground I");
        assertTrue(!BotZones.trainable(680010000, java.util.List.of()), "Amoria");
        assertTrue(!BotZones.trainable(910000000, java.util.List.of()), "Free Market");
    }
}
