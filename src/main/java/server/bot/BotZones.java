package server.bot;

import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.maps.MiniDungeonInfo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where residents of each level train and hang out, as the classic game's crowd does: one table, used for the weight of a training
 * map (BotSolo.choose) and of a town (BotLife.pickTown, BotSeed.place). A zone is the map id's area code (map / 1,000,000).
 */
final class BotZones {
    /** `lo`..`hi` is the level range of the crowd, `peakLo`..`peakHi` where it is thickest; `town` is the zone's town, 0 for none. */
    record Zone(String name, int[] areas, int town, int lo, int peakLo, int peakHi, int hi) {
        boolean has(int area) {
            for (int a : areas) {
                if (a == area) {
                    return true;
                }
            }
            return false;
        }
    }

    static final int FREE_MARKET = 910000000, HENESYS = 100000000, ELLINIA = 101000000, PERION = 102000000, KERNING = 103000000, LITH = 104000000, SLEEPYWOOD = 105040300;

    static final double STRAY = 0.05; // share of picks that ignore the level band: someone passing through, a high level back in a low town
    static final double OTHER = 0.3; // areas not in the table (Singapore, Zipangu, Ariant ...)
    static final double OUTSIDE = 0.05; // level fit past the ends of a zone's crowd
    private static final double EDGE = 0.3;

    static final List<Zone> ZONES = List.of(
            new Zone("Victoria", new int[]{100, 101, 102, 104, 105, 106, 107, 108, 109, 120}, 0, 1, 1, 30, 35),
            new Zone("Kerning", new int[]{103}, 0, 15, 21, 30, 35),
            new Zone("Ludibrium", new int[]{220, 221, 222}, 220000000, 30, 35, 45, 50),
            new Zone("Orbis", new int[]{200}, 200000000, 30, 45, 55, 60),
            new Zone("El Nath", new int[]{211}, 211000000, 50, 55, 65, 70),
            new Zone("Aqua Road", new int[]{230}, 230000000, 50, 55, 70, 75),
            new Zone("New Leaf City", new int[]{600, 601, 610, 611}, 600000000, 30, 40, 60, 70),
            new Zone("Leafre", new int[]{240}, 240000000, 70, 75, 110, 120),
            new Zone("Mu Lung", new int[]{250}, 250000000, 70, 75, 100, 110),
            new Zone("Herb Town", new int[]{251}, 251000000, 70, 75, 100, 110),
            new Zone("Temple of Time", new int[]{270}, 270000100, 100, 105, 160, 200));

    /** Towns every level visits, with their weight (before the level fit): the Free Market most, then Henesys and Kerning. */
    static final double FM_WEIGHT = 6, HOME_WEIGHT = 3, ZONE_TOWN_WEIGHT = 2, SMALL_TOWN_WEIGHT = 1;

    static final double CLASSIC_SHARE = 0.9; // share of picks that go to the classic list (BotTrainingMaps); the rest roam the other trainable maps
    static final int CAP_MIN = 3, CAP_MAX = 12, SPAWNS_PER_BOT = 5; // soft cap of bots per training map, by its spawn points

    private static final Map<Integer, int[]> CLASSIC = new HashMap<>();
    private static final Set<Integer> NO_AREAS = Set.of(108, 109, 670, 680); // job tests, events, Amoria / wedding
    private static final int[][] NO_MAPS = {{103000800, 103000999}, {105070002, 105070002}, {106020000, 106029999}, {240050000, 240050999},
            {240070000, 240089999}, {610020000, 610039999}}; // Kerning PQ and Line 3, Mushmom's grave, Mushroom Castle, Cave of Life, Neo City, Crimson Sky, Crimsonwood
    private static final int EVENT_AREA = 900;
    private static final Map<Integer, Boolean> WALKABLE = new ConcurrentHashMap<>();

    static {
        for (String l : BotTrainingMaps.TABLE.split("\n")) {
            String[] p = l.trim().split("\\s+");
            if (p.length >= 3) {
                CLASSIC.put(Integer.parseInt(p[0]), new int[]{Integer.parseInt(p[1]), Integer.parseInt(p[2])});
            }
        }
    }

    static Set<Integer> classic() {
        return CLASSIC.keySet();
    }

    /** True when `map` is on the classic list and `level` is in its range. */
    static boolean classic(int level, int map) {
        int[] r = CLASSIC.get(map);
        return r != null && level >= r[0] && level <= r[1];
    }

    /** False for maps nobody grinds on: event, PQ / instance, quest-only, mini dungeon, boss and job-test maps. `mobs` are the ids on its spawn list. */
    static boolean trainable(int map, Collection<Integer> mobs) {
        if (map / 1_000_000 >= EVENT_AREA || NO_AREAS.contains(map / 1_000_000) || MiniDungeonInfo.isDungeonMap(map)) {
            return false;
        }
        for (int[] r : NO_MAPS) {
            if (map >= r[0] && map <= r[1]) {
                return false;
            }
        }
        int odd = 0;
        for (int id : mobs) {
            if (id >= 9_000_000 && id < 9_400_000 || id >= 8_500_000 && id < 8_600_000 || id >= 8_800_000 && id < 8_900_000) { // event / test mobs, bosses
                odd++;
            }
        }
        return odd * 2 <= mobs.size() && walkable(map);
    }

    /** False for swim and fly maps, which BotNav cannot walk (its own check). */
    static boolean walkable(int map) {
        return WALKABLE.computeIfAbsent(map, id -> {
            Data img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img");
            return img != null && DataTool.getIntConvert("info/swim", img, 0) != 1 && DataTool.getIntConvert("info/fly", img, 0) != 1;
        });
    }

    /** Bots one training map takes before it is full: more for the bigger ones. */
    static int cap(int spawns) {
        return Math.max(CAP_MIN, Math.min(CAP_MAX, spawns / SPAWNS_PER_BOT));
    }

    /** A beginner map (no mob above level 10) takes a crowd, as snail maps do on a new server: one bot per 2 spawns, up to 30. */
    static int capOf(int map) {
        BotTravel.Node n = BotTravel.node(map);
        int spawns = n.mobs().size();
        boolean beginner = !n.mobs().isEmpty() && n.mobs().stream().allMatch(id -> BotTravel.mob(id).level() <= 10);
        return beginner ? Math.max(CAP_MIN, Math.min(30, spawns / 2)) : cap(spawns);
    }

    /** 1 on an empty map, falling to 0 as the bots on it reach its cap. */
    static double room(int bots, int cap) {
        return Math.max(0, 1 - (double) bots / cap);
    }

    private BotZones() {
    }

    static Zone zone(int mapId) {
        int area = mapId / 1_000_000;
        for (Zone z : ZONES) {
            if (z.has(area)) {
                return z;
            }
        }
        return null;
    }

    /** 1 where the level is in the zone's thick of the crowd, falling to EDGE at its ends and OUTSIDE past them. */
    static double fit(int level, Zone z) {
        if (level >= z.peakLo() && level <= z.peakHi()) {
            return 1;
        }
        if (level < z.lo() || level > z.hi()) {
            return OUTSIDE;
        }
        double span = level < z.peakLo() ? z.peakLo() - z.lo() : z.hi() - z.peakHi();
        double away = level < z.peakLo() ? z.peakLo() - level : level - z.peakHi();
        return 1 - (1 - EDGE) * away / Math.max(1, span);
    }

    /** Weight of training on `map` for a bot of `level`. */
    static double training(int level, int map) {
        Zone z = zone(map);
        return z == null ? OTHER : fit(level, z);
    }

    /** The towns a bot of this level may hang out in, with their weight. */
    static List<double[]> towns(int level) {
        List<double[]> out = new ArrayList<>();
        out.add(new double[]{FREE_MARKET, FM_WEIGHT});
        out.add(new double[]{HENESYS, HOME_WEIGHT});
        out.add(new double[]{KERNING, HOME_WEIGHT});
        Zone victoria = ZONES.get(0);
        for (int t : new int[]{ELLINIA, PERION, LITH, SLEEPYWOOD}) {
            out.add(new double[]{t, SMALL_TOWN_WEIGHT * fit(level, victoria)});
        }
        for (Zone z : ZONES) {
            if (z.town() != 0 && walkable(z.town())) {
                out.add(new double[]{z.town(), ZONE_TOWN_WEIGHT * fit(level, z)});
            }
        }
        return out;
    }
}
