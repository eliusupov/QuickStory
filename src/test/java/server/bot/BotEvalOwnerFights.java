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

/** The owner fights on another platform: he joins the fight. Seeds 7 and 17 once turned back mid-air on a stale drop route after landing, 15 flickered between a pile and a mob at the 300 px line. */
@Tag("eval")
class BotEvalOwnerFights {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        BotEval.report("owner-fights");
    }

    static List<BotEval.Case> cases() {
        return BotEval.cases("owner fights (other platform)", new int[]{100020000}, 100020000, 7, 15, 17);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void ownerFights(BotEval.Case c) throws Exception {
        try (BotSim s = BotEval.hunt(c)) {
            BotNav nav = BotNav.of(s.map);
            int home = nav.platformAt(s.bot.getPosition());
            // owner stands on the platform with the most mobs, away from the bot, and keeps hitting
            int[] count = new int[1];
            BotNav.Plat busy = nav.plats.values().stream().filter(pl -> pl.id() != home)
                    .max(Comparator.comparingLong(pl -> s.map.getAllMonsters().stream().filter(m -> nav.platformAt(m.getPosition()) == pl.id()).count())).orElseThrow();
            s.owner.setPosition(busy.centre());
            BotProbe p = BotEval.lastProbe = new BotProbe(s);
            long[] hitAt = {0};
            s.run(12_000, () -> {
                long now = BotClock.now();
                if (now - hitAt[0] > 700) {
                    hitAt[0] = now;
                    BotHooks.onOwnerHit(s.owner);
                    count[0]++;
                }
                p.tick();
                return false;
            });
            List<String> fails = new ArrayList<>();
            BotEval.judgeFarm(p, s, fails);
            BotEval.record(c.toString(), fails, BotEval.farmMetrics(p) + ", owner hits " + count[0]);
        }
    }
}
