package server.bot;

import server.bot.move.BotNav;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The owner warps through three maps: he is on each within the follow latency. */
@Tag("eval")
class BotEvalFollowWarp {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        BotEval.report("follow-warp");
    }

    static List<BotEval.Case> cases() {
        return BotEval.cases("owner warps (follow map change)", new int[]{100020000});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void ownerWarpsToAnotherMap(BotEval.Case c) throws Exception {
        try (BotSim s = BotEval.hunt(c)) {
            BotProbe p = BotEval.lastProbe = new BotProbe(s);
            List<String> fails = new ArrayList<>();
            StringBuilder lags = new StringBuilder();
            s.run(1500, () -> {
                p.tick();
                return false;
            });
            for (int dest : new int[]{102010000, 103000101, 100020000}) {
                BotNav nav = BotNav.of(s.mapOf(dest));
                BotNav.Plat to = nav.plats.values().stream().max(Comparator.comparingInt(pl -> pl.x2() - pl.x1())).orElseThrow();
                long t0 = BotClock.now();
                s.ownerWarp(dest, to.centre());
                boolean there = s.run(6000, () -> {
                    p.tick();
                    return s.bot.getMapId() == dest;
                });
                double lag = (BotClock.now() - t0) / 1000.0;
                lags.append(String.format("%d:%s ", dest, there ? String.format("%.1fs", lag) : "never"));
                if (!there || lag > BotEval.FOLLOW_LATENCY_S_MAX) {
                    fails.add("follow to " + dest + (there ? String.format(" took %.1fs", lag) : " never happened"));
                }
                s.run(1500, () -> {
                    p.tick();
                    return false;
                });
            }
            if (!s.tickErrors.isEmpty()) {
                fails.add("Bot.tick threw " + BotProbe.where(s.tickErrors.get(0)));
            }
            BotEval.record(c.toString(), fails, "latency " + lags);
        }
    }
}
