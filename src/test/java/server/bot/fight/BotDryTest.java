package server.bot.fight;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotDryTest {
    private static final int MAP = 221024300;

    /** Ticks every second from `from` to `to` (ms); the strikes seen, in order. */
    private static String run(BotDry d, long from, long to, int map, boolean counting, boolean progress) {
        StringBuilder out = new StringBuilder();
        for (long t = from; t <= to; t += 1000) {
            int s = d.tick(t, map, counting, progress);
            if (s > 0) {
                out.append(s);
            }
        }
        return out.toString();
    }

    @Test
    void dryForThreeMinutesStrikesAndAgainEveryThreeMinutes() {
        assertEquals("12", run(new BotDry(), 0, 2 * BotDry.DRY_MS, MAP, true, false));
        assertEquals("", run(new BotDry(), 0, BotDry.DRY_MS - 1000, MAP, true, false));
    }

    @Test
    void aHitAMapChangeAnEmptyMapOrAPauseRestartsTheCount() {
        BotDry d = new BotDry();
        assertEquals("", run(d, 0, BotDry.DRY_MS - 1000, MAP, true, false));
        assertEquals("", run(d, BotDry.DRY_MS, BotDry.DRY_MS, MAP, true, true));
        assertEquals("", run(d, BotDry.DRY_MS + 1000, 2 * BotDry.DRY_MS - 1000, MAP, true, false));
        assertEquals("", run(d, 2 * BotDry.DRY_MS, 3 * BotDry.DRY_MS - 2000, 221024400, true, false));
        assertEquals("", run(d, 3 * BotDry.DRY_MS, 7 * BotDry.DRY_MS, 221024400, false, false));
        assertEquals("", run(d, 8 * BotDry.DRY_MS, 8 * BotDry.DRY_MS + 1000, 221024400, true, false));
        assertEquals("", run(d, 9 * BotDry.DRY_MS, 9 * BotDry.DRY_MS + BotDry.DRY_MS - 2000, 221024400, true, false)); // 3 minutes from the last gap, not before it
        assertEquals("1", run(d, 10 * BotDry.DRY_MS - 1000, 10 * BotDry.DRY_MS + 1000, 221024400, true, false));
    }
}
