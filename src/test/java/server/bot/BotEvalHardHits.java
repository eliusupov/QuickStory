package server.bot;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** Squishy bot among mobs that overlap him: he must drink in time and not die while he has potions. */
@Tag("eval")
class BotEvalHardHits {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        BotEval.report("hard-hits");
    }

    static List<BotEval.Case> cases() {
        return BotEval.cases("mobs that hit hard", new int[]{105040302});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void hardHitsPotionsAndDeath(BotEval.Case c) throws Exception {
        try (BotSim s = BotEval.hunt(c)) {
            s.bot.updateMaxHpMaxMp(450, 800);
            s.bot.updateHpMp(450, 800);
            Point at = s.bot.getPosition();
            for (int i = 0; i < 3; i++) {
                s.mob(5150000, at.x + 10 + i * 5, at.y); // level 59, PAD 200: a mob far above him wandered in
            }
            BotProbe p = BotEval.lastProbe = new BotProbe(s);
            s.run(12_000, () -> {
                p.tick();
                return p.deaths > 0;
            });
            List<String> fails = new ArrayList<>();
            int used = p.hpPots0 - BotProbe.hpPotions(s.bot);
            if (p.deaths > BotEval.DEATHS_MAX && BotProbe.hpPotions(s.bot) > 0) {
                fails.add("died with " + BotProbe.hpPotions(s.bot) + " HP potions left");
            }
            if (p.minHpPct >= 100) {
                fails.add("setup: nothing ever hit him");
            }
            if (p.minHpPct < 100 && used == 0 && p.minHpPct < 50) {
                fails.add("HP fell to " + p.minHpPct + "% and he drank nothing");
            }
            BotEval.record(c.toString(), fails, String.format("min HP %d%%, HP potions used %d, deaths %d, tick errors %d, strongest mob PAD %d", p.minHpPct, used, p.deaths, s.tickErrors.size(),
                    s.map.getAllMonsters().stream().mapToInt(m -> m.getStats().getPADamage()).max().orElse(0)));
        }
    }
}
