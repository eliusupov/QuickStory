package server.bot;

import client.Character;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What bot_talk costs the tick at 2300-bot volume: a hunt tick with and without a flood of chat rows, and the rows a plain tick writes (none). */
@Tag("sim")
class BotTalkPerfTest {
    private static final int WARMUP = 1_000, TICKS = 10_000;
    // 2300 bots at about one line every 4 s each is ~575 rows/s, ~9 per 16 ms tick; the flood is 4x that
    private static final int ROWS_PER_TICK = 36;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void floodAddsNegligibleTickTime() throws Exception {
        AtomicInteger written = new AtomicInteger();
        BotTalk.capture(rows -> written.addAndGet(rows.size()));
        try (BotSim s = BotCpuTest.hunt()) {
            double quiet = mean(measure(s, 0, null));
            BotTalk.flush();
            assertEquals(0, written.get(), "a plain tick writes no interaction rows");
            Character bot = s.bot;
            double flood = mean(measure(s, ROWS_PER_TICK, bot));
            BotTalk.flush();
            System.out.printf("PERF tick without rows %.1f us, with %d rows per tick (~%d rows/s) %.1f us, added %.2f us = %.3f%% of a 16 ms tick; %d rows written%n",
                    quiet / 1000, ROWS_PER_TICK, ROWS_PER_TICK * 62, flood / 1000, (flood - quiet) / 1000, (flood - quiet) / 160_000, written.get());
            assertTrue(flood - quiet < 800_000, "under 5% of a 16 ms tick for the whole flood");
            assertTrue(written.get() >= TICKS * ROWS_PER_TICK, "every row was queued and flushed: " + written.get());
        } finally {
            BotTalk.capture(null);
        }
    }

    @Test
    void botToBotKeepsOnlyCompactRows() throws Exception {
        List<BotTalk.Row> rows = new java.util.concurrent.CopyOnWriteArrayList<>();
        BotTalk.capture(rows::addAll);
        try (BotSim s = BotCpuTest.hunt()) {
            Character other = s.addBot(77, "bPerf2", new java.awt.Point(40, 0)).bot();
            BotTalk.emit(s.bot, other, BotTalk.Kind.TRADE_ITEM, BotTalk.Chan.TRADE, 1, 1, 0, () -> {
                throw new AssertionError("a bot to bot item row must not even build its text");
            }, null);
            BotTalk.emit(s.bot, other, BotTalk.Kind.TRADE_DONE, BotTalk.Chan.TRADE, 0, 0, 0, "x", null);
            BotTalk.flush();
            assertEquals(1, rows.size());
        } finally {
            BotTalk.capture(null);
        }
    }

    private static long[] measure(BotSim s, int rowsPerTick, Character bot) {
        List<Bot> bots = new java.util.ArrayList<>(List.of(s.self));
        bots.addAll(s.extra);
        long[] ns = new long[TICKS];
        for (int t = 0; t < WARMUP + TICKS; t++) {
            s.live.tick(BotClock.now(), BotSim.STEP_MS);
            long t0 = System.nanoTime();
            for (Bot b : bots) {
                b.step();
            }
            for (int i = 0; i < rowsPerTick; i++) {
                BotTalk.emit(bot, null, BotTalk.Kind.SAY, BotTalk.Chan.MAP, 0, 0, 0, "hi there, anyone selling a white scroll?", "template");
            }
            if (t >= WARMUP) {
                ns[t - WARMUP] = System.nanoTime() - t0;
            }
            if (t % 60 == 0) {
                BotTalk.flush();
            }
            BotClock.advance(BotSim.STEP_MS);
        }
        Arrays.sort(ns);
        return ns;
    }

    private static double mean(long[] ns) {
        return Arrays.stream(ns).average().orElse(0);
    }
}
