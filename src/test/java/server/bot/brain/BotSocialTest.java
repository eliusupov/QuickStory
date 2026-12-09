package server.bot.brain;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotSocialTest {
    private static final long MIN = 60_000L;
    private static final BotSocial.Context ARRIVED = new BotSocial.Context(true, true, false, 0, false);
    private static final BotSocial.Context REAL = new BotSocial.Context(true, false, true, 0, true);

    private static BotSocial.Intent force(BotSocial s, int bot, int player, long now, BotSocial.Context c) {
        Random always = new Random(1) {
            @Override public double nextDouble() { return 0; }
        };
        return s.roll(bot, player, now, c, always);
    }

    @Test
    void limits() {
        BotSocial s = new BotSocial();
        assertNull(force(s, 1, 9, 0, new BotSocial.Context(false, true, true, 0, true)));
        assertNotNull(force(s, 1, 9, 0, ARRIVED));
        s.answered(1, 9);
        assertNull(force(s, 1, 9, 29 * MIN, ARRIVED));
        assertNotNull(force(s, 1, 9, 31 * MIN, ARRIVED));
        s = new BotSocial();
        assertNotNull(force(s, 1, 9, 0, ARRIVED));
        assertNotNull(force(s, 2, 9, MIN, ARRIVED));
        assertNotNull(force(s, 3, 9, 2 * MIN, ARRIVED));
        assertNull(force(s, 4, 9, 3 * MIN, ARRIVED));
        assertNotNull(force(s, 4, 9, 11 * MIN, ARRIVED));
    }

    @Test
    void unansweredBacksOffTwoHours() {
        BotSocial s = new BotSocial();
        assertNotNull(force(s, 1, 9, 0, ARRIVED));
        assertNull(force(s, 1, 9, 40 * MIN, REAL));
        assertNull(force(s, 1, 9, 119 * MIN, REAL));
        assertNotNull(force(s, 1, 9, 123 * MIN, REAL));
    }

    @Test
    void answeredNoBackoffAndSeededRate() {
        BotSocial s = new BotSocial();
        assertNotNull(force(s, 1, 9, 0, ARRIVED));
        s.answered(1, 9);
        assertNotNull(force(s, 1, 9, 40 * MIN, REAL));
        Random r = new Random(7);
        int hits = 0;
        for (int i = 0; i < 2000; i++) {
            if (new BotSocial().roll(1, 9, 0, ARRIVED, r) != null) hits++;
        }
        assertTrue(hits > 60 && hits < 140, "hits " + hits);
        assertNotNull(BotSocial.text(BotSocial.Intent.GREET, r));
    }
}
