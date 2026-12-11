package server.bot.brain;

import com.esotericsoftware.yamlbeans.YamlReader;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;

/** The hosted chat-completions call (OpenAI-compatible): bearer key, a request window under the 150 RPM limit, exponential backoff with jitter on 429/5xx honouring Retry-After. */
public final class BotLlmClient {
    public interface Http {
        Resp post(String url, String key, String body, long timeoutMs) throws Exception;
    }

    public interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    public record Resp(int status, String body, long retryAfterMs) {
    }

    public record Reply(String content, int in, int out, int cached, int reasoning) {
    }

    // behaviour, not game data
    static final int RPM = 120;
    static final long WINDOW_MS = 60_000, BACKOFF_MS = 500;
    // measured on muse-ember-1.1: the model thinks first and the thinking counts in max_tokens, and without a cache key identical prefixes never hit
    static final String MINIMAL = "minimal", LOW = "low", MEDIUM = "medium";
    static int reasoningRoom(String effort) {
        return switch (effort) {
            case MEDIUM -> 2000; // measured reasoning on 24 move reads: medium mean 845, max 1518; low mean 448, max 718; minimal mean 151, max 318
            case LOW -> 1000;
            default -> 300;
        };
    }
    static final String CACHE_KEY = "cosmic-bots";
    static final int RETRIES = 3;

    private final Http http;
    private final String key;
    private final LongSupplier clock;
    private final Sleeper sleeper;
    private final DoubleSupplier jitter;
    private final ArrayDeque<Long> stamps = new ArrayDeque<>();

    public BotLlmClient(Http http, String key, LongSupplier clock, Sleeper sleeper, DoubleSupplier jitter) {
        this.http = http;
        this.key = key;
        this.clock = clock;
        this.sleeper = sleeper;
        this.jitter = jitter;
    }

    public Reply chat(String url, String model, String system, String user, int maxTokens, long timeoutMs) throws Exception {
        return chat(url, model, system, user, maxTokens, timeoutMs, MINIMAL, false);
    }

    /** json: the answer must be one JSON object (response_format json_object). */
    public Reply chat(String url, String model, String system, String user, int maxTokens, long timeoutMs, String effort, boolean json) throws Exception {
        long deadline = clock.getAsLong() + timeoutMs;
        String body = "{\"model\":" + q(model) + ",\"temperature\":0.6,\"reasoning_effort\":\"" + effort + "\",\"prompt_cache_key\":\"" + CACHE_KEY + "\","
                + (json ? "\"response_format\":{\"type\":\"json_object\"}," : "") + "\"max_tokens\":" + (maxTokens + reasoningRoom(effort)) + ",\"messages\":["
                + "{\"role\":\"system\",\"content\":" + q(system) + "},{\"role\":\"user\",\"content\":" + q(user) + "}]}";
        for (int attempt = 0; ; attempt++) {
            slot(deadline);
            Resp r = http.post(url, key, body, Math.max(500, deadline - clock.getAsLong()));
            if (r.status() == 200) {
                return parse(r.body());
            }
            boolean retry = r.status() == 429 || r.status() == 500 || r.status() == 503;
            long wait = (long) (BACKOFF_MS * (1L << attempt) * (1 + jitter.getAsDouble() * 0.5));
            wait = Math.max(wait, r.retryAfterMs());
            if (!retry || attempt >= RETRIES || clock.getAsLong() + wait >= deadline) {
                throw new IOException("HTTP " + r.status());
            }
            sleeper.sleep(wait);
        }
    }

    /** Waits for a place in the sliding one-minute window; fails when that would pass the deadline. */
    private void slot(long deadline) throws Exception {
        while (true) {
            long wait;
            synchronized (stamps) {
                long now = clock.getAsLong();
                while (!stamps.isEmpty() && now - stamps.peekFirst() >= WINDOW_MS) {
                    stamps.pollFirst();
                }
                if (stamps.size() < RPM) {
                    stamps.addLast(now);
                    return;
                }
                wait = stamps.peekFirst() + WINDOW_MS - now;
            }
            if (clock.getAsLong() + wait >= deadline) {
                throw new IOException("request window full");
            }
            sleeper.sleep(wait);
        }
    }

    static Reply parse(String json) throws Exception {
        // JSON is valid YAML flow syntax, and yamlbeans is already a dependency
        Map<?, ?> m = (Map<?, ?>) new YamlReader(new StringReader(json.replace("\\/", "/"))).read();
        Map<?, ?> msg = (Map<?, ?>) ((Map<?, ?>) ((List<?>) m.get("choices")).get(0)).get("message");
        Map<?, ?> u = m.get("usage") instanceof Map<?, ?> x ? x : Map.of();
        Map<?, ?> d = u.get("prompt_tokens_details") instanceof Map<?, ?> x ? x : Map.of();
        Map<?, ?> cd = u.get("completion_tokens_details") instanceof Map<?, ?> x ? x : Map.of();
        String content = msg.get("content") == null ? "" : String.valueOf(msg.get("content"));
        return new Reply(content.equals("null") ? "" : content, num(u.get("prompt_tokens")), num(u.get("completion_tokens")), num(d.get("cached_tokens")), num(cd.get("reasoning_tokens")));
    }

    private static int num(Object o) {
        return o == null ? 0 : Integer.parseInt(String.valueOf(o).trim());
    }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> b.append(c < 0x20 ? " " : String.valueOf(c));
            }
        }
        return b.append('"').toString();
    }
}
