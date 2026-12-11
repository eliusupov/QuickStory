package server.bot.brain;

import org.junit.jupiter.api.Test;
import server.bot.brain.BotLlmBudget.Feature;
import server.bot.brain.BotLlmGateway.Prio;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Hosted model: spend accounting, the daily cutoff, the test guard and 429 backoff, all against a fake HTTP client. */
class BotLlmHostedTest {
    private static final String OK = "{\"choices\":[{\"message\":{\"content\":\"hi\"}}],\"usage\":{\"prompt_tokens\":1847,\"completion_tokens\":98,"
            + "\"prompt_tokens_details\":{\"cached_tokens\":1792}}}";

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final List<Long> sleeps = new ArrayList<>();
    private final AtomicInteger posts = new AtomicInteger();

    private BotLlmClient client(BotLlmClient.Http http) {
        return new BotLlmClient(http, "k", now::get, ms -> {
            sleeps.add(ms);
            now.addAndGet(ms);
        }, () -> 0);
    }

    @Test
    void costUsesCachedAndOutputPrices() {
        assertEquals(0.07, BotLlmBudget.cost(1_000_000, 0, 0), 1e-9);
        assertEquals(0.35, BotLlmBudget.cost(0, 1_000_000, 0), 1e-9);
        assertEquals(0.002, BotLlmBudget.cost(1_000_000, 0, 1_000_000), 1e-9);
        assertEquals(0.07 * 0.5 + 0.002 * 0.5, BotLlmBudget.cost(1_000_000, 0, 500_000), 1e-9);
    }

    @Test
    void featureStopsAtItsDailyCapAndComesBackAtMidnight() {
        LocalDate[] day = {LocalDate.of(2026, 12, 11)};
        BotLlmBudget b = new BotLlmBudget(() -> day[0], 0);
        assertFalse(b.record(Feature.TRADE, 0, 1_000_000, 0, 10, false)); // $0.35 of $0.50
        assertTrue(b.allow(Feature.TRADE));
        assertTrue(b.record(Feature.TRADE, 0, 500_000, 0, 10, false)); // $0.525 > cap
        assertFalse(b.allow(Feature.TRADE));
        assertTrue(b.allow(Feature.DIRECT));
        day[0] = day[0].plusDays(1);
        assertTrue(b.allow(Feature.TRADE));
        assertEquals(0, b.spent(Feature.TRADE), 1e-12);
    }

    @Test
    void ambientChatNeverCallsTheModel() {
        BotLlmBudget b = new BotLlmBudget(LocalDate::now, 0);
        assertFalse(b.allow(Feature.AMBIENT));
        assertEquals(0.50, Feature.TRADE.dailyUsd, 0);
        assertEquals(0.50, Feature.DIRECT.dailyUsd, 0);
    }

    @Test
    void evalRunHasItsOwnTinyCapForEveryFeature() {
        BotLlmBudget b = new BotLlmBudget(LocalDate::now, 0.05);
        assertEquals(Feature.EVAL, b.featureFor(Prio.TRADE));
        b.record(Feature.EVAL, 0, 200_000, 0, 1, false); // $0.07
        assertFalse(b.allow(Feature.EVAL));
    }

    @Test
    void hourlyLineHasCallsTokensCacheLatencyAndErrors() {
        BotLlmBudget b = new BotLlmBudget(LocalDate::now, 0);
        b.record(Feature.TRADE, 1000, 50, 800, 400, false);
        b.record(Feature.DIRECT, 1000, 50, 0, 900, false);
        b.record(Feature.DIRECT, 0, 0, 0, 100, true);
        String line = b.hourly();
        assertTrue(line.startsWith("[llm] "), line);
        assertTrue(line.contains("calls=3") && line.contains("in=2000") && line.contains("out=100") && line.contains("cache=40%"), line);
        assertTrue(line.contains("p50=400ms") && line.contains("p95=900ms") && line.contains("errors=1") && line.contains("TRADE=$"), line);
        assertEquals(null, b.hourly());
    }

    @Test
    void usageIsParsedAndBackoffHonoursRetryAfter() throws Exception {
        List<BotLlmClient.Resp> script = new ArrayList<>(List.of(new BotLlmClient.Resp(429, "{}", 2000), new BotLlmClient.Resp(429, "{}", 0), new BotLlmClient.Resp(200, OK, 0)));
        BotLlmClient c = client((url, key, body, ms) -> {
            assertEquals("k", key);
            posts.incrementAndGet();
            return script.remove(0);
        });
        BotLlmClient.Reply r = c.chat("u", "m", "sys", "usr", 10, 600_000);
        assertEquals(new BotLlmClient.Reply("hi", 1847, 98, 1792, 0), r);
        assertEquals(List.of(2000L, 1000L), sleeps); // Retry-After beats the 500 ms start; then it doubles
        assertEquals(3, posts.get());
    }

    @Test
    void requestAsksForMinimalThinkingWithHeadroomAndTheCacheKey() throws Exception {
        String[] sent = new String[1];
        BotLlmClient c = client((url, key, body, ms) -> {
            sent[0] = body;
            return new BotLlmClient.Resp(200, "{\"choices\":[{\"message\":{\"content\":null}}]}", 0);
        });
        assertEquals("", c.chat("u", "m", "s", "u", 20, 600_000).content()); // thinking ate the budget: empty, not the word null
        assertTrue(sent[0].contains("\"reasoning_effort\":\"minimal\"") && sent[0].contains("\"prompt_cache_key\":\"cosmic-bots\"") && sent[0].contains("\"max_tokens\":320"), sent[0]);
    }

    @Test
    void backoffStartsAt500msWithJitterAndGivesUp() {
        BotLlmClient c = new BotLlmClient((u, k, b, ms) -> new BotLlmClient.Resp(429, "{}", 0), "k", now::get, sleeps::add, () -> 1.0);
        assertThrows(java.io.IOException.class, () -> c.chat("u", "m", "s", "u", 10, 600_000));
        assertEquals(List.of(750L, 1500L, 3000L), sleeps);
    }

    @Test
    void aBadKeyIsNotRetried() {
        BotLlmClient c = client((u, k, b, ms) -> {
            posts.incrementAndGet();
            return new BotLlmClient.Resp(401, "{}", 0);
        });
        assertThrows(java.io.IOException.class, () -> c.chat("u", "m", "s", "u", 10, 600_000));
        assertEquals(1, posts.get());
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void requestWindowStaysUnderTheRateLimit() throws Exception {
        BotLlmClient c = client((u, k, b, ms) -> new BotLlmClient.Resp(200, OK, 0));
        for (int i = 0; i < BotLlmClient.RPM; i++) {
            c.chat("u", "m", "s", "u", 10, 600_000);
        }
        assertTrue(sleeps.isEmpty());
        c.chat("u", "m", "s", "u", 10, 600_000);
        assertEquals(1, sleeps.size());
        assertEquals(BotLlmClient.WINDOW_MS, sleeps.get(0));
        assertTrue(BotLlmClient.RPM < 150);
    }

    @Test
    void aSpentBudgetFailsTheCallAtOnceWithoutRunningIt() throws Exception {
        BotLlmBudget b = new BotLlmBudget(LocalDate::now, 0);
        b.record(Feature.TRADE, 0, 2_000_000, 0, 1, false);
        BotLlmGateway gw = new BotLlmGateway(now::get, 2, p -> b.allow(b.featureFor(p)));
        AtomicInteger ran = new AtomicInteger();
        ExecutionException e = assertThrows(ExecutionException.class, () -> gw.submit(Prio.TRADE, null, 1000, x -> "r" + ran.incrementAndGet()).get(2, TimeUnit.SECONDS));
        assertFalse(assertInstanceOf(BotLlmGateway.Unavailable.class, e.getCause()).silent); // not silent: the rule-based line answers
        assertEquals("r1", gw.submit(Prio.DIRECT, null, 1000, x -> "r" + ran.incrementAndGet()).get(2, TimeUnit.SECONDS));
        assertFalse(gw.open());
    }

    @Test
    void aNormalTestRunCannotReachTheNetworkClient() {
        BotLlmClient was = BotBrainLlm.client;
        boolean wasLive = BotBrainLlm.live;
        BotBrainLlm.off();
        BotBrainLlm.client = client((u, k, b, ms) -> {
            posts.incrementAndGet();
            return new BotLlmClient.Resp(200, OK, 0);
        });
        try {
            assertFalse(BotBrainLlm.live);
            assertThrows(IllegalStateException.class, () -> BotBrainLlm.backend.run("s", "u", 5, 1000));
            assertThrows(Exception.class, () -> BotBrainLlm.ask(Prio.DIRECT, null, 1000, "s", "u", 5));
            BotBrainLlm.start(null);
            assertFalse(BotBrainLlm.live);
            assertEquals(0, posts.get());
        } finally {
            BotBrainLlm.client = was;
            BotBrainLlm.live = wasLive;
        }
    }

    @Test
    void liveCallsAreChargedToTheirFeatureFromUsage() throws Exception {
        BotLlmClient was = BotBrainLlm.client;
        BotLlmBudget wasBudget = BotBrainLlm.budget;
        boolean wasLive = BotBrainLlm.live;
        BotBrainLlm.client = client((u, k, b, ms) -> new BotLlmClient.Resp(200, OK, 0));
        BotBrainLlm.budget = new BotLlmBudget(LocalDate::now, 0);
        BotBrainLlm.live = true;
        try {
            assertEquals("hi", BotBrainLlm.ask(Prio.TRADE, null, 5000, "s", "u", 5));
            assertEquals(BotLlmBudget.cost(1847, 98, 1792), BotBrainLlm.budget.spent(Feature.TRADE), 1e-12);
            assertEquals(0, BotBrainLlm.budget.spent(Feature.DIRECT), 1e-12);
        } finally {
            BotBrainLlm.client = was;
            BotBrainLlm.budget = wasBudget;
            BotBrainLlm.live = wasLive;
        }
    }

    @Test
    void sharedPrefixIsByteIdenticalForEveryBotAndFeature() {
        assertEquals(BotLlmShared.PLAIN, BotLlmShared.buildPlain());
        assertTrue(BotLlmShared.PLAIN.chars().allMatch(c -> c >= 32 && c < 127 || c == '\n'));
        assertEquals(BotLlmShared.TEXT, BotLlmShared.build()); // two builds, same bytes
        assertTrue(BotLlmShared.TEXT.chars().allMatch(c -> c >= 32 && c < 127 || c == '\n'), "plain ASCII, no drift");
        assertTrue(BotLlmShared.TEXT.length() > 5000,"long enough to qualify for the provider's prefix cache");
        var chat = new java.util.ArrayDeque<String>(List.of("him: yo"));
        String[] bots = {"Alpha, a level 10 FIGHTER", "Beta, a level 99 MAGE", "Gamma, a level 55 BOWMAN"};
        for (String who : bots) {
            List<String> features = List.of(
                    BotBrainLlm.system(who, "FACTS: map " + who + ".\n", "Red Potion x1, ", "- likes slimes", chat),
                    BotBrainLlm.system(who, "FACTS: map " + who + ".\n", "", "(none)", chat, true),
                    BotBrainLlm.systemShort(who, "FACTS: " + who + "\n", chat),
                    "You read one chat message from a player in a trade and output one move name. Trade window: " + who);
            for (String f : features) {
                String prefixOf = f.contains(BotLlmShared.CHAT_MARK) ? BotLlmShared.TEXT : BotLlmShared.PLAIN; // chat turns and reader tasks each keep one cached prefix
                byte[] want = prefixOf.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                byte[] sent = BotLlmShared.with(f).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                assertTrue(java.util.Arrays.equals(want, java.util.Arrays.copyOf(sent, want.length)), who);
                assertTrue(BotLlmShared.with(f).startsWith(prefixOf + BotLlmShared.TASK_MARK));
            }
        }
    }

    @Test
    void perBotBlockComesBeforeTheVolatileTail() {
        var chat = new java.util.ArrayDeque<String>(List.of("him: yo"));
        String a = BotBrainLlm.system("Alpha, a level 10 FIGHTER", "FACTS: map A. HP 5.\n", "Red Potion x1, ", "(none)", chat);
        assertTrue(a.indexOf("You are Alpha") < a.indexOf("FACTS: map A"));
        assertTrue(a.indexOf("FACTS: map A") < a.indexOf("Recent chat:"));
        String s = BotBrainLlm.systemShort("Alpha, a level 10 FIGHTER", "FACTS: x\n", chat);
        assertTrue(s.indexOf("You are Alpha") < s.indexOf("FACTS: x") && s.indexOf("FACTS: x") < s.indexOf("Recent chat:"));
    }
}
