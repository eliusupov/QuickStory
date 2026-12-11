package server.bot.life;

import client.Character;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.life.BotMoment.Moment;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** I3: a real player in earshot gets one model line per moment, nobody else costs anything. */
class BotMomentTest {
    private static final int CAPE = 1102000, SCROLL = 2040000;

    private static final class World implements BotMoment.Scene {
        boolean real = true, anyone = true;
        long fair = 2_000_000;
        int success = 10;

        public boolean realNear(Character bot) {
            return real;
        }

        public boolean anyoneNear(Character bot) {
            return anyone;
        }

        public long fair(int itemId) {
            return fair;
        }

        public int scrollSuccess(int scrollId) {
            return success;
        }

        public String itemName(int itemId) {
            return "Maple Cape";
        }
    }

    private World world;
    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> said = new ArrayList<>();
    private String model;

    private Character bot(int id, int map) {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getId()).thenReturn(id);
        Mockito.when(c.getMapId()).thenReturn(map);
        Mockito.when(c.getLevel()).thenReturn(50);
        return c;
    }

    @BeforeEach
    void stubs() {
        BotMoment.clear();
        world = new World();
        calls.set(0);
        said.clear();
        model = "noooo my cape";
        BotMoment.scene = world;
        BotMoment.llm = (key, system, user) -> {
            calls.incrementAndGet();
            if (model == null) {
                throw new IllegalStateException("budget spent");
            }
            return model;
        };
        BotSocialLife.talk = new BotSocialLife.Talk() {
            public void map(Character bot, Character to, String line) {
                said.add(line);
            }

            public void whisper(Character bot, Character to, String line) {
                said.add(line);
            }
        };
    }

    @Test
    void aBoomOnAValuableItemInFrontOfAPlayerIsOneModelLine() {
        assertEquals("llm", BotMoment.run(bot(1, 100), Moment.BOOM, CAPE, SCROLL, 0, SocialFixture.YES));
        assertEquals(1, calls.get());
        assertEquals(List.of("noooo my cape"), said);
    }

    @Test
    void theSameBotWaitsFiveMinutesAndTheMapAMinute() {
        BotMoment.run(bot(1, 100), Moment.BOOM, CAPE, SCROLL, 0, SocialFixture.YES);
        assertNull(BotMoment.run(bot(1, 100), Moment.BOOM, CAPE, SCROLL, 60_000, SocialFixture.YES), "same bot: silent");
        assertEquals("script", BotMoment.run(bot(2, 100), Moment.BOOM, CAPE, SCROLL, 30_000, SocialFixture.YES), "same map inside a minute: a script, no model");
        assertEquals(1, calls.get());
        assertEquals("llm", BotMoment.run(bot(3, 100), Moment.BOOM, CAPE, SCROLL, 61_000, SocialFixture.YES));
        assertEquals(2, calls.get());
    }

    @Test
    void nobodyInEarshotCostsNoModelCall() {
        world.real = false;
        assertEquals("script", BotMoment.run(bot(1, 100), Moment.BOOM, CAPE, SCROLL, 0, SocialFixture.YES));
        world.anyone = false;
        assertNull(BotMoment.run(bot(2, 101), Moment.BOOM, CAPE, SCROLL, 0, SocialFixture.YES));
        assertEquals(0, calls.get());
    }

    @Test
    void aCheapItemIsNoMomentAndATenPercentScrollIs() {
        world.fair = 10_000;
        assertNull(BotMoment.run(bot(1, 100), Moment.BOOM, CAPE, SCROLL, 0, SocialFixture.YES));
        assertNull(BotMoment.run(bot(1, 100), Moment.RARE, CAPE, SCROLL, 0, SocialFixture.YES));
        world.success = 60;
        assertNull(BotMoment.run(bot(1, 100), Moment.TEN, CAPE, SCROLL, 0, SocialFixture.YES));
        world.success = 10;
        assertEquals("llm", BotMoment.run(bot(1, 100), Moment.TEN, CAPE, SCROLL, 0, SocialFixture.YES));
        assertEquals(1, calls.get());
    }

    @Test
    void aDeadModelFallsBackToTheScriptWithOneCallAtMost() {
        model = null;
        assertEquals("script", BotMoment.run(bot(1, 100), Moment.DEATH, 0, 0, 0, SocialFixture.YES));
        assertEquals(1, calls.get());
        assertEquals(1, said.size());
        assertTrue(List.of(BotMoment.script(Moment.DEATH, SocialFixture.YES)).contains(said.get(0)));
    }

    @Test
    void anOffVoiceModelLineIsDroppedForTheScript() {
        model = "As an AI language model, I cannot feel sad.";
        assertEquals("script", BotMoment.run(bot(1, 100), Moment.BOOM, CAPE, SCROLL, 0, SocialFixture.YES));
        assertEquals(BotMoment.script(Moment.BOOM, SocialFixture.YES), said.get(0));
        assertNull(BotMoment.clean(null));
        assertNull(BotMoment.clean("one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen"));
        assertEquals("rip my cape", BotMoment.clean("\"rip my cape\"\nsecond line"));
    }
}
