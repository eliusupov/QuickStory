package server.bot.life;

import constants.game.ExpTable;
import constants.game.GameConstants;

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
public final class BotLife {
    public enum Type {LAZY, CAREFUL, AGGRESSIVE}

    public enum Activity {OFFLINE, TRAIN, TOWN, SHOP, SELL, AFK, FMSHOP}

    /** `full`: no training map has room for him. */
    record State(boolean needSupply, boolean sellDue, boolean shopWorthy, boolean merchant, boolean full) {
        State(boolean needSupply, boolean sellDue, boolean shopWorthy, boolean merchant) {
            this(needSupply, sellDue, shopWorthy, merchant, false);
        }

        State(boolean needSupply, boolean sellDue, boolean shopWorthy) {
            this(needSupply, sellDue, shopWorthy, false, false);
        }
    }

    // Behaviour constants, not game formulas:
    private static final double[] TYPE_SHARE = {0.30, 0.45, 0.25};
    private static final double MERCHANT_TRAIN = 0.4, MERCHANT_FM = 3; // a merchant trains this share as often and weighs Free Market time this many times
    private static final double[] TOWN_WANT = {0.40, 0.30, 0.15}; // how often a resident wants town life (company, the Free Market, a rest) when nothing else is due; otherwise he trains
    static final int[] SESSIONS_PER_DAY = {1, 2, 3};
    // TOWN, AFK, FMSHOP weights per type
    private static final int[][] SPLIT = {{40, 40, 20}, {35, 25, 30}, {30, 15, 50}};
    static final int SESSION_MIN_MIN = 40, SESSION_MAX_MIN = 120;
    static final int ACTIVITY_MIN_MIN = 5, ACTIVITY_MAX_MIN = 20;
    private static final double[] HABIT_SHARE = {0.50, 0.35, 0.15};
    private static final int[] HABIT_WEIGHT = {1, 3, 8, 20};
    private static final int[][] BUDGET_MIN = {{60, 120}, {180, 240}, {300, 360}, {600, 960}};
    private static final int[][] SESSION_MIN = {{40, 80}, {60, 150}, {120, 300}, {600, 960}};
    private static final long REST_DEAD_MS = 45L * 60_000, REST_RAMP_MS = 2L * 3600_000, OVERDUE_MS = 36L * 3600_000;
    private static final int FAVOURITE_TRADES = 2, YOUNG_LEVEL = 30;
    private static final double FAVOURITE_ONLINE = 0.8;
    private static final int FAVOURITE_PARTIES = 3;
    private static final long NEWCOMER_PERIOD_MS = 2L * 24 * 3600 * 1000;
    static final int TOWN_CAP = 60, FM_CAP = 100; // bots hanging out in one town map; the Free Market entrance holds the most (400 packed it with 3000 residents)
    private static final double OWNER_LOW_LEVELS_H = 4.0;
    private static final double OWNER_RAW_EXP_PER_H_31 = 260_000;

    private BotLife() {}

    public static Type type(int charId) {
        Random r = new Random(charId);
        r.nextLong(); // first draws of neighbouring seeds are correlated
        r.nextLong();
        double d = r.nextDouble();
        return d < TYPE_SHARE[0] ? Type.LAZY : d < TYPE_SHARE[0] + TYPE_SHARE[1] ? Type.CAREFUL : Type.AGGRESSIVE;
    }

    /** With his usual map full: whether he makes do with a worse one (else he does something else in town), by how much his kind wants town life. */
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

    public static final class Pace {
        public double onlineH;
        public double ownerH;
        public long offAt;
        public int trades;
        public int playedToday;
        String persona;
        LocalDate day;
        double todayH;
        public final Map<Integer, Integer> parties = new TreeMap<>();

        void gained(int level, long exp) {
            ownerH += exp / ownerExpPerHour(level);
        }

        void online(double h, LocalDate today) {
            if (!today.equals(day)) {
                day = today;
                todayH = 0;
                playedToday = 0;
            }
            onlineH += h;
            todayH += h;
            playedToday = (int) Math.round(todayH * 60);
        }

        double ratio() {
            return onlineH > 0 ? ownerH / onlineH : 0;
        }

        public static Pace load(String text) {
            Pace p = new Pace();
            if (text == null) {
                return p;
            }
            try {
                for (String kv : text.trim().split("\\s+")) {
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
                        case "played" -> p.playedToday = Integer.parseInt(v);
                        case "off" -> p.offAt = Long.parseLong(v);
                        case "trade" -> p.trades = Integer.parseInt(v);
                        case "persona" -> p.persona = v;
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
            } catch (RuntimeException e) {
                return new Pace();
            }
            return p;
        }

        public String text() {
            StringBuilder party = new StringBuilder();
            parties.forEach((id, n) -> party.append(party.length() > 0 ? "," : "").append(id).append(':').append(n));
            return "online=" + onlineH + " owner=" + ownerH + " day=" + (day == null ? "" : day)
                    + " today=" + todayH + " played=" + playedToday + " off=" + offAt + " trade=" + trades + " party=" + party + (persona == null ? "" : " persona=" + persona) + "\n";
        }
    }

    static Activity next(Type t, State s, Random r) {
        if (s.needSupply()) {
            return Activity.SHOP;
        }
        if (s.sellDue()) {
            return Activity.SELL;
        }
        if (!s.full() && r.nextDouble() < (1 - TOWN_WANT[t.ordinal()]) * (s.merchant() ? MERCHANT_TRAIN : 1)) {
            return Activity.TRAIN;
        }
        int[] w = SPLIT[t.ordinal()].clone();
        if (!s.shopWorthy()) {
            w[0] += w[2];
            w[2] = 0;
        } else if (s.merchant()) {
            w[2] *= MERCHANT_FM;
        }
        int pick = r.nextInt(w[0] + w[1] + w[2]);
        if ((pick -= w[0]) < 0) {
            return Activity.TOWN;
        }
        return pick - w[1] < 0 ? Activity.AFK : Activity.FMSHOP;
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

    static boolean favourite(boolean buddy, int parties, int trades) {
        return buddy || parties >= FAVOURITE_PARTIES || trades >= FAVOURITE_TRADES;
    }

    enum Habit { CASUAL, REGULAR, HARDCORE, NOLIFE }

    /** owner: the top 2% of each class by their best character play nonstop (no-lifers); chosen at each start, they stay ahead. */
    static final double NOLIFE_SHARE = 0.02;
    static volatile Set<Integer> nolifeAccs = Set.of(), nolifeChars = Set.of();

    /** rows: {account, character, level, job}; per class line (Explorer, Cygnus, Aran, Evan; no beginner stages), the best character of its top NOLIFE_SHARE of accounts (at least one), by level, then the older character. */
    static void pickNolifers(List<int[]> rows) {
        Map<Integer, int[]> best = new java.util.HashMap<>(); // account -> its best character
        for (int[] x : rows) {
            best.merge(x[0], x, (a, b) -> a[2] != b[2] ? (a[2] > b[2] ? a : b) : (a[1] < b[1] ? a : b));
        }
        Map<Integer, List<int[]>> byClass = new java.util.HashMap<>();
        for (int[] x : best.values()) {
            if (!server.bot.JobFamily.beginner(x[3])) {
                byClass.computeIfAbsent(server.bot.JobFamily.line(x[3]), k -> new ArrayList<>()).add(x);
            }
        }
        Set<Integer> accs = new java.util.HashSet<>(), chars = new java.util.HashSet<>();
        for (List<int[]> cls : byClass.values()) {
            cls.sort((x, y) -> x[2] != y[2] ? Integer.compare(y[2], x[2]) : Integer.compare(x[1], y[1]));
            for (int[] x : cls.subList(0, (int) Math.max(1, Math.round(cls.size() * NOLIFE_SHARE)))) {
                accs.add(x[0]);
                chars.add(x[1]);
            }
        }
        nolifeAccs = Set.copyOf(accs);
        nolifeChars = Set.copyOf(chars);
    }

    public static boolean nolife(int charId) {
        return nolifeChars.contains(charId);
    }

    /** A no-lifer's alts never log in: he plays his main. */
    static boolean benched(int accId, int charId) {
        return nolifeAccs.contains(accId) && !nolifeChars.contains(charId);
    }

    private static Random seeded(long seed) {
        Random r = new Random(seed);
        r.nextLong(); // first draws of neighbouring seeds are correlated
        r.nextLong();
        return r;
    }

    // owner: a world of ~4000 with a steady stream of newcomers; an account lives ~40 days, and sometimes takes 1-5 days off
    static final double LIFE_DAYS = 40, AWAY_START = 0.03;
    static final int AWAY_MAX_DAYS = 5;

    /** Quit for good (an exponential life from his first day, so the seed world leaves gradually, not in a wave) or a few days away; owner: a no-lifer never quits, only takes days off. */
    static boolean absent(int accId, LocalDate born, LocalDate today) {
        return born != null && (habit(accId) != Habit.NOLIFE && gone(accId, born, today) || away(accId, today));
    }

    static boolean gone(int accId, LocalDate born, LocalDate today) {
        double u = seeded(accId * 7919L + 17).nextDouble();
        return today.toEpochDay() - born.toEpochDay() >= Math.max(1, Math.ceil(-LIFE_DAYS * Math.log(1 - u)));
    }

    static boolean away(int accId, LocalDate today) {
        for (int back = 0; back < AWAY_MAX_DAYS; back++) { // a spell that began `back` days ago and lasts longer than that
            Random r = seeded(accId * 104729L + today.toEpochDay() - back);
            if (r.nextDouble() < AWAY_START && r.nextInt(AWAY_MAX_DAYS) >= back) {
                return true;
            }
        }
        return false;
    }

    static Habit habit(int accId) {
        if (nolifeAccs.contains(accId)) {
            return Habit.NOLIFE;
        }
        double d = seeded(accId * 0x9E3779B97F4A7C15L + 1).nextDouble();
        return d < HABIT_SHARE[0] ? Habit.CASUAL : d < HABIT_SHARE[0] + HABIT_SHARE[1] ? Habit.REGULAR : Habit.HARDCORE;
    }

    private static int between(int[] range, Random r) {
        return range[0] + r.nextInt(range[1] - range[0] + 1);
    }

    static int budgetMin(int accId, LocalDate day) {
        int[] range = BUDGET_MIN[habit(accId).ordinal()];
        return range[0] + 15 * seeded(accId * 31L + day.toEpochDay()).nextInt((range[1] - range[0]) / 15 + 1); // a new pick each day, in 15 min steps
    }

    static int sessionMin(int accId, Random r) {
        return between(SESSION_MIN[habit(accId).ordinal()], r);
    }

    static double weight(int accId, long offMs, int playedTodayMin, boolean isProtected, int level) {
        if (playedTodayMin >= budgetMin(accId, LocalDate.now())) {
            return 0;
        }
        double rest = Math.min(1.0, Math.max(0, (double) (offMs - REST_DEAD_MS) / REST_RAMP_MS));
        int boost = isProtected ? 3 : level < YOUNG_LEVEL ? 2 : 1;
        return HABIT_WEIGHT[habit(accId).ordinal()] * rest * boost;
    }

    static boolean overdue(long offMs) {
        return offMs >= OVERDUE_MS;
    }

    static boolean newcomerDue(long elapsedMs, Random r) {
        return r.nextDouble() < (double) elapsedMs / NEWCOMER_PERIOD_MS;
    }

    private static int cap(int map) {
        return map == BotZones.FREE_MARKET ? FM_CAP : TOWN_CAP;
    }

    private static boolean open(int town, Map<Integer, Integer> botsHere) {
        return botsHere.getOrDefault(town, 0) < cap(town);
    }

    /** A town for a bot of `level` to hang out in: by BotZones' weights among the towns that are not full. */
    static int pickTown(int level, Map<Integer, Integer> botsHere, Random r) {
        return pickTown(level, 0, botsHere, r);
    }

    /** As above for a family with a town of its own (BotZones.home). */
    static int pickTown(int level, int home, Map<Integer, Integer> botsHere, Random r) {
        List<double[]> towns = BotZones.towns(level, home);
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
