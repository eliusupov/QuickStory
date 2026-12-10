package server.bot.brain;

import org.junit.jupiter.api.Test;
import server.bot.brain.BotLlmGateway.Prio;
import server.bot.brain.BotLlmGateway.Unavailable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The gateway with a fake model and a fake clock: order, deadline, breaker. */
class BotLlmGatewayTest {
    private final AtomicLong now = new AtomicLong(1_000);
    private final BotLlmGateway gw = new BotLlmGateway(now::get);

    /** Holds the single worker until released, so the queue fills behind it. */
    private CountDownLatch block() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        gw.submit(Prio.AMBIENT, null, 60_000, b -> {
            started.countDown();
            release.await();
            return "blocker";
        });
        assertTrue(started.await(2, TimeUnit.SECONDS));
        return release;
    }

    private static Unavailable failure(CompletableFuture<String> f) throws Exception {
        try {
            f.get(2, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            return assertInstanceOf(Unavailable.class, e.getCause());
        }
        throw new AssertionError("expected a failure");
    }

    @Test
    void tradeFirstThenDirectThenAmbient() throws Exception {
        CountDownLatch release = block();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());
        List<CompletableFuture<String>> all = new ArrayList<>();
        all.add(gw.submit(Prio.AMBIENT, "a", 60_000, b -> ran.add("ambient")  ? "x" : ""));
        all.add(gw.submit(Prio.DIRECT, "b", 60_000, b -> ran.add("direct1") ? "x" : ""));
        all.add(gw.submit(Prio.TRADE, "c", 60_000, b -> ran.add("trade") ? "x" : ""));
        all.add(gw.submit(Prio.DIRECT, "d", 60_000, b -> ran.add("direct2") ? "x" : ""));
        release.countDown();
        for (CompletableFuture<String> f : all) {
            f.get(2, TimeUnit.SECONDS);
        }
        assertEquals(List.of("trade", "direct1", "direct2", "ambient"), ran);
    }

    @Test
    void jobThatCannotStartInTimeIsDroppedSilently() throws Exception {
        CountDownLatch release = block();
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<String> stale = gw.submit(Prio.DIRECT, "p", 8_000, b -> {
            calls.incrementAndGet();
            return "late answer";
        });
        now.addAndGet(9_000);
        release.countDown();
        Unavailable u = failure(stale);
        assertTrue(u.silent);
        assertEquals(0, calls.get());
    }

    @Test
    void answerThatArrivesAfterTheDeadlineIsDropped() throws Exception {
        CompletableFuture<String> slow = gw.submit(Prio.DIRECT, "p", 8_000, b -> {
            now.addAndGet(9_000); // the model took too long
            return "too late";
        });
        assertTrue(failure(slow).silent);
    }

    @Test
    void newerLineOfTheSameKeyReplacesTheQueuedOne() throws Exception {
        CountDownLatch release = block();
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<String> first = gw.submit(Prio.DIRECT, "bot/player", 8_000, b -> "first");
        CompletableFuture<String> second = gw.submit(Prio.DIRECT, "bot/player", 8_000, b -> {
            calls.incrementAndGet();
            return "second";
        });
        release.countDown();
        assertTrue(failure(first).silent);
        assertEquals("second", second.get(2, TimeUnit.SECONDS));
        assertEquals(1, calls.get());
    }

    @Test
    void queueNeverExceedsEightAndKeepsTheBest() throws Exception {
        CountDownLatch release = block();
        List<CompletableFuture<String>> ambient = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            ambient.add(gw.submit(Prio.AMBIENT, "a" + i, 60_000, b -> "x"));
        }
        assertEquals(8, gw.queued());
        CompletableFuture<String> trade = gw.submit(Prio.TRADE, "t", 60_000, b -> "trade");
        assertEquals(8, gw.queued());
        assertTrue(failure(ambient.get(0)).silent); // the stalest of the lowest priority made room
        CompletableFuture<String> rejected = gw.submit(Prio.AMBIENT, "z", 60_000, b -> "x");
        assertTrue(rejected.isCompletedExceptionally() || gw.queued() == 8);
        release.countDown();
        assertEquals("trade", trade.get(2, TimeUnit.SECONDS));
    }

    @Test
    void breakerOpensAfterThreeFailuresThenCallsFailAtOnceAndLaterRecover() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            CompletableFuture<String> f = gw.submit(Prio.DIRECT, null, 8_000, b -> {
                calls.incrementAndGet();
                throw new java.io.IOException("LM Studio is down");
            });
            assertFalse(failure(f).silent);
            now.addAndGet(1_000);
        }
        assertEquals(3, calls.get());
        assertTrue(gw.open());
        Unavailable u = failure(gw.submit(Prio.TRADE, null, 8_000, b -> {
            calls.incrementAndGet();
            return "never";
        }));
        assertFalse(u.silent); // the caller uses its template
        assertEquals(3, calls.get());
        now.addAndGet(61_000);
        assertEquals("back", gw.submit(Prio.DIRECT, null, 8_000, b -> "back").get(2, TimeUnit.SECONDS));
    }

    @Test
    void failuresOlderThanThirtySecondsDoNotCount() throws Exception {
        for (int i = 0; i < 2; i++) {
            failure(gw.submit(Prio.DIRECT, null, 8_000, b -> {
                throw new java.io.IOException("x");
            }));
        }
        now.addAndGet(31_000);
        failure(gw.submit(Prio.DIRECT, null, 8_000, b -> {
            throw new java.io.IOException("x");
        }));
        assertFalse(gw.open());
    }
}
