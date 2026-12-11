package server.bot.brain;

import org.junit.jupiter.api.Test;
import server.bot.brain.BotRelation.Row;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot that has met a player greets him by name from what they did and how long ago, with no model call. */
class BotKnowsHimTest {
    private static final long DAY = 86_400_000L, NOW = 100 * DAY;

    private static Row row(long lastSeen, int deals, int ks, int score) {
        return new Row("LongBoi", 50 * DAY, lastSeen, deals, 0, 0, 0, 0, 0, 0, 0, 0, ks, score);
    }

    /** Some seed of the 50 gives a line for this row that matches. */
    private static boolean says(Row r, boolean partied, String regex) {
        for (int seed = 0; seed < 50; seed++) {
            String g = BotReact.greeting(0, r, partied, NOW, new Random(seed));
            if (g != null && g.matches("(?i)(?s).*(" + regex + ").*")) {
                return true;
            }
        }
        return false;
    }

    @Test
    void strangerGetsNoNamedGreeting() {
        assertNull(BotReact.greeting(0, Row.NONE, false, NOW, new Random(1)));
    }

    @Test
    void longAbsenceIsNoticed() {
        assertTrue(says(row(NOW - 9 * DAY, 0, 0, 0), false, "long time|been a while|where u been"));
    }

    @Test
    void partyAndDealsAreRemembered() {
        assertTrue(says(row(NOW - DAY, 0, 0, 0), true, "hunt"));
        assertTrue(says(row(NOW - DAY, 3, 0, 0), false, "more stuff|another deal|need anything"));
    }

    @Test
    void ksIsNotForgottenUnlessHeIsAFriend() {
        assertTrue(says(row(NOW - DAY, 0, 2, 0), false, "ks me"));
    }

    @Test
    void sameBotSameVoiceDescription() {
        assertEquals(BotVoice.describe(7), BotVoice.describe(7));
        assertTrue(BotVoice.describe(7).startsWith("You type "));
    }
}
