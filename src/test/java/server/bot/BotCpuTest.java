package server.bot;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** CPU cost of the shared tick path: wall time per Bot.step on a live hunt. Prints, asserts only that it ran. */
@Tag("sim")
class BotCpuTest {
    private static final int WARMUP = 2_000, TICKS = 20_000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void oneBot() throws Exception {
        try (BotSim s = BotEval.hunt(100020000, false)) {
            report("1 bot", measure(s));
        }
    }

    @Test
    void fiveBotsOnOneMap() throws Exception {
        try (BotSim s = BotEval.hunt(100020000, false)) {
            for (int i = 0; i < 4; i++) {
                s.addBot(60 + i, "CpuBot" + i, new Point(s.bot.getPosition().x + 40 * (i + 1), s.bot.getPosition().y));
            }
            report("5 bots", measure(s));
        }
    }

    /** Sorted per-tick nanoseconds of the bots' own steps (the sim's mob AI is not timed). */
    private static long[] measure(BotSim s) {
        List<Bot> bots = new ArrayList<>(List.of(s.self));
        bots.addAll(s.extra);
        long[] ns = new long[TICKS];
        for (int t = 0; t < WARMUP + TICKS; t++) {
            s.live.tick(BotClock.now(), BotSim.STEP_MS);
            long t0 = System.nanoTime();
            for (Bot b : bots) {
                try {
                    b.step();
                } catch (Throwable e) {
                    s.tickErrors.add(e);
                }
            }
            if (t >= WARMUP) {
                ns[t - WARMUP] = System.nanoTime() - t0;
            }
            BotClock.advance(BotSim.STEP_MS);
        }
        assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        Arrays.sort(ns);
        return ns;
    }

    private static void report(String what, long[] ns) {
        double mean = Arrays.stream(ns).average().orElse(0) / 1000;
        double p99 = ns[(int) (ns.length * 0.99)] / 1000.0;
        System.out.printf("CPU %s: mean %.1f us per tick (all bots), p99 %.1f us, max %.1f us; one 16 ms tick budget = %.0f x the mean, %.0f x the p99%n",
                what, mean, p99, ns[ns.length - 1] / 1000.0, 16000 / mean, 16000 / p99);
        assertTrue(mean > 0);
    }
}
