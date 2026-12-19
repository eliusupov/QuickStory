package server.bot.move;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;

/**
 * Route choice inside a map. Every edge of the platform graph is a valid hop (BotNavGraph's engine check); what differs per bot is only which of the valid
 * routes it takes: each edge costs its modelled time (walk to the takeoff, the hop) times a per-bot factor in [1, 1 + TOL] (seeded noise plus a style's liking
 * of the hop kind), so the route chosen is never more than TOL longer than the fastest. The shared learning (BotRouteLearn) multiplies on top and may exceed TOL.
 * Numbers and their sources: docs/work-plan/specs/PATHING.md.
 */
public final class BotPath {
    enum Style { CAUTIOUS, AGILE, CASUAL }

    /** `seed` fixes the bot's noise; null profile = the plain fewest-hops route. */
    record Profile(long seed, Style style) {
        /** Style from the persona's risk (0..100). */
        static Profile of(int charId, int risk) {
            return new Profile(mix(charId * 0x9E3779B97F4A7C15L + 1), risk >= RISK_AGILE ? Style.AGILE : risk <= RISK_CAUTIOUS ? Style.CAUTIOUS : Style.CASUAL);
        }
    }

    public static final double TOL = 0.25; // the owner: alternatives up to 25% longer than the best
    static final int RISK_AGILE = 60, RISK_CAUTIOUS = 35; // persona.risk at or above / at or below
    static final double STOP_PER_S = 0.0909; // owner's stops while moving: 970 stops of 0.7 - 5 s between MOVE_PLAYER packets per 10,666 s of moving
    static final int[] STOP_MS = {190, 250, 387, 500, 511, 521, 732, 1031, 1537, 2546, 4437}; // their lengths (gap - 510), p0, p10 .. p100

    private BotPath() {
    }

    /** Every number the movement texture uses, for the check against the spec's source table. */
    static Map<String, Double> numbers() {
        Map<String, Double> m = new HashMap<>();
        m.put("TOL", TOL);
        m.put("RISK_AGILE", (double) RISK_AGILE);
        m.put("RISK_CAUTIOUS", (double) RISK_CAUTIOUS);
        m.put("STOP_PER_S", STOP_PER_S);
        for (int i = 0; i < STOP_MS.length; i++) {
            m.put("STOP_MS_P" + i * 10, (double) STOP_MS[i]);
        }
        m.put("TELEPORT_MIN_LEG", (double) BotSkillMove.TELEPORT_MIN_LEG);
        m.put("FLASH_MIN_LEG", (double) BotSkillMove.FLASH_MIN_LEG);
        m.put("PRIOR", (double) BotRouteLearn.PRIOR);
        m.put("ALPHA_MIN", BotRouteLearn.ALPHA_MIN);
        m.put("SAVE_MS", (double) BotRouteLearn.SAVE_MS);
        return m;
    }

    /** A stop's length: the owner's distribution, interpolated between its deciles. */
    static int stopMs(Random r) {
        double at = r.nextDouble() * (STOP_MS.length - 1);
        int i = (int) at;
        return (int) (STOP_MS[i] + (at - i) * (STOP_MS[Math.min(i + 1, STOP_MS.length - 1)] - STOP_MS[i]));
    }

    public static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit(Profile p, BotNav.Edge e) {
        long h = mix(p.seed() ^ ((long) e.from() << 40) ^ ((long) e.to() << 20) ^ ((long) e.x() << 8) ^ e.kind().ordinal() * 31L ^ e.landX() * 0x632BE59BD9B4E019L);
        return (h >>> 11) / (double) (1L << 53);
    }

    /** How little the style likes this hop kind: 0 likes, 1 dislikes. */
    private static double dislike(Style s, BotNav.Kind k) {
        boolean climb = k == BotNav.Kind.ROPE || k == BotNav.Kind.LADDER, leap = k == BotNav.Kind.JUMP || k == BotNav.Kind.DROP;
        return switch (s) {
            case CAUTIOUS -> climb ? 0 : leap ? 1 : 0.5;
            case AGILE -> climb ? 1 : leap ? 0 : 0.5;
            case CASUAL -> 0.5;
        };
    }

    /** The bot's own factor for this edge, in [1, 1 + TOL]. */
    static double factor(Profile p, BotNav.Edge e) {
        return 1 + TOL * (0.5 * unit(p, e) + 0.5 * dislike(p.style(), e.kind()));
    }

    /** Modelled time of the hop itself (after the walk to its takeoff), ms. */
    static double hopMs(BotNav nav, BotNav.Edge e) {
        BotNav.Plat f = nav.plats.get(e.from());
        double fy = f == null ? e.toY() : f.y(), s;
        switch (e.kind()) {
            case JUMP -> s = BotNavGraph.airtime((int) (fy - e.toY()));
            case DROP -> s = Math.sqrt(2 * Math.max(0, e.toY() - fy) / BotNavGraph.GRAVITY);
            case ROPE, LADDER -> s = (Math.abs(fy - e.toY()) + BotNavGraph.viaClimb(e)) / BotNavGraph.CLIMB_PX_S;
            default -> s = 0;
        }
        return Double.isNaN(s) ? 0 : s * 1000;
    }

    /** The cheapest route for this bot from platform `from` (standing at x) to `to`, without the edges in `avoid`; null when none. */
    static List<BotNav.Edge> route(BotNav nav, Profile p, int from, int to, int x, Set<BotNav.Edge> avoid) {
        return route(nav, p, from, to, x, avoid, 0);
    }

    /** `need`: the levels a body's stats ask of a jump (BotNavGraph.need); 0 takes every edge. */
    static List<BotNav.Edge> route(BotNav nav, Profile p, int from, int to, int x, Set<BotNav.Edge> avoid, int need) {
        Map<Integer, Double> dist = new HashMap<>();
        Map<Integer, Integer> at = new HashMap<>();
        Map<Integer, BotNav.Edge> prev = new HashMap<>();
        PriorityQueue<double[]> q = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        Map<String, BotRouteLearn.Row> rows = null; // the map's learned rows, fetched at the first edge
        dist.put(from, 0.0);
        at.put(from, x);
        q.add(new double[]{0, from});
        while (!q.isEmpty()) {
            double[] cur = q.poll();
            int plat = (int) cur[1];
            if (cur[0] > dist.getOrDefault(plat, Double.MAX_VALUE)) {
                continue;
            }
            if (plat == to) {
                break;
            }
            for (BotNav.Edge e : nav.graph.getOrDefault(plat, List.of())) {
                if (avoid.contains(e) || e.to() == from || !nav.usable(e, need)) {
                    continue;
                }
                double walk = Math.abs(at.get(plat) - e.x()) * 1000 / BotNavGraph.WALK_SPEED;
                if (rows == null) {
                    rows = BotRouteLearn.rows(nav.mapId);
                }
                BotRouteLearn.Row row = BotRouteLearn.row(rows, e); // one lookup for both terms
                double c = cur[0] + (walk + BotRouteLearn.hopMs(row, hopMs(nav, e))) * factor(p, e) * BotRouteLearn.penalty(row);
                if (c < dist.getOrDefault(e.to(), Double.MAX_VALUE)) {
                    dist.put(e.to(), c);
                    at.put(e.to(), BotNavGraph.arriveX(e));
                    prev.put(e.to(), e);
                    q.add(new double[]{c, e.to()});
                }
            }
        }
        if (!prev.containsKey(to)) {
            return from == to ? List.of() : null;
        }
        List<BotNav.Edge> out = new ArrayList<>();
        for (int pl = to; pl != from; pl = prev.get(pl).from()) {
            out.add(0, prev.get(pl));
        }
        return out;
    }
}
