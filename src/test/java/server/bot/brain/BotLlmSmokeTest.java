package server.bot.brain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** One live call pair to the hosted model, only with MODEL_API_KEY set: latency, usage, and the cached tokens of the second call with the same prefix. */
@Tag("eval")
class BotLlmSmokeTest {
    private static final ZonedDateTime FREE_UNTIL = ZonedDateTime.of(2026, 12, 15, 23, 59, 0, 0, ZoneId.of("America/Los_Angeles"));

    @Test
    void samePrefixTwice() throws Exception {
        assumeTrue(ZonedDateTime.now(ZoneId.of("America/Los_Angeles")).isBefore(FREE_UNTIL), "free period is over: no paid smoke call");
        assumeTrue(BotBrainLlm.enableForEval(0.05), "MODEL_API_KEY not set");
        String system = BotBrainLlm.systemShort("Smokebot, a level 35 FIGHTER", "FACTS: Map Henesys.\n", new ArrayDeque<>());
        for (int i = 1; i <= 2; i++) {
            long t = System.currentTimeMillis();
            BotLlmClient.Reply r = BotBrainLlm.client.chat(BotBrainLlm.URL, BotBrainLlm.MODEL, system, "yo", 40, 20_000);
            System.out.println("[llm smoke] call " + i + ": " + (System.currentTimeMillis() - t) + " ms, in=" + r.in() + " out=" + r.out() + " cached=" + r.cached() + " -> " + r.content());
        }
    }
}
