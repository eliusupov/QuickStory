package server.bot;

import server.bot.fight.BotFight;
import server.bot.fight.BotFightMagic;
import server.bot.fight.BotHit;
import server.bot.life.BotSolo;
import server.bot.life.BotTravel;
import server.bot.life.BotTravelMap;
import server.bot.life.BotZones;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@org.junit.jupiter.api.Tag("sim")
public class BotTrainingSpreadTest {
    public static BotTravel.Fighter fighter(int l) {
        return new BotTravel.Fighter(new BotFight.Attacker(3 * l + 10, l + 10, 4.0, 5 + 5 * l / 2, 3, 4 * l + 10, l, 1302000, 6, 0, 0),
                100 * l + 50, 2 * l, l, l, new BotHit.Body(l, 110, 3 * l + 10, l + 10, 4, 4));
    }

    /** Real Map.wz / Mob.wz: ~300 residents of mixed levels pick their training map one after the other, each seeing the load of the ones before. */
    @Test
    void threeHundredResidentsSpreadOverTheClassicMaps() {
        int[] levels = {5, 12, 20, 28, 35, 45, 55, 65, 80, 100};
        Map<Integer, Integer> load = new HashMap<>();
        int none = 0;
        for (int i = 0; i < 300; i++) {
            int level = levels[i % levels.length];
            int m = BotSolo.choose(100000000, level, fighter(level), true, Set.of(), Set.of(), Set.of(), load);
            if (m < 0) {
                none++;
                continue;
            }
            load.merge(m, 1, Integer::sum);
            assertTrue(BotZones.trainable(m, BotTravelMap.node(m).mobs()), "an excluded map: " + m);
        }
        load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n));
        assertTrue(none <= 15, "no map for " + none);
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
        int cap = load.keySet().stream().mapToInt(m -> BotZones.capOf(m)).sum();
        System.out.println("LEVEL1 none=" + none + " maps=" + load.size() + " placed=" + (1000 - none) + " capacity=" + cap + " top=" + load.entrySet().stream()
                .sorted((x, y) -> y.getValue() - x.getValue()).limit(6).map(e -> e.getKey() + ":" + e.getValue() + "/" + BotZones.capOf(e.getKey())).toList());
        load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n));
        assertTrue(1000 - none >= 0.9 * cap, "placed " + (1000 - none) + " of capacity " + cap);
    }

    /** 2000 residents on 2 channels, 1000 a channel: bots per spawn point on every map they use, and the Henesys Hunting Grounds among them. */
    @Test
    void residentsFillEveryFittingMapInProportionToItsSpawns() {
        List<Integer> unused = new ArrayList<>();
        for (int[] band : new int[][]{{1, 1}, {1, 4}, {5, 20}, {20, 45}}) {
            Map<Integer, Integer> load = new HashMap<>();
            int none = 0;
            for (int i = 0; i < 1000; i++) {
                int level = band[0] + i % (band[1] - band[0] + 1);
                int m = BotSolo.choose(100000000, level, fighter(level), true, Set.of(), Set.of(), Set.of(), load, i * 31L);
                if (m < 0) {
                    none++;
                } else {
                    load.merge(m, 1, Integer::sum);
                }
            }
            double max = 0, min = 9;
            for (Map.Entry<Integer, Integer> e : load.entrySet()) {
                double r = (double) e.getValue() / BotTravelMap.node(e.getKey()).mobs().size();
                max = Math.max(max, r);
                min = Math.min(min, r);
            }
            System.out.println("SPREAD levels " + band[0] + ".." + band[1] + " none=" + none + " maps=" + load.size() + " bots/spawn " + String.format("%.2f..%.2f", min, max)
                    + " HHG " + load.getOrDefault(104040000, 0) + "/" + BotTravelMap.node(104040000).mobs().size() + " " + load.getOrDefault(104040001, 0) + "/" + BotTravelMap.node(104040001).mobs().size()
                    + " " + load.getOrDefault(104040002, 0) + "/" + BotTravelMap.node(104040002).mobs().size() + " " + new java.util.TreeMap<>(load));
            load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n));
            if (band[1] <= 4) {
                for (int hhg : new int[]{104040000, 104040001, 104040002}) {
                    if (BotZones.fits(band[0], hhg) && BotZones.fits(band[1], hhg)) {
                        if (load.getOrDefault(hhg, 0) == 0) {
                            unused.add(hhg);
                        }
                    }
                }
            }
        }
        assertTrue(unused.isEmpty(), "Henesys Hunting Ground unused: " + unused);
    }

    /** The levels of the 975 bots that trained in one minute of the last live run (counts from level 8 up, 0 where none): they pick over 5 channels and no map holds more than its cap on any channel. */
    @Test
    void trainingResidentsSpreadOverFiveChannelsWithinTheCaps() {
        int[] counts = {6, 4, 1, 0, 1, 8, 10, 10, 13, 10, 15, 17, 13, 19, 17, 17, 10, 12, 13, 9, 12, 14, 30, 32, 32, 38, 30, 39, 37, 44, 46, 43, 53, 48, 46, 32, 34, 26, 23, 18, 20, 18, 19, 17, 10, 3, 3, 2, 1};
        int channels = 5;
        List<Map<Integer, Integer>> load = new ArrayList<>();
        for (int c = 0; c < channels; c++) {
            load.add(new HashMap<>());
        }
        int[] total = new int[channels];
        int none = 0, bots = 0, id = 0;
        for (int i = 0; i < counts.length; i++) {
            for (int k = 0; k < counts[i]; k++, id++) {
                bots++;
                int level = 8 + i, ch = 0;
                for (int c = 1; c < channels; c++) {
                    ch = total[c] < total[ch] ? c : ch;
                }
                int m = BotSolo.choose(100000000, level, fighter(level), true, Set.of(), Set.of(), Set.of(), load.get(ch), id * 31L);
                if (m < 0) {
                    none++;
                } else {
                    load.get(ch).merge(m, 1, Integer::sum);
                    total[ch]++;
                }
            }
        }
        int worst = 0, worstMap = 0, over = 0;
        Map<Integer, Integer> perMap = new HashMap<>();
        for (Map<Integer, Integer> l : load) {
            for (Map.Entry<Integer, Integer> e : l.entrySet()) {
                over += e.getValue() > BotZones.capOf(e.getKey()) ? 1 : 0;
                perMap.merge(e.getKey(), e.getValue(), Integer::sum);
                if (e.getValue() > worst) {
                    worst = e.getValue();
                    worstMap = e.getKey();
                }
            }
        }
        System.out.println("SPREAD5 bots=" + bots + " none=" + none + " maps=" + perMap.size() + " worst per channel " + worst + " on " + worstMap + " (cap " + BotZones.capOf(worstMap) + ") channels " + java.util.Arrays.toString(total)
                + " top " + perMap.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(5).map(e -> e.getKey() + ":" + e.getValue() + "/cap" + BotZones.capOf(e.getKey())).toList());
        assertEquals(0, over, "a map over its cap on a channel");
        assertTrue(none <= 0.1 * bots, "no map for " + none + " of " + bots);
    }

    @Test
    void aBotPastTheBandOfHisMapLeavesIt() {
        BotTravel.Fighter f = fighter(30);
        for (int i = 0; i < 20; i++) {
            assertTrue(BotSolo.choose(100000000, 30, f, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, 104040000) != 104040000, "kept a map of the lower band");
        }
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
        assertTrue(picked >= 60, "picked " + picked); // one channel, caps of 3-4
        assertTrue(victoria <= 0.2 * picked + 1, "Victoria picks " + victoria + " of " + picked + " " + load);
    }

    /** A full map and its neighbours: nobody is sent to the full one, and the ones who leave it take the maps a few portals away on foot, none over its cap. */
    @Test
    void aFullMapSendsTheRestToItsWalkingNeighbours() {
        int full = 101040000;
        Map<Integer, Integer> load = new HashMap<>();
        load.put(full, BotZones.capOf(full));
        Set<Integer> near = BotTravelMap.reach(full, false, false).entrySet().stream().filter(e -> e.getValue().size() <= BotTravel.WALK_LEGS)
                .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
        int walked = 0;
        for (int i = 0; i < 60; i++) {
            int m = BotSolo.choose(full, 5, fighter(5), false, Set.of(full), Set.of(), Set.of(), load);
            assertTrue(m >= 0 && m != full, "picked " + m);
            load.merge(m, 1, Integer::sum);
            walked += near.contains(m) ? 1 : 0;
        }
        load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n));
        assertTrue(walked >= 8, "only " + walked + " of 60 walked to a neighbour: " + load); // hotspots a few maps off draw some, within their room
    }

    private static int eligible(int level, BotTravel.Fighter f) {
        return (int) BotTravelMap.reach(100000000, true, true).keySet().stream()
                .filter(m -> BotZones.trainable(m, BotTravelMap.node(m).mobs()) && BotZones.fits(level, m) && BotTravelMap.score(BotTravelMap.node(m), f, BotTravelMap::mob) > 0).count();
    }

    /** A seeded level 30 Wizard (no GM hat): wand main stat is STR 4, so only his bolt tells what he can kill. */
    @Test
    void aMageIsRatedByHisBoltNotByHisWand() {
        BotFight.Attacker wand = new BotFight.Attacker(4, 4, 4.4, 26, 0, 20, 30, 1382004, 0, 0, 0);
        BotHit.Body body = new BotHit.Body(30, 220, 4, 4, 133, 34);
        BotTravel.Fighter melee = new BotTravel.Fighter(wand, 774, 82, 61, 75, body);
        BotTravel.Fighter mage = new BotTravel.Fighter(wand, 774, 82, 61, 75, body, 100, new BotFightMagic.Caster(30, 133, 34, 168, 0, 100, 0, new int[]{100, 100, 100, 100, 100}),
                new BotFightMagic.MagicSkill(2001005, 80, 10, 0, 0, 0, 0));
        int before = eligible(30, melee);
        int after = eligible(30, mage);
        System.out.println("MAGE30 maps " + before + " -> " + after);
        assertTrue(after >= 50 && after >= 1.25 * before, before + " -> " + after);
    }

    @Test
    void noOneWarpsToMapleIsland() {
        assertTrue(BotTravelMap.reach(100000000, true, true).keySet().stream().noneMatch(m -> m < 100_000_000), "Maple Island is reachable");
        Map<Integer, Integer> load = new HashMap<>();
        for (int i = 0; i < 200; i++) {
            int level = 1 + i % 15;
            int m = BotSolo.choose(100000000, level, fighter(level), true, Set.of(), Set.of(), Set.of(), load, i * 17L);
            assertTrue(m >= 100_000_000, "level " + level + " picked " + m);
        }
    }

    @Test
    void aLevelUpKeepsAMapThatIsStillTheBest() {
        BotTravel.Fighter f = fighter(20);
        BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
        int best = BotTravelMap.trainingMaps(100000000, f, true, m -> false, 60).stream()
                .filter(m -> BotZones.trainable(m, BotTravelMap.node(m).mobs()) && BotSolo.suits(m, 21, f, tough)).findFirst().orElse(-1);
        assertTrue(best > 0, "a best map");
        for (int i = 0; i < 20; i++) {
            assertEquals(best, BotSolo.choose(100000000, 21, f, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L, best));
        }
        assertTrue(BotSolo.choose(100000000, 21, f, true, Set.of(best), Set.of(), Set.of(), Map.of(), 1, best) != best, "an avoided map is left");
    }

    @Test
    void henesysHuntingGroundsFitTheLowLevelsAndNoSpecialMapIsTrainable() {
        for (int m : new int[]{104040000, 104040001, 104040002}) {
            int lo = m == 104040000 ? 1 : 10;
            BotTravel.Fighter f = fighter(lo);
            assertTrue(BotZones.fits(lo, m) && BotZones.trainable(m, BotTravelMap.node(m).mobs()), "Henesys Hunting Ground " + m);
            assertTrue(BotSolo.suits(m, lo, f, f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS)), "suits " + m);
        }
        assertTrue(!BotZones.fits(40, 104040000) && !BotZones.fits(1, 103000103), "band edges");
        assertTrue(BotZones.walkable(230000000) && BotTravelMap.node(230000000).swim(), "Aquarium is a swim map, swum");
        assertTrue(!BotZones.trainable(680010000, java.util.List.of()), "Amoria");
        assertTrue(!BotZones.trainable(910000000, java.util.List.of()), "Free Market");
    }
}
