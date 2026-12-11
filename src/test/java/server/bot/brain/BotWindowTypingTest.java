package server.bot.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotWindowTypingTest {
    private static final String LINE = "x".repeat(40);

    @Test
    void scriptedLineTakesOneToFourSecondsAndSlowerTypistsTakeLonger() {
        int fast = 1, slow = 1;
        for (int id = 1; id < 300; id++) {
            fast = BotVoice.persona(id).typingSpeed() < BotVoice.persona(fast).typingSpeed() ? id : fast;
            slow = BotVoice.persona(id).typingSpeed() > BotVoice.persona(slow).typingSpeed() ? id : slow;
        }
        for (int i = 0; i < 50; i++) {
            long f = BotVoice.windowMs(fast, LINE, 0), s = BotVoice.windowMs(slow, LINE, 0);
            assertTrue(f >= 1000 && f <= 4000 && s >= 1000 && s <= 4000, f + " " + s);
        }
        long f = 0, s = 0;
        for (int i = 0; i < 50; i++) {
            f += BotVoice.windowMs(fast, LINE, 0);
            s += BotVoice.windowMs(slow, LINE, 0);
        }
        assertTrue(s > f);
    }

    @Test
    void lineTheModelAlreadySpentOverThreeSecondsOnIsNotDelayed() {
        assertEquals(0, BotVoice.windowMs(1, LINE, 3500));
    }
}
