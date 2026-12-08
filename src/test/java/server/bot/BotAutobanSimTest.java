package server.bot;

import client.autoban.AutobanFactory;
import client.autoban.AutobanManager;
import config.YamlConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A gm-0 bot is subject to the anti-cheat like any player: a minute of hunting and looting must not earn a single point. */
@Tag("sim")
class BotAutobanSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void gmZeroBotEarnsNoAutobanPoints() throws Exception {
        boolean was = YamlConfig.config.server.USE_AUTOBAN;
        YamlConfig.config.server.USE_AUTOBAN = true;
        try (BotSim s = BotEval.hunt(new BotEval.Case("autoban", BotEval.CLASSES.get(0), 100020000, 7))) {
            s.bot.setGMLevel(0);
            assertFalse(s.bot.isGM());
            s.run(60_000, () -> false);
            Field f = AutobanManager.class.getDeclaredField("points");
            f.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<AutobanFactory, Integer> points = (Map<AutobanFactory, Integer>) f.get(s.bot.getAutobanManager());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            assertTrue(s.attacks().size() > 10, "he hunted: " + s.attacks().size());
            assertEquals(Map.of(), points, "autoban points");
            assertFalse(s.bot.isBanned());
            assertTrue(s.bot.isLoggedin());
        } finally {
            YamlConfig.config.server.USE_AUTOBAN = was;
        }
    }
}
