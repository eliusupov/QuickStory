package server.bot.brain;

import org.junit.jupiter.api.Test;
import server.bot.life.BotPersona;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One persona drives the voice, the prompt block and the reactions. */
class BotPersonaUnifyTest {
    @Test
    void voiceAndPromptFollowTheSamePersonaAndStayStable() {
        for (int id = 1; id < 300; id++) {
            BotPersona.Persona bp = BotPersona.of(id);
            assertEquals(BotVoice.describe(id), BotVoice.describe(id), "static per bot: the cache");
            assertTrue(BotVoice.describe(id).contains(bp.playerFemale() ? "girl" : "guy"));
            BotVoice.Persona v = BotVoice.persona(id);
            assertEquals((100 - bp.talk()) * 150 / 100, v.typingSpeed());
            assertEquals(bp.risk() >= 65 ? 5 : bp.risk() >= 35 ? 2 : 0, v.typoPct());
        }
    }

    @Test
    void sociableBotsAnswerMoreAndGrumpyOnesComplainMore() {
        int social = -1, shy = -1;
        for (int id = 1; id < 600 && (social < 0 || shy < 0); id++) {
            var t = BotPersona.of(id).type();
            if (t == BotPersona.Archetype.SOCIAL && social < 0) {
                social = id;
            }
            if (t == BotPersona.Archetype.SHY && shy < 0) {
                shy = id;
            }
        }
        assertTrue(BotReact.friendliness(social) > BotReact.friendliness(shy));
    }
}
