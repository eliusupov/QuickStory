package server.bot.brain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * The one door to the hosted model: a small bounded pool of workers (the request rate itself is held under the API limit by BotLlmClient). Calls wait in a priority queue (a player in an open trade first, a player talking to the bot
 * next, ambient map chat last), each with a deadline: a job that cannot start in time, or finishes late, is dropped and its future fails, so the caller says nothing.
 * Three failures in 30 s open a breaker for 60 s: calls then fail at once and the callers use their rule or template path.
 */
public final class BotLlmGateway {
    public enum Prio { TRADE, DIRECT, AMBIENT }

    /** Why a call gave no answer; callers fall back to a template or silence, never to chat text. */
    public static final class Unavailable extends Exception {
        /** True when the player's line is stale or overtaken (late, replaced, queue full): say nothing. False when the model is down or slow: a template may answer. */
        public final boolean silent;

        Unavailable(String why, boolean silent) {
            super(why, null, false, false);
            this.silent = silent;
        }
    }

    /** budgetMs: time left before the deadline, for the HTTP timeout. */
    public interface Call {
        String run(long budgetMs) throws Exception;
    }

    // behaviour, not game data
    static final int QUEUE_MAX = 8;
    static final int FAILS_TO_OPEN = 3;
    static final long FAIL_WINDOW_MS = 30_000;
    static final long OPEN_MS = 60_000;

    private static final class Job implements Comparable<Job> {
        final Prio prio;
        final long seq, deadline, queuedAt;
        final String key;
        final Call call;
        final CompletableFuture<String> out = new CompletableFuture<>();

        Job(Prio prio, long seq, long deadline, long queuedAt, String key, Call call) {
            this.prio = prio;
            this.seq = seq;
            this.deadline = deadline;
            this.queuedAt = queuedAt;
            this.key = key;
            this.call = call;
        }

        public int compareTo(Job o) {
            int c = prio.compareTo(o.prio);
            return c != 0 ? c : Long.compare(seq, o.seq);
        }
    }

    private static final ThreadLocal<Prio> RUNNING = new ThreadLocal<>();

    /** On a gateway worker: the priority of the job it is running, else null. */
    public static Prio running() {
        return RUNNING.get();
    }

    private final LongSupplier clock;
    private final Predicate<Prio> usable;
    private final PriorityBlockingQueue<Job> queue = new PriorityBlockingQueue<>();
    private final Deque<Long> fails = new ArrayDeque<>();
    private long seq;
    private long openUntil;
    private volatile long lastWaitMs;

    public BotLlmGateway(LongSupplier clock) {
        this(clock, 1, p -> true);
    }

    /** usable: false when the model is off or the feature's budget is spent; such a call fails at once and does not count against the breaker. */
    public BotLlmGateway(LongSupplier clock, int workers, Predicate<Prio> usable) {
        this.clock = clock;
        this.usable = usable;
        for (int i = 0; i < workers; i++) {
            Thread t = new Thread(this::work, "bot-llm-" + i);
            t.setDaemon(true);
            t.start();
        }
    }

    /** The answer, or an Unavailable (model off or budget spent, breaker open, queue full, replaced by a newer line of the same key, or too late). key: one queued job per key (null = none). */
    public CompletableFuture<String> submit(Prio prio, String key, long deadlineMs, Call call) {
        long now = clock.getAsLong();
        if (!usable.test(prio)) {
            return CompletableFuture.failedFuture(new Unavailable("llm off or budget spent", false));
        }
        synchronized (this) {
            if (now < openUntil) {
                return CompletableFuture.failedFuture(new Unavailable("breaker open", false));
            }
            Job job = new Job(prio, seq++, now + deadlineMs, now, key, call);
            if (key != null) {
                for (Job old : new ArrayList<>(queue)) {
                    if (key.equals(old.key) && queue.remove(old)) {
                        old.out.completeExceptionally(new Unavailable("replaced", true));
                    }
                }
            }
            if (queue.size() >= QUEUE_MAX) {
                Job worst = null;
                for (Job j : queue) {
                    if (worst == null || j.prio.compareTo(worst.prio) > 0 || j.prio == worst.prio && j.seq < worst.seq) { // the stalest of the lowest priority
                        worst = j;
                    }
                }
                if (worst == null || worst.prio.compareTo(prio) < 0) {
                    return CompletableFuture.failedFuture(new Unavailable("queue full", true));
                }
                queue.remove(worst);
                worst.out.completeExceptionally(new Unavailable("queue full", true));
            }
            queue.add(job);
            return job.out;
        }
    }

    public int queued() {
        return queue.size();
    }

    /** Milliseconds the last job waited before it started. */
    public long lastWaitMs() {
        return lastWaitMs;
    }

    private void work() {
        while (true) {
            Job j;
            try {
                j = queue.take();
            } catch (InterruptedException e) {
                return;
            }
            long start = clock.getAsLong();
            if (start >= j.deadline) {
                j.out.completeExceptionally(new Unavailable("late", true));
                continue;
            }
            lastWaitMs = start - j.queuedAt;
            String answer;
            RUNNING.set(j.prio);
            try {
                answer = j.call.run(j.deadline - start);
            } catch (Exception e) {
                failed();
                j.out.completeExceptionally(new Unavailable(e.toString(), false));
                continue;
            } finally {
                RUNNING.remove();
            }
            if (clock.getAsLong() > j.deadline) {
                failed();
                j.out.completeExceptionally(new Unavailable("late", true));
            } else {
                j.out.complete(answer);
            }
        }
    }

    private synchronized void failed() {
        long now = clock.getAsLong();
        fails.addLast(now);
        while (!fails.isEmpty() && now - fails.peekFirst() > FAIL_WINDOW_MS) {
            fails.pollFirst();
        }
        if (fails.size() >= FAILS_TO_OPEN) {
            openUntil = now + OPEN_MS;
            fails.clear();
        }
    }

    public synchronized boolean open() {
        return clock.getAsLong() < openUntil;
    }
}
