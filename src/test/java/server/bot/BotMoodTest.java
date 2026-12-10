package server.bot;

import org.junit.jupiter.api.Test;
import server.bot.BotMood.Mood;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotMoodTest {
    @Test
    void noEmoteWithoutATrigger() {
        BotMood m = new BotMood();
        for (long now = 0; now < 3_600_000; now += 1000) {
            assertEquals(0, m.due(now));
        }
    }

    @Test
    void scrollFailEmotesAfterADelayThenCoolsDown() {
        Random r = new Random(1);
        BotMood m = new BotMood();
        m.react(Mood.CRY, 100, 0, r);
        assertEquals(0, m.due(BotMood.DELAY_MIN_MS - 1));
        long t = BotMood.DELAY_MIN_MS + BotMood.DELAY_SPAN_MS;
        assertEquals(Mood.CRY.face, m.due(t));
        m.react(Mood.ANGRY, 100, t + 1, r);
        assertEquals(0, m.due(t + 10_000), "cooldown");
        m.react(Mood.ANGRY, 100, t + BotMood.COOLDOWN_MS, r);
        assertEquals(Mood.ANGRY.face, m.due(t + BotMood.COOLDOWN_MS + BotMood.DELAY_MIN_MS + BotMood.DELAY_SPAN_MS));
    }

    @Test
    void chanceZeroNeverEmotes() {
        BotMood m = new BotMood();
        m.react(Mood.SMILE, 0, 0, new Random(1));
        assertEquals(0, m.due(10_000));
    }

    @Test
    void chatMapsToMoods() {
        Random r = new Random(1);
        assertEquals(Mood.SMILE, BotMood.hear("lol that was funny", r));
        assertEquals(Mood.SMILE, BotMood.hear("hello there", r));
        assertEquals(Mood.SURPRISE, BotMood.hear("wow", r));
        Mood insult = BotMood.hear("you are such a noob", r);
        assertTrue(insult == Mood.ANGRY || insult == Mood.CRY);
        assertNull(BotMood.hear("selling scrolls", r));
    }
}
