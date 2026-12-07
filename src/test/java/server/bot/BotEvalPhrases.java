package server.bot;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Owner phrases through the live LLM to the state the sim ends in (skipped when LM Studio is down); not class-specific. */
@Tag("eval")
class BotEvalPhrases {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        BotEval.report("phrases");
    }

    @Test
    void instructionsEndToEnd() throws Exception {
        BotEvalInstructions.run(BotEval.RESULTS, BotEval.EXTRA);
    }
}
