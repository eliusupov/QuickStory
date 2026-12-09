package server.bot;

import server.bot.move.BotNav;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** Mob-free map, told to follow: he copies the owner (replays moves) and must be on the owner's platform within the latency limit after each leg. */
@Tag("eval")
class BotEvalFollowWalk {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        BotEval.report("follow-walk");
    }

    static List<BotEval.Case> cases() {
        return BotEval.cases("owner walks/climbs (follow)", new int[]{100020000});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void ownerWalksAround(BotEval.Case c) throws Exception {
        try (BotSim s = new BotSim(false, c.map(), new Point(-60, 215), new Point(-60, 215), c.spec().job(), c.spec().level())) {
            s.self.circuit.follow = true; // he farms by default; copying the owner's walk is what "follow me" asks for
            BotNav nav = BotNav.of(s.map);
            List<BotNav.Plat> legs = new ArrayList<>(nav.near(nav.platformAt(s.owner.getPosition()), s.owner.getPosition(), 4));
            BotProbe p = BotEval.lastProbe = new BotProbe(s);
            List<String> fails = new ArrayList<>();
            double worst = 0;
            StringBuilder lags = new StringBuilder();
            for (BotNav.Plat leg : legs) {
                long t0 = BotClock.now();
                long[] arrived = {0};
                int[] k = {0};
                s.run(4500, () -> {
                    long now = BotClock.now();
                    int step = (int) ((now - t0) / 100);
                    if (step > k[0]) { // one fragment per 100 ms, walking back and forth on the leg's platform
                        k[0] = step;
                        s.ownerMove(new Point(leg.cx() + (step % 8 < 4 ? 1 : -1) * 20 * (step % 4), leg.y()), 2);
                    }
                    p.tick();
                    if (arrived[0] == 0 && nav.platformAt(s.bot.getPosition()) == leg.id()) {
                        arrived[0] = now - t0;
                    }
                    return false;
                });
                double lag = arrived[0] == 0 ? 99 : arrived[0] / 1000.0;
                worst = Math.max(worst, lag);
                lags.append(String.format("%d:%.1fs ", leg.id(), lag));
            }
            if (worst > BotEval.FOLLOW_LATENCY_S_MAX) {
                fails.add(String.format("follow latency %.1fs > %.0fs", worst, BotEval.FOLLOW_LATENCY_S_MAX));
            }
            if (p.flipFlops > BotEval.FLIP_FLOPS_MAX) {
                fails.add(p.flipFlops + " facing flip-flops");
            }
            if (!s.tickErrors.isEmpty()) {
                fails.add("Bot.tick threw " + BotProbe.where(s.tickErrors.get(0)));
            }
            BotEval.record(c.toString(), fails, "platform arrival lags " + lags + "plats " + p.platforms + ", flip-flops " + p.flipFlops);
        }
    }
}
