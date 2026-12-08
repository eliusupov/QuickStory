package server.bot;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;

/** Left alone on a hunting map he farms: swings or walks to mobs nearly all the time, no freezes, flip-flops or deaths. */
@Tag("eval")
class BotEvalFarmIdle {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        BotEval.report("farm-idle");
    }

    static List<BotEval.Case> cases() {
        return BotEval.cases("farm idle", BotEval.HUNT_MAPS);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void farmIdle(BotEval.Case c) throws Exception {
        try (BotSim s = BotEval.hunt(c)) {
            BotProbe p = BotEval.lastProbe = new BotProbe(s);
            s.run(30_000, () -> {
                p.tick();
                return false;
            });
            List<String> fails = new ArrayList<>();
            BotEval.judgeFarm(p, s, fails);
            BotEval.record(c.toString(), fails, BotEval.farmMetrics(p));
        }
    }
}
