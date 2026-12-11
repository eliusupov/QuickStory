package server.bot.brain;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Spend per LLM feature from the response's usage tokens at Meta's prices. A feature whose daily budget is spent gets no calls until midnight server time (its callers use rules). */
public final class BotLlmBudget {
    public enum Feature {
        TRADE(0.50), DIRECT(0.50), AMBIENT(0), EVAL(0.05); // AMBIENT: no model, scripted reactions only

        final double dailyUsd;

        Feature(double dailyUsd) {
            this.dailyUsd = dailyUsd;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(BotLlmBudget.class);
    /** The hard daily cap across all features: the section 9 budgets added (TRADE + DIRECT). A raise needs the owner's yes. */
    public static final double TOTAL_DAILY_USD = 1.00;
    private static final int[] WARN_AT = {50, 80, 100};

    // $ per token: muse-ember-1.1 at $0.07 / $0.35 / $0.002 per 1M (input / output / cached input)
    static final double IN = 0.07 / 1e6, OUT = 0.35 / 1e6, CACHED = 0.002 / 1e6;

    private static final class Stat {
        long calls, in, out, cached, errors;
        double usd;
    }

    private final Supplier<LocalDate> today;
    private final double evalCap;
    private final Map<Feature, Double> spent = new EnumMap<>(Feature.class);
    private final Map<Feature, Stat> hour = new EnumMap<>(Feature.class);
    private final List<Long> latencies = new ArrayList<>();
    private LocalDate day;
    private double total;
    private int warned;

    /** evalCap > 0: every call counts against EVAL with that cap for the whole run (an eval's own tiny budget). */
    public BotLlmBudget(Supplier<LocalDate> today, double evalCap) {
        this.today = today;
        this.evalCap = evalCap;
    }

    public Feature featureFor(BotLlmGateway.Prio p) {
        return evalCap > 0 || p == null ? Feature.EVAL : Feature.valueOf(p.name());
    }

    private double cap(Feature f) {
        return f == Feature.EVAL && evalCap > 0 ? evalCap : f.dailyUsd;
    }

    private void roll() {
        LocalDate d = today.get();
        if (!d.equals(day)) {
            day = d;
            spent.clear();
            total = 0;
            warned = 0;
        }
    }

    public static double cost(long in, long out, long cached) {
        long c = Math.min(cached, in);
        return (in - c) * IN + c * CACHED + out * OUT;
    }

    private double totalCap() {
        return evalCap > 0 ? evalCap : TOTAL_DAILY_USD;
    }

    public synchronized boolean allow(Feature f) {
        roll();
        return spent.getOrDefault(f, 0.0) < cap(f) && total < totalCap();
    }

    synchronized int warned() {
        return warned;
    }

    public synchronized double total() {
        roll();
        return total;
    }

    public synchronized double spent(Feature f) {
        roll();
        return spent.getOrDefault(f, 0.0);
    }

    /** True when this call used up the feature's budget. */
    public synchronized boolean record(Feature f, long in, long out, long cached, long ms, boolean error) {
        roll();
        double usd = cost(in, out, cached);
        boolean was = spent.getOrDefault(f, 0.0) < cap(f);
        double now = spent.merge(f, usd, Double::sum);
        total += usd;
        for (int w : WARN_AT) {
            if (w > warned && total >= totalCap() * w / 100) {
                warned = w;
                log.warn("[llm] daily spend {}% of the ${} cap (${}): at 100% every feature uses rules until midnight", w, String.format("%.2f", totalCap()), String.format("%.4f", total));
            }
        }
        Stat s = hour.computeIfAbsent(f, k -> new Stat());
        s.calls++;
        s.in += in;
        s.out += out;
        s.cached += Math.min(cached, in);
        s.usd += usd;
        if (error) {
            s.errors++;
        }
        latencies.add(ms);
        return was && now >= cap(f);
    }

    /** The `[llm]` line for the hour since the last call of this, or null when nothing was called. Resets the hour. */
    public synchronized String hourly() {
        if (hour.isEmpty()) {
            return null;
        }
        long calls = 0, in = 0, out = 0, cached = 0, errors = 0;
        StringBuilder per = new StringBuilder();
        for (Map.Entry<Feature, Stat> e : hour.entrySet()) {
            Stat s = e.getValue();
            calls += s.calls;
            in += s.in;
            out += s.out;
            cached += s.cached;
            errors += s.errors;
            per.append(String.format(" %s=$%.4f/%d", e.getKey(), s.usd, s.calls));
        }
        latencies.sort(null);
        String line = String.format("[llm] last hour: calls=%d tokens in=%d out=%d cache=%d%% p50=%dms p95=%dms errors=%d |%s", calls, in, out,
                in == 0 ? 0 : cached * 100 / in, pct(50), pct(95), errors, per);
        hour.clear();
        latencies.clear();
        return line;
    }

    private long pct(int p) {
        return latencies.isEmpty() ? 0 : latencies.get(Math.min(latencies.size() - 1, (int) Math.ceil(latencies.size() * p / 100.0) - 1));
    }
}
