package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.life.BotGuide.Ask;
import server.bot.life.BotGuide.Maps;
import server.bot.life.BotGuide.Q;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D1: "where do i train at 30" and "how do i get to perion", answered from map data with real names, no model. */
class BotGuideTest {
    private static final Map<Integer, String> NAMES = Map.of(100000000, "Henesys", 102000000, "Perion", 101000000, "Ellinia", 101030000, "Ant Tunnel Park", 100040000, "Pig Beach");

    private static final Maps STUB = new Maps() {
        public int named(String text, int from) {
            return text.toLowerCase().contains("perion") ? 102000000 : text.toLowerCase().contains("henesys") ? 100000000 : -1;
        }

        public List<Integer> trainable(int level, int from) {
            return level >= 20 && level <= 40 ? List.of(101030000, 100040000) : List.of();
        }

        public List<Integer> route(int from, int to) {
            return to == 102000000 ? List.of(101000000, 102000000) : List.of();
        }

        public String name(int map) {
            return NAMES.get(map);
        }
    };

    @Test
    void trainQuestionsReadTheLevelFromTheLineOrFromTheAsker() {
        assertEquals(new Q(Ask.TRAIN, 30, 100000000), BotGuide.read("where do i train at 30", 12, 100000000, STUB));
        assertEquals(new Q(Ask.TRAIN, 17, 100000000), BotGuide.read("where do i train at lvl 17?", 12, 100000000, STUB));
        assertEquals(new Q(Ask.TRAIN, 12, 100000000), BotGuide.read("best place to level?", 12, 100000000, STUB));
        assertEquals(new Q(Ask.TRAIN, 15, 100000000), BotGuide.read("where do i go at lv 15", 12, 100000000, STUB));
    }

    @Test
    void routeQuestionsNeedARealMapName() {
        assertEquals(new Q(Ask.ROUTE, 0, 102000000), BotGuide.read("how do i get to perion", 30, 100000000, STUB));
        assertEquals(new Q(Ask.ROUTE, 0, 102000000), BotGuide.read("where is perion", 30, 100000000, STUB));
        assertNull(BotGuide.read("how do i get to the moon", 30, 100000000, STUB), "no such map: the brain gets the line");
        assertNull(BotGuide.read("how do i get to henesys", 30, 100000000, STUB), "he is already there");
    }

    @Test
    void ordinaryChatIsNotAQuestion() {
        for (String s : new String[]{"hi", "lol nice", "where r u", "wanna party", "ty", "how are you", "i train at the pig beach"}) {
            assertNull(BotGuide.read(s, 30, 100000000, STUB), s);
        }
    }

    @Test
    void theAnswerNamesTheMapsAndTheSteps() {
        int bot = SocialFixture.idOf(BotPersona.Archetype.VET, 0);
        String two = BotGuide.answer(new Q(Ask.TRAIN, 30, 100000000), bot, 100000000, STUB, SocialFixture.YES);
        assertTrue(two.contains("Ant Tunnel Park") && two.contains("Pig Beach"), two);
        assertEquals("hmm dunno a good map for that lvl", BotGuide.answer(new Q(Ask.TRAIN, 90, 100000000), bot, 100000000, STUB, SocialFixture.YES));
        String route = BotGuide.answer(new Q(Ask.ROUTE, 0, 102000000), bot, 100000000, STUB, SocialFixture.YES);
        assertEquals("from here go to Ellinia, then Perion", route);
        assertEquals("idk how to get there", BotGuide.answer(new Q(Ask.ROUTE, 0, 109000000), bot, 100000000, STUB, SocialFixture.YES));
    }

    @Test
    void aVeryShyBotMayNotKnow() {
        int shy = SocialFixture.find(p -> p.type() == BotPersona.Archetype.SHY && p.talk() < 30);
        assertEquals("idk sry", BotGuide.answer(new Q(Ask.TRAIN, 30, 100000000), shy, 100000000, STUB, SocialFixture.YES));
    }
}
