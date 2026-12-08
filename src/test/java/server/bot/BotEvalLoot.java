package server.bot;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** Mobs walking about around him and meso piles lying on his platform: loot never makes him stand while a mob is near. */
@Tag("eval")
class BotEvalLoot {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        BotEval.report("loot");
    }

    static List<BotEval.Case> cases() {
        return BotEval.cases("loot + moving mobs", new int[]{102010000, 101010100});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void lootAndMovers(BotEval.Case c) throws Exception {
        try (BotSim s = BotEval.hunt(c)) {
            Point at = s.bot.getPosition();
            int mob = s.natives.get(0)[0];
            for (int i = 0; i < 6; i++) {
                s.mob(mob, at.x + (i % 2 == 0 ? 1 : -1) * (120 + 90 * i), at.y);
            }
            for (int x = -350; x <= 350; x += 100) {
                s.map.spawnMesoDrop(50, new Point(at.x + x, at.y), s.owner, s.bot, false, (byte) 0, (short) 0);
            }
            BotProbe p = BotEval.lastProbe = new BotProbe(s);
            s.run(40_000, () -> {
                p.tick();
                return false;
            });
            List<String> fails = new ArrayList<>();
            BotEval.judgeFarm(p, s, fails);
            BotEval.record(c.toString(), fails, BotEval.farmMetrics(p));
        }
    }
}
