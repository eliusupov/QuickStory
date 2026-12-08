package server.bot;

import java.util.ArrayList;
import java.util.List;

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
    private static final double OUTSIDE = 0.05, EDGE = 0.3;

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
            if (z.town() != 0) {
                out.add(new double[]{z.town(), ZONE_TOWN_WEIGHT * fit(level, z)});
            }
        }
        return out;
    }
}
