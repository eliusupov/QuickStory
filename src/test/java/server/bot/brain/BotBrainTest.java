package server.bot.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BotBrainTest {
    @Test
    void chatLineHasNoCodeNames() {
        assertEquals("no mobs around", BotBrainLlm.noCodeNames("farm_map, no mobs around"));
        assertEquals("k", BotBrainLlm.noCodeNames("go_platform"));
        assertEquals("level 12 bowman.", BotBrainLlm.noCodeNames("level 12 bowman."));
        assertEquals("", BotBrainLlm.noCodeNames(""));
    }

    @Test
    void parsesAndValidatesReply() {
        BotBrain.Action a = BotBrainLlm.parse("<think>hm</think>```json\n{\"action\": \"give_item\", \"arg\": \"Red Potion\", \"qty\": 5, \"say\": \"here\"}\n```");
        assertEquals(new BotBrain.Action("give_item", "Red Potion", 5, "here"), a);
        assertEquals("stay", BotBrainLlm.parse("{\"action\":\"stay\"}").action());
        assertEquals(100000000, Integer.parseInt(BotBrainLlm.parse("{\"action\": \"go_to_map\", \"arg\": 100000000}").arg()));
        assertNull(BotBrainLlm.parse("{\"action\": \"dance\"}"));
        assertEquals("henesys", BotBrainLlm.parse("{\"action\": \"go_to_map\", \"arg\": \"henesys\"}").arg());
        assertNull(BotBrainLlm.parse("{\"action\": \"go_to_map\", \"arg\": \"\"}"));
        assertNull(BotBrainLlm.parse("{\"action\": \"remember\"}"));
        assertNull(BotBrainLlm.parse("no json here"));
        assertEquals("Up", BotBrainLlm.parse("{\"action\": \"go\", \"arg\": \"Up\", \"say\": \"on it\"}").arg());
        assertEquals("P2", BotBrainLlm.parse("{\"action\": \"go_platform\", \"arg\": \"P2\"}").arg());
        assertNull(BotBrainLlm.parse("{\"action\": \"go\", \"arg\": \"sideways\"}"));
        assertEquals("farm_map", BotBrainLlm.parse("{\"action\": \"farm_map\"}").action());
        assertEquals("top", BotBrainLlm.parse("{\"action\": \"go_top\"}").arg());
        assertEquals("bottom", BotBrainLlm.parse("{\"action\": \"go\", \"arg\": \"bottom\"}").arg());
        assertNull(BotBrainLlm.parse("{\"action\": \"go_platform\", \"arg\": \"the top one\"}"));
    }

    @Test
    void resolvesMapNamesFromStringWz() {
        assertEquals(100000000, BotBrainLlm.mapNamed("go to henesys", 0));
        assertEquals(100000000, BotBrainLlm.mapNamed("go to henesys!", 105040300));
        assertEquals(200000000, BotBrainLlm.mapNamed("take us to Orbis please", 0));
        assertEquals(-1, BotBrainLlm.mapNamed("farm this spot", 0));
    }
}
