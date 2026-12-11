package server.bot.life;

import server.bot.BotStats;
import server.bot.BotUptime;
import server.bot.brain.BotData;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * What a bot really got an hour on each map he trained (exp, and mesos plus loot at ledger price), per server-up hour, as an EWMA kept in his notes (`farm:` line).
 * His map choice scales a map's worth by how well it paid him against what was predicted, relative to his other maps, trusting it more as samples grow.
 */
public final class BotMapLearn {
    // Behaviour constants, not game formulas:
    static final int TRUST = 3; // samples at which what he learned counts as much as the prediction
    static final double ALPHA_MIN = 0.2; // an old sample fades by this much per new one at the least
    static final long MIN_MS = 180_000; // a stay shorter than this says nothing about a map
    static final long SAMPLE_MS = 600_000; // a long stay is booked every this much up-time

    /** `n` samples; real exp and money (mesos + loot value) an hour; the predicted exp and drop mesos per swing of the same stays. */
    record Row(int n, double exp, double money, double pexp, double pdrop) {
    }

    /** Counters at the start of the stay he is in; map -1 for none. */
    public static final class Meter {
        int map = -1;
        long at, exp, money;

        int map() {
            return map;
        }
    }

    private static final Map<Integer, Map<Integer, Row>> ROWS = new ConcurrentHashMap<>();

    private BotMapLearn() {
    }

    /** Called every tick with the map he trains on now (-1 when he is elsewhere): books the stay that ended or ran long, starts the next. */
    static void watch(int charId, Meter m, int onMap, BotStats s, Supplier<double[]> predicted) {
        long up = BotUptime.now(), money = s.mesosEver + s.mesos + s.loot;
        if (m.map >= 0 && (onMap != m.map || up - m.at >= SAMPLE_MS)) {
            if (up - m.at >= MIN_MS) {
                book(charId, m.map, (up - m.at) / 3_600_000.0, s.expEver - m.exp, money - m.money, predicted.get());
            }
            m.map = -1;
        }
        if (m.map < 0 && onMap >= 0) {
            m.map = onMap;
            m.at = up;
            m.exp = s.expEver;
            m.money = money;
        }
    }

    static void book(int charId, int map, double hours, long exp, long money, double[] predicted) {
        Map<Integer, Row> rows = rows(charId);
        Row r = rows.get(map);
        Row next = r == null ? new Row(1, exp / hours, money / hours, predicted[0], predicted[1]) : update(r, exp / hours, money / hours, predicted);
        rows.put(map, next);
        save(charId, rows);
    }

    static Row update(Row r, double exp, double money, double[] predicted) {
        double a = Math.max(ALPHA_MIN, 1.0 / (r.n() + 1));
        return new Row(r.n() + 1, r.exp() + a * (exp - r.exp()), r.money() + a * (money - r.money()), r.pexp() + a * (predicted[0] - r.pexp()), r.pdrop() + a * (predicted[1] - r.pdrop()));
    }

    /** Scale for a map's worth: 1 for a map he never trained on or whose stays match his others' realization of the prediction, under 1 when it paid him worse than predicted. `weight` is his drop share. */
    static double factor(Map<Integer, Row> rows, int map, double weight) {
        Row r = rows.get(map);
        if (r == null) {
            return 1;
        }
        double rho = (1 - weight) * ratio(r.exp(), r.pexp(), mean(rows, true)) + weight * ratio(r.money(), r.pdrop(), mean(rows, false));
        double t = r.n() / (double) (r.n() + TRUST);
        return Math.max(0, 1 + t * (rho - 1));
    }

    public static double factor(int charId, int map, double weight) {
        return factor(rows(charId), map, weight);
    }

    private static double ratio(double real, double predicted, double mean) {
        return predicted > 0 && mean > 0 ? real / predicted / mean : 1; // nothing predicted or nothing to compare with: no verdict
    }

    /** His average real/predicted over the maps he trained on (what one unit of prediction is worth to him). */
    private static double mean(Map<Integer, Row> rows, boolean exp) {
        double sum = 0;
        int n = 0;
        for (Row r : rows.values()) {
            double p = exp ? r.pexp() : r.pdrop();
            if (p > 0) {
                sum += (exp ? r.exp() : r.money()) / p;
                n++;
            }
        }
        return n == 0 ? 0 : sum / n;
    }

    private static Map<Integer, Row> rows(int charId) {
        return ROWS.computeIfAbsent(charId, id -> decode(line(BotData.notes(id))));
    }

    private static String line(String notes) {
        for (String l : notes == null ? new String[0] : notes.split("\n")) {
            if (l.startsWith("farm:")) {
                return l.substring(5).trim();
            }
        }
        return "";
    }

    static Map<Integer, Row> decode(String text) {
        Map<Integer, Row> out = new ConcurrentHashMap<>();
        for (String e : text.isEmpty() ? new String[0] : text.split("\\s+")) {
            try {
                String[] f = e.split("/");
                out.put(Integer.parseInt(f[0]), new Row(Integer.parseInt(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]), Double.parseDouble(f[4]), Double.parseDouble(f[5])));
            } catch (RuntimeException x) {
                // a damaged entry is a map he learns again
            }
        }
        return out;
    }

    static String encode(Map<Integer, Row> rows) {
        StringBuilder sb = new StringBuilder();
        rows.forEach((m, r) -> sb.append(m).append('/').append(r.n()).append('/').append(r.exp()).append('/').append(r.money()).append('/').append(r.pexp()).append('/').append(r.pdrop()).append(' '));
        return sb.toString().trim();
    }

    private static void save(int charId, Map<Integer, Row> rows) {
        StringBuilder keep = new StringBuilder();
        String notes = BotData.notes(charId);
        for (String l : notes == null ? new String[0] : notes.split("\n")) {
            if (!l.startsWith("farm:") && !l.isEmpty()) {
                keep.append(l).append('\n');
            }
        }
        BotData.notes(charId, keep + "farm: " + encode(rows) + "\n");
    }

    static void reset() {
        ROWS.clear();
    }
}
