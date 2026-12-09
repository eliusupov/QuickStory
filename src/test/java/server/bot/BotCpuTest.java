package server.bot;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import server.bot.move.BotNav;
import server.life.Monster;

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
        try (BotSim s = hunt()) {
            report("1 bot", measure(s));
        }
    }

    @Test
    void fiveBotsOnOneMap() throws Exception {
        try (BotSim s = hunt()) {
            for (int i = 0; i < 4; i++) {
                s.addBot(60 + i, "CpuBot" + i, new Point(s.bot.getPosition().x + 40 * (i + 1), s.bot.getPosition().y));
            }
            report("5 bots", measure(s));
        }
    }

    /** BotEval.hunt without its Mockito spy on the bot (every Character call through a spy costs reflection, which production never pays). */
    static BotSim hunt() throws Exception {
        BotSim s = new BotSim(false, 100020000, new Point(0, 0), new Point(0, 0), BotEval.SKILLS).live(100020000);
        s.stats(120, 90, 30);
        s.kit(4000, 1500, 100, 100);
        int n = 0;
        for (int[] m : s.natives) {
            if (n++ < 24) {
                s.mob(m[0], m[1], m[2]);
            }
        }
        BotNav nav = BotNav.of(s.map);
        BotNav.Plat home = nav.plats.values().stream().max(java.util.Comparator.<BotNav.Plat>comparingLong(pl -> s.map.getAllMonsters().stream()
                .filter(m -> m.getLevel() <= 50 && nav.platformAt(m.getPosition()) == pl.id()).count()).thenComparingInt(pl -> pl.x2() - pl.x1())).orElseThrow();
        s.bot.setPosition(BotEval.stand(s, home, home.cx()));
        s.owner.setPosition(BotEval.stand(s, home, home.cx() + 80));
        return s;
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
        System.out.println("CPU swings by the first bot: " + s.attacks().size() + ", mobs alive " + s.map.getAllMonsters().stream().filter(Monster::isAlive).count() + ", sim time " + (BotClock.now() % 1_000_000_000L));
        assertTrue(s.attacks().size() > 0, "he must be hunting");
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
