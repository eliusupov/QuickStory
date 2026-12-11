package server.bot.brain;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Wraps the model call of BotBrainLlm to record every request: what for, how long, what came back. For evals; the real server code is untouched. */
public final class BotLlmProbe {
    public record Call(String kind, String user, String out, long ms, long budget, boolean error) implements Serializable {
        public boolean late() {
            return ms > budget;
        }
    }

    private static final List<Call> CALLS = new ArrayList<>();
    private static final AtomicInteger IN_FLIGHT = new AtomicInteger();
    private static BotBrainLlm.Backend real, prev;
    private static int trips;

    private BotLlmProbe() {
    }

    public static synchronized void install() {
        if (real == null) {
            prev = BotBrainLlm.backend;
            real = prev;
        }
        BotBrainLlm.backend = (system, user, maxTokens, timeoutMs) -> {
            IN_FLIGHT.incrementAndGet();
            long t = System.currentTimeMillis();
            String out = null;
            boolean error = false;
            try {
                out = real.run(system, user, maxTokens, timeoutMs);
                return out;
            } catch (Exception e) {
                error = true;
                throw e;
            } finally {
                Call c = new Call(kind(system), user.replace(" /no_think", ""), out == null ? "" : out, System.currentTimeMillis() - t, timeoutMs, error);
                synchronized (BotLlmProbe.class) {
                    CALLS.add(c);
                }
                IN_FLIGHT.decrementAndGet();
            }
        };
    }

    public static synchronized void uninstall() {
        if (real != null) {
            BotBrainLlm.backend = prev;
            real = null;
        }
    }

    /** The eval's own spend cap per run; false when MODEL_API_KEY is not set (the eval then skips). */
    public static boolean enable() {
        return BotBrainLlm.enableForEval(0.05);
    }

    static String kind(String system) {
        if (system.contains("You read one chat line")) {
            return "INTENT";
        }
        if (system.contains("You read one chat message")) {
            return "MOVE";
        }
        if (system.contains("trading style")) {
            return "WORDING";
        }
        if (system.contains("EVAL-PERSONA")) {
            return "PERSONA";
        }
        return "BRAIN";
    }

    public static synchronized List<Call> take() {
        List<Call> out = new ArrayList<>(CALLS);
        CALLS.clear();
        return out;
    }

    /** True while a model call is running or queued: async answers may still come. */
    public static boolean busy() {
        return IN_FLIGHT.get() > 0 || BotBrainLlm.gateway.queued() > 0;
    }

    /** The gateway opens a breaker after 3 failures; a fresh one keeps each conversation independent. Returns true when it had tripped. */
    public static synchronized boolean resetGateway() {
        boolean open = BotBrainLlm.gateway.open();
        if (open) {
            trips++;
            BotBrainLlm.gateway = new BotLlmGateway(System::currentTimeMillis);
        }
        return open;
    }

    public static synchronized int trips() {
        return trips;
    }
}
