package server.bot.life;

import constants.game.ExpTable;
import provider.Data;
import provider.DataTool;
import server.maps.MiniDungeonInfo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where residents of each level train and hang out, as the classic game's crowd does: one table, used for the weight of a training
 * map (BotSolo.choose) and of a town (BotLife.pickTown, BotSeed.place). A zone is the map id's area code (map / 1,000,000).
 */
public final class BotZones {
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

    static final int FREE_MARKET = 910000000, HENESYS = 100000000, ELLINIA = 101000000, PERION = 102000000, KERNING = 103000000, LITH = 104000000, SLEEPYWOOD = 105040300, NAUTILUS = 120000000, AMHERST = 1000000, EREVE = 130000000, RIEN = 140000000;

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

    static final int CAP_MIN = 3, CAP_MAX = 12;
    static final double HOT_SHARE = 0.2; // the top share of each level band's maps (by the exp their spawns pay an hour) is a hotspot
    static final double HOT_WEIGHT = 4; // behaviour: a hotspot draws this many times a map of the same room
    static final double HOT_SPAN = 4; // levels either side of a map's mean mob level that make up its band
    static final double MOBS_PER_BOT = 8; // owner: mobs standing on the map for each bot, so every bot can train; a hotspot draws more bots but never past this
    static final double PX_PER_BOT = 1000; // platform length with spawns on it, per bot: about one screen
    static final double KILL_S = 10; // seconds a bot spends on one mob; a spawn point is up KILL_S of every KILL_S + its respawn delay
    static final double MIN_RESPAWN_S = 5; // Cosmic's delay at mobTime 0 (MapleMap.mobInterval); mobTime N > 0 is N seconds; mobRate is not used by the server

    private static final Set<Integer> NO_AREAS = Set.of(108, 109, 670, 680); // job tests, events, Amoria / wedding
    private static final int[][] NO_MAPS = {{103000800, 103000890}, {105070002, 105070002}, {106020000, 106029999}, {240050000, 240050999},
            {240070000, 240089999}, {610020000, 610039999}}; // Kerning PQ, Mushmom's grave, Mushroom Castle, Cave of Life, Neo City, Crimson Sky, Crimsonwood
    private static final int EVENT_AREA = 900;
    private static final Map<Integer, Integer> CAPS = new ConcurrentHashMap<>();
    private static final Map<Integer, Double> MEANS = new ConcurrentHashMap<>();
    private static final Map<Integer, Double> POPS = new ConcurrentHashMap<>();
    private static volatile Set<Integer> hot;

    static final int HARDER_SLACK = 4; // live: a slack of 10 on the hard side sent lv 13-14 to Moon Bunny and Hodori (lv 25-30), ~600 deaths an hour with potions left; the easy side keeps the full slack
    public static final int BAND_BELOW = 8, BAND_ABOVE = 12, OPEN_FROM = 90; // from OPEN_FROM up the classic list has no upper end; a training map is for his level from its mobs' level - 8 up to + 12, as the classic v84 training list is

    /** True when `level` is in the band of `map`: from its mobs' average level (one entry per spawn) minus BAND_BELOW up to it plus BAND_ABOVE. */
    public static boolean fits(int level, int map) {
        return fits(level, map, 0);
    }

    /** As `fits` with the band `slack` levels wider at both ends: a map a bit too easy or too hard, which he takes when the ones that fit are full. */
    public static boolean fits(int level, int map, int slack) {
        double mean = mean(map);
        return level >= mean - BAND_BELOW - Math.min(slack, HARDER_SLACK) && (level <= mean + BAND_ABOVE + slack || mean - BAND_BELOW >= OPEN_FROM);
    }

    /** The upper end of `fits` only: the map is not too easy for him. */
    public static boolean notTooEasy(int level, int map, int slack) {
        double mean = mean(map);
        return level <= mean + BAND_ABOVE + slack || mean - BAND_BELOW >= OPEN_FROM;
    }

    /** False for maps nobody grinds on: event, PQ / instance, quest-only, mini dungeon, boss and job-test maps. `mobs` are the ids on its spawn list. */
    public static boolean trainable(int map, Collection<Integer> mobs) {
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

    /** False for fly maps, which no bot can move on; swim maps are swum (BotSwim). */
    public static boolean walkable(int map) {
        return BotTravelMap.node(map).walkable();
    }

    static double mean(int map) {
        return MEANS.computeIfAbsent(map, m -> BotTravelMap.node(m).mobs().stream().mapToInt(id -> BotTravelMap.mob(id).level()).average().orElse(Integer.MAX_VALUE));
    }

    /** Levels an hour of the map's spawns pay at its own level (exp of one kill each by the spawn data's respawn, over the exp a level takes there): what draws a crowd to it. */
    static double popularity(int map) {
        return POPS.computeIfAbsent(map, id -> {
            Data m = data(id);
            double sum = 0;
            for (Data l : m == null || m.getChildByPath("life") == null ? List.<Data>of() : m.getChildByPath("life")) {
                int mobTime = DataTool.getInt("mobTime", l, 0);
                if ("m".equals(DataTool.getString(l.getChildByPath("type"))) && mobTime != -1) {
                    sum += BotTravelMap.mob(Integer.parseInt(DataTool.getString(l.getChildByPath("id")))).exp() * KILL_S / (KILL_S + Math.max(mobTime, MIN_RESPAWN_S));
                }
            }
            return sum / ExpTable.getExpNeededForLevel(Math.max(1, Math.min(200, (int) mean(id))));
        });
    }

    /** True for the top HOT_SHARE by popularity of the maps whose mobs' mean level is within HOT_SPAN of its own (the band a bot of that level draws from): the maps that fill up first and hold the crowd. */
    public static boolean hot(int map) {
        return hotspots().contains(map);
    }

    private static synchronized Set<Integer> hotspots() {
        if (hot == null) {
            List<Integer> all = new ArrayList<>();
            for (int m : BotTravelMap.reach(HENESYS, true, true).keySet()) {
                List<Integer> mobs = BotTravelMap.node(m).mobs();
                if (!mobs.isEmpty() && trainable(m, mobs)) {
                    all.add(m);
                }
            }
            Set<Integer> out = new HashSet<>();
            for (int m : all) {
                int near = 0, above = 0;
                for (int o : all) {
                    if (Math.abs(mean(o) - mean(m)) <= HOT_SPAN) {
                        near++;
                        above += popularity(o) > popularity(m) ? 1 : 0;
                    }
                }
                if (above < HOT_SHARE * near) {
                    out.add(m);
                }
            }
            hot = out;
        }
        return hot;
    }

    private static Data data(int id) {
        Data img = BotTravelMap.map(id);
        String link = img == null ? "" : DataTool.getString(img.getChildByPath("info/link"), "");
        return link.isEmpty() ? img : BotTravelMap.map(Integer.parseInt(link)); // linked maps share life and footholds, like MapFactory
    }

    /** Bots one training map takes: min(mobs standing / MOBS_PER_BOT, length of the platforms with spawns / PX_PER_BOT), between CAP_MIN and CAP_MAX. */
    public static int capOf(int map) {
        return roomOf(map);
    }

    /** The map's physical room. */
    static int roomOf(int map) {
        return CAPS.computeIfAbsent(map, id -> cap(data(id)));
    }

    /** capOf from the map data already read (the linked map's, if any). */
    static void capOf(int map, Data m) {
        CAPS.computeIfAbsent(map, id -> cap(m));
    }

    private static int cap(Data m) {
        if (m == null || m.getChildByPath("life") == null || m.getChildByPath("foothold") == null) {
            return CAP_MIN;
        }
        Map<Integer, String> groupOf = new HashMap<>();
        Map<String, Integer> length = new HashMap<>();
        for (Data layer : m.getChildByPath("foothold")) {
            for (Data group : layer) {
                for (Data fh : group) {
                    String key = layer.getName() + "/" + group.getName();
                    groupOf.put(Integer.parseInt(fh.getName()), key);
                    length.merge(key, Math.abs(DataTool.getInt("x2", fh, 0) - DataTool.getInt("x1", fh, 0)), Integer::sum);
                }
            }
        }
        double standing = 0;
        Set<String> used = new HashSet<>();
        for (Data l : m.getChildByPath("life")) {
            int mobTime = DataTool.getInt("mobTime", l, 0);
            if ("m".equals(DataTool.getString(l.getChildByPath("type"))) && mobTime != -1) {
                standing += KILL_S / (KILL_S + Math.max(mobTime, MIN_RESPAWN_S));
                used.add(groupOf.get(DataTool.getInt("fh", l, 0)));
            }
        }
        double px = used.stream().filter(length::containsKey).mapToInt(length::get).sum();
        return Math.max(CAP_MIN, Math.min(CAP_MAX, (int) Math.round(Math.min(standing / MOBS_PER_BOT, px / PX_PER_BOT))));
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

    /** The home town of a Cygnus (Ereve) or Aran (Rien) job, else 0: he hangs out there like Explorers do in Henesys. */
    static int home(int job) {
        return switch (server.bot.JobFamily.of(job)) {
            case CYGNUS -> EREVE;
            case ARAN -> RIEN;
            default -> 0;
        };
    }

    static List<double[]> towns(int level) {
        return towns(level, 0);
    }

    /** The towns a bot of this level may hang out in, with their weight; `home` (a family's own town, 0 = none) counts like Henesys. */
    static List<double[]> towns(int level, int home) {
        List<double[]> out = new ArrayList<>();
        if (home != 0 && walkable(home)) {
            out.add(new double[]{home, HOME_WEIGHT});
        }
        out.add(new double[]{FREE_MARKET, FM_WEIGHT});
        out.add(new double[]{HENESYS, HOME_WEIGHT});
        out.add(new double[]{KERNING, HOME_WEIGHT});
        Zone victoria = ZONES.get(0);
        for (int t : new int[]{ELLINIA, PERION, LITH, SLEEPYWOOD, NAUTILUS}) {
            out.add(new double[]{t, SMALL_TOWN_WEIGHT * fit(level, victoria)});
        }
        for (Zone z : ZONES) {
            if (z.town() != 0 && walkable(z.town()) && !BotTravelMap.node(z.town()).swim() && level >= z.lo()) { // a town below his zone's level would strand him: no boat fare, nothing to fight; a swim town has no platforms to hang out on
                out.add(new double[]{z.town(), ZONE_TOWN_WEIGHT * fit(level, z)});
            }
        }
        return out;
    }
}
