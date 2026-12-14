package server.bot.life;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.BotMaps;
import server.bot.BotTrainingSpreadTest;
import server.bot.move.BotNav;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real Map.wz / Mob.wz: every field map with mobs in the bots' level range 1-70, whether bots can pick it, get there and walk it, and the classic popular ones among them. */
@Tag("sim")
class BotMapSweepTest {
    private static final int HOME = 100000000, MAX_LEVEL = 70;
    static final Pattern POPULAR = Pattern.compile("Burnt Land|Wild Boar|Iron Boar|Ant Tunnel|Pig Beach|Slime Tree|Construction Site|Subway|Sleepy Dungeon|Tree Dungeon|Thicket Around|Right Around Lith|"
            + "Hunting Ground|Forest West|Hill West|Deep Valley|Swamp of Despair|Florina Road|Cloud Park|Garden of|Toy Factory|Eos Tower|Rocky Mountain|Rocky Road|Forest I|Kerning City Middle");
    /** The classic maps the owner named: the Burnt Land, and the boar maps of Perion / Ellinia. */
    private static final int[] NAMED = {106000101, 106000110, 106000120, 106000130, 106000140, 101030001, 101040001, 101040003};

    record Row(int map, String name, int lo, int hi, boolean reachable, boolean walkable, int drawnLevels, int lastDrawn, int firstDrawn) {
    }

    private static final Data NAMES = DataProviderFactory.getDataProvider(WZFiles.STRING).getData("Map.img");

    static String name(int map) {
        for (Data region : NAMES) {
            Data m = region.getChildByPath(Integer.toString(map));
            if (m != null) {
                return DataTool.getString(m.getChildByPath("streetName"), "") + ": " + DataTool.getString(m.getChildByPath("mapName"), "");
            }
        }
        return "?";
    }

    static List<Row> sweep(int slice, int slices) {
        Set<Integer> reach = BotTravelMap.reach(HOME, true, true).keySet();
        Map<Integer, int[]> band = new TreeMap<>(); // map -> {lo, hi, drawn levels, first drawn, last drawn}
        for (int lv = 1; lv <= MAX_LEVEL; lv++) {
            int level = lv;
            BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
            BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
            Map<Integer, Double> worth = new HashMap<>();
            for (int m : reach) {
                BotTravel.Node n = BotTravelMap.node(m);
                if (!n.mobs().isEmpty() && BotZones.trainable(m, n.mobs()) && BotSolo.suits(m, level, f, tough, 0)) {
                    double w = BotTravelMap.score(n, f, BotTravelMap::mob) / n.mobs().size();
                    worth.put(m, w);
                }
            }
            for (Map.Entry<Integer, Double> e : worth.entrySet()) {
                int[] b = band.computeIfAbsent(e.getKey(), k -> new int[]{level, level, 0, 0, 0});
                b[1] = level;
                b[2]++; // a candidate is always drawable: BotSolo.MIN_WORTH keeps its weight above 0
                b[3] = b[3] == 0 ? level : b[3];
                b[4] = level;
            }
        }
        List<Row> rows = new ArrayList<>();
        band.entrySet().stream().map(e -> { // BotNav builds in parallel itself: nested parallel streams under its map lock can deadlock
            int m = e.getKey();
            int[] b = e.getValue();
            String nm = name(m);
            boolean walk = BotTravelMap.node(m).walkable() && (BotTravelMap.node(m).swim() || Math.floorMod((int) (m * 2654435761L >>> 12), slices) != slice || BotNav.of(BotMaps.real(m)) != null);
            return new Row(m, nm, b[0], b[1], reach.contains(m), walk, b[2], b[4], b[3]);
        }).forEachOrdered(rows::add);
        rows.sort(java.util.Comparator.comparingInt(Row::map));
        return rows;
    }

    @Test
    void botsOfTheRightBandPickAndReachTheBurntLandAndTheBoarMaps() {
        for (int map : NAMED) {
            assertNotNull(BotTravelMap.route(HOME, map, true), "no route to " + map);
            assertNotNull(BotNav.of(BotMaps.real(map)), "BotNav does not walk " + map);
        }
        Map<Integer, Integer> picks = new HashMap<>();
        for (int run = 0; run < 3; run++) {
            Map<Integer, Integer> load = new HashMap<>();
            for (int i = 0; i < 600; i++) {
                int level = 25 + i % 31;
                int m = BotSolo.choose(HOME, level, BotTrainingSpreadTest.fighter(level), true, Set.of(), Set.of(), Set.of(), load, (i + run * 7919L) * 31L);
                if (m >= 0) {
                    load.merge(m, 1, Integer::sum);
                    picks.merge(m, 1, Integer::sum);
                    assertTrue(BotZones.notTooEasy(level, m, 0), "level " + level + " sent to " + m); // owner: a map above his band whose mobs he kills and survives is his too (BotSolo.suits)
                }
            }
            load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n));
        }
        System.out.println("NAMED picks " + new TreeMap<>(picks).entrySet().stream().filter(e -> java.util.Arrays.stream(NAMED).anyMatch(x -> x == e.getKey())).toList());
        for (int map : NAMED) {
            assertTrue(picks.getOrDefault(map, 0) > 0, "nobody picked " + map);
        }
    }

    private static final double LV11_20 = 0.75; // the live crowd: three of four bots stand at level 11-20

    private static int levelOf(int i, int bots) {
        double x = (double) i / bots;
        return x < LV11_20 ? 11 + (int) (x / LV11_20 * 10) : 21 + (int) ((x - LV11_20) / (1 - LV11_20) * 49);
    }

    @Test
    void everyReachableMapOfABandIsPickedAndNoMapPassesItsCap() {
        Set<Integer> reach = BotTravelMap.reach(HOME, true, true).keySet();
        List<Integer> trainable = reach.stream().filter(m -> !BotTravelMap.node(m).mobs().isEmpty() && BotZones.trainable(m, BotTravelMap.node(m).mobs())).toList();
        List<String> missed = new ArrayList<>();
        for (int lo = 10; lo < 70; lo += 5) {
            int from = lo;
            Set<Integer> inBand = new java.util.TreeSet<>();
            for (int level = lo; level < lo + 5; level++) {
                BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
                BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
                int lv = level;
                trainable.stream().filter(m -> BotSolo.suits(m, lv, f, tough, 0) && BotTravelMap.score(BotTravelMap.node(m), f, BotTravelMap::mob) > 0).forEach(inBand::add); // a map whose mobs he cannot hit scores 0 and is never picked
            }
            Set<Integer> reachable = inBand.stream().filter(reach::contains).collect(Collectors.toCollection(java.util.TreeSet::new));
            Map<Integer, Integer> load = new HashMap<>();
            Set<Integer> picked = new java.util.TreeSet<>();
            int bots = BotHotspotTest.BOTS_PER_MAP * reachable.size();
            for (int i = 0; i < bots; i++) {
                int level = from + i % 5;
                int m = BotSolo.choose(HOME, level, BotTrainingSpreadTest.fighter(level), true, Set.of(), Set.of(), Set.of(), load, i * 31L);
                if (m >= 0) {
                    load.merge(m, 1, Integer::sum);
                    picked.add(m);
                }
            }
            load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n + " of " + BotZones.capOf(m)));
            long hit = reachable.stream().filter(picked::contains).count();
            System.out.println("BAND " + lo + "-" + (lo + 4) + " trainable=" + inBand.size() + " reachable=" + reachable.size() + " picked=" + hit + " of " + bots + " bots");
            List<String> no = reachable.stream().filter(m -> !picked.contains(m)).map(m -> m + " " + name(m)).toList();
            if (!no.isEmpty()) {
                System.out.println("BAND " + lo + " not picked: " + no);
            }
            if (hit < 0.9 * reachable.size()) {
                missed.add(lo + "-" + (lo + 4) + ": " + hit + "/" + reachable.size());
            }
        }
        assertTrue(missed.isEmpty(), "bands with under 90% of their reachable maps picked: " + missed);
    }

    @Test
    void theLiveCrowdOfOneChannelStaysUnderTheCaps() {
        Map<Integer, Integer> load = new HashMap<>();
        int bots = 770;
        for (int i = 0; i < bots; i++) {
            int level = levelOf(i, bots);
            int m = BotSolo.choose(HOME, level, BotTrainingSpreadTest.fighter(level), true, Set.of(), Set.of(), Set.of(), load, i * 31L);
            if (m >= 0) {
                load.merge(m, 1, Integer::sum);
            }
        }
        load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n + " of " + BotZones.capOf(m)));
        System.out.println("CROWD " + load.size() + " maps hold " + load.values().stream().mapToInt(Integer::intValue).sum() + " of " + bots + " bots, most " + load.values().stream().mapToInt(Integer::intValue).max().orElse(0));
    }

    @Test
    void jeffLetsLevel50UpIntoElNathsSharpCliffAndTheDeadMine() {
        int cliff = 211040300, mine = 211041500;
        assertTrue(BotTravelMap.reach(HOME, true, true).containsKey(mine), "Dead Mine has no route");
        assertTrue(BotTravel.rideLevel(BotTravelMap.route(HOME, mine, true)) == 50);
        Map<Integer, Integer> under = new HashMap<>(), over = new HashMap<>(), load = new HashMap<>();
        for (int i = 0; i < 300; i++) {
            int m = BotSolo.choose(HOME, 45, BotTrainingSpreadTest.fighter(45), true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L);
            under.merge(m / 1000, 1, Integer::sum);
            int n = BotSolo.choose(HOME, 58, BotTrainingSpreadTest.fighter(58), true, Set.of(), Set.of(), Set.of(), load, i * 31L);
            over.merge(n / 1000, 1, Integer::sum);
            load.merge(n, 1, Integer::sum); // the near maps fill, so the next bots go further
        }
        assertTrue(under.keySet().stream().noneMatch(k -> k >= 211040 && k <= 211042), "a level 45 sent past Jeff: " + under);
        assertTrue(over.keySet().stream().anyMatch(k -> k >= 211040 && k <= 211042), "nobody of level 58 went past Jeff: " + over);
        assertNotNull(BotNav.of(BotMaps.real(cliff)), "BotNav does not walk Sharp Cliff");
    }
}
