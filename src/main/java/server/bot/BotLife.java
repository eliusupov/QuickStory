package server.bot;

import constants.game.ExpTable;
import constants.game.GameConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Director decision logic for resident bots: personality, daily pace, rotation, gravitation.
 * Owner reference (archer Xpower): lv1->31 in ~4 h active (Dec 6-7 logs), lv31->32 86,784 EXP in 0.33 h (client-truth.log).
 */
final class BotLife {
    enum Type {LAZY, CAREFUL, AGGRESSIVE}

    enum Activity {OFFLINE, TRAIN, TOWN, SHOP, SELL, AFK, FMSHOP}

    record State(double ratio, double todayH, boolean needSupply, boolean sellDue, boolean shopWorthy) {}

    // Behaviour constants, not game formulas:
    private static final double[] TYPE_SHARE = {0.30, 0.45, 0.25};
    private static final double[] PACE_TARGET = {0.15, 0.25, 0.40};
    private static final double PACE_CAP = 1.0;
    private static final double[] ONLINE_H_PER_DAY = {2, 3, 5};
    static final int[] SESSIONS_PER_DAY = {1, 2, 3};
    // TOWN, SHOP, AFK, FMSHOP weights per type
    private static final int[][] SPLIT = {{40, 10, 40, 10}, {35, 25, 25, 15}, {30, 30, 15, 25}};
    static final int SESSION_MIN_MIN = 40, SESSION_MAX_MIN = 120;
    static final int ACTIVITY_MIN_MIN = 5, ACTIVITY_MAX_MIN = 20;
    private static final double FAVOURITE_ONLINE = 0.8;
    private static final int FAVOURITE_PARTIES = 3;
    private static final long NEWCOMER_PERIOD_MS = 2L * 24 * 3600 * 1000;
    private static final int TOWN_CAP = 60, FM_CAP = 400; // for 1000 residents; the Free Market holds the most
    private static final double GRAVITATION = 0.4;
    private static final double OWNER_LOW_LEVELS_H = 4.0;
    private static final double OWNER_RAW_EXP_PER_H_31 = 260_000;

    private BotLife() {}

    static Type type(int charId) {
        Random r = new Random(charId);
        r.nextLong(); // first draws of neighbouring seeds are correlated
        r.nextLong();
        double d = r.nextDouble();
        return d < TYPE_SHARE[0] ? Type.LAZY : d < TYPE_SHARE[0] + TYPE_SHARE[1] ? Type.CAREFUL : Type.AGGRESSIVE;
    }

    static double paceTarget(Type t) {
        return Math.min(PACE_CAP, PACE_TARGET[t.ordinal()]);
    }

    static double dailyBudgetH(Type t) {
        return ONLINE_H_PER_DAY[t.ordinal()];
    }

    static double ownerExpPerHour(int level) {
        if (level <= 30) {
            double sum = 0;
            for (int l = 1; l <= 30; l++) {
                sum += ExpTable.getExpNeededForLevel(l);
            }
            return sum / OWNER_LOW_LEVELS_H;
        }
        return OWNER_RAW_EXP_PER_H_31 * GameConstants.getExpRateForLevel(level) / GameConstants.getExpRateForLevel(31);
    }

    static final class Pace {
        double onlineH;
        double ownerH;
        LocalDate day;
        double todayH;
        final Map<Integer, Integer> parties = new TreeMap<>();

        void gained(int level, long exp) {
            ownerH += exp / ownerExpPerHour(level);
        }

        void online(double h, LocalDate today) {
            if (!today.equals(day)) {
                day = today;
                todayH = 0;
            }
            onlineH += h;
            todayH += h;
        }

        double ratio() {
            return onlineH > 0 ? ownerH / onlineH : 0;
        }

        static Pace load(Path file) {
            Pace p = new Pace();
            if (!Files.isRegularFile(file)) {
                return p;
            }
            try {
                for (String kv : Files.readString(file).trim().split("\\s+")) {
                    int eq = kv.indexOf('=');
                    if (eq < 0) {
                        continue;
                    }
                    String k = kv.substring(0, eq), v = kv.substring(eq + 1);
                    switch (k) {
                        case "online" -> p.onlineH = Double.parseDouble(v);
                        case "owner" -> p.ownerH = Double.parseDouble(v);
                        case "day" -> p.day = v.isEmpty() ? null : LocalDate.parse(v);
                        case "today" -> p.todayH = Double.parseDouble(v);
                        case "party" -> {
                            for (String e : v.split(",")) {
                                String[] a = e.split(":");
                                if (a.length == 2) {
                                    p.parties.put(Integer.parseInt(a[0]), Integer.parseInt(a[1]));
                                }
                            }
                        }
                        default -> { }
                    }
                }
            } catch (IOException | RuntimeException e) {
                return new Pace();
            }
            return p;
        }

        void save(Path file) throws IOException {
            StringBuilder party = new StringBuilder();
            parties.forEach((id, n) -> party.append(party.length() > 0 ? "," : "").append(id).append(':').append(n));
            String line = "online=" + onlineH + " owner=" + ownerH + " day=" + (day == null ? "" : day)
                    + " today=" + todayH + " party=" + party;
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, line + System.lineSeparator());
        }
    }

    static Activity next(Type t, State s, Random r) {
        if (s.todayH() >= dailyBudgetH(t)) {
            return Activity.OFFLINE;
        }
        if (s.needSupply()) {
            return Activity.SHOP;
        }
        if (s.sellDue()) {
            return Activity.SELL;
        }
        if (s.ratio() < paceTarget(t)) {
            return Activity.TRAIN;
        }
        int[] w = SPLIT[t.ordinal()].clone();
        if (!s.shopWorthy()) {
            w[0] += w[3];
            w[3] = 0;
        }
        int pick = r.nextInt(w[0] + w[1] + w[2] + w[3]);
        if ((pick -= w[0]) < 0) {
            return Activity.TOWN;
        }
        if ((pick -= w[1]) < 0) {
            return Activity.SHOP;
        }
        return (pick - w[2]) < 0 ? Activity.AFK : Activity.FMSHOP;
    }

    static List<Integer> logins(Map<Integer, Double> budgetLeftH, int need, Random r) {
        List<Map.Entry<Integer, Double>> pool = new ArrayList<>();
        for (Map.Entry<Integer, Double> e : budgetLeftH.entrySet()) {
            if (e.getValue() > 0) {
                pool.add(e);
            }
        }
        List<Integer> out = new ArrayList<>();
        while (out.size() < need && !pool.isEmpty()) {
            double total = 0;
            for (Map.Entry<Integer, Double> e : pool) {
                total += e.getValue();
            }
            double x = r.nextDouble() * total;
            int i = 0;
            while (i < pool.size() - 1 && (x -= pool.get(i).getValue()) >= 0) {
                i++;
            }
            out.add(pool.remove(i).getKey());
        }
        return out;
    }

    static boolean favouriteOnline(Random r) {
        return r.nextDouble() < FAVOURITE_ONLINE;
    }

    static boolean favourite(boolean buddy, int parties) {
        return buddy || parties >= FAVOURITE_PARTIES;
    }

    static boolean newcomerDue(long elapsedMs, Random r) {
        return r.nextDouble() < (double) elapsedMs / NEWCOMER_PERIOD_MS;
    }

    static int pickTraining(List<Integer> candidates, Map<Integer, Integer> legsToPlayer, Set<Integer> playerMaps, Set<Integer> invited) {
        int best = -1;
        int bestLegs = Integer.MAX_VALUE;
        for (int map : candidates) {
            if (playerMaps.contains(map) && !invited.contains(map)) {
                continue;
            }
            int legs = legsToPlayer.getOrDefault(map, Integer.MAX_VALUE);
            if (best == -1 || legs < bestLegs) {
                best = map;
                bestLegs = legs;
            }
        }
        return best;
    }

    private static int cap(int map) {
        return map == BotZones.FREE_MARKET ? FM_CAP : TOWN_CAP;
    }

    private static boolean open(int town, Map<Integer, Integer> botsHere) {
        return botsHere.getOrDefault(town, 0) < cap(town);
    }

    /** A town for a bot of `level` to hang out in: by BotZones' weights among the towns that are not full; sometimes the town a real player is in. */
    static int pickTown(int level, List<Integer> playerTowns, Map<Integer, Integer> botsHere, Random r) {
        if (!playerTowns.isEmpty() && r.nextDouble() < GRAVITATION && open(playerTowns.get(0), botsHere)) {
            return playerTowns.get(0);
        }
        List<double[]> towns = BotZones.towns(level);
        if (r.nextDouble() < BotZones.STRAY) {
            List<double[]> free = towns.stream().filter(t -> open((int) t[0], botsHere)).toList();
            if (!free.isEmpty()) {
                return (int) free.get(r.nextInt(free.size()))[0];
            }
        }
        double total = 0;
        for (double[] t : towns) {
            total += open((int) t[0], botsHere) ? t[1] : 0;
        }
        if (total <= 0) {
            return (int) towns.stream().min(Comparator.comparingInt(t -> botsHere.getOrDefault((int) t[0], 0))).get()[0];
        }
        double x = r.nextDouble() * total;
        int last = (int) towns.get(0)[0];
        for (double[] t : towns) {
            if (open((int) t[0], botsHere)) {
                last = (int) t[0];
                x -= t[1];
                if (x < 0) {
                    break;
                }
            }
        }
        return last;
    }
}
