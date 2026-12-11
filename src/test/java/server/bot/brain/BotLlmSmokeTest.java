package server.bot.brain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Live calls to the hosted model, only with MODEL_API_KEY set and only in the free period: latency, usage, and the cached tokens of the later calls (same shared prefix, other bots and user lines). */
@Tag("eval")
class BotLlmSmokeTest {
    private static final ZonedDateTime FREE_UNTIL = ZonedDateTime.of(2026, 12, 15, 23, 59, 0, 0, ZoneId.of("America/Los_Angeles"));

    @Test
    void samePrefixTwice() throws Exception {
        assumeTrue(ZonedDateTime.now(ZoneId.of("America/Los_Angeles")).isBefore(FREE_UNTIL), "free period is over: no paid smoke call");
        assumeTrue(BotBrainLlm.enableForEval(0.05), "MODEL_API_KEY not set");
        String[] who = {"Smokebot, a level 35 FIGHTER", "Otherbot, a level 12 MAGE"};
        int cached = 0;
        for (int i = 0; i < 3; i++) {
            String system = BotLlmShared.with(BotBrainLlm.systemShort(who[i % 2], "FACTS: Map Henesys.\n", new ArrayDeque<>()));
            long t = System.currentTimeMillis();
            BotLlmClient.Reply r = BotBrainLlm.client.chat(BotBrainLlm.URL, BotBrainLlm.MODEL, system, "yo " + i, 40, 20_000);
            System.out.println("[llm smoke] call " + (i + 1) + ": " + (System.currentTimeMillis() - t) + " ms, in=" + r.in() + " out=" + r.out() + " cached=" + r.cached()
                    + " (" + (r.in() == 0 ? 0 : r.cached() * 100 / r.in()) + "%) -> " + r.content());
            cached = r.cached();
            Thread.sleep(1500);
        }
        assertTrue(cached > 0, "no cached tokens on a later call with the same prefix");
    }
}
