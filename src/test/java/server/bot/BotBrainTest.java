package server.bot;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BotBrainTest {
    @Test
    void chatLineHasNoCodeNames() {
        assertEquals("no mobs around", BotBrain.noCodeNames("farm_map, no mobs around"));
        assertEquals("k", BotBrain.noCodeNames("go_platform"));
        assertEquals("level 12 bowman.", BotBrain.noCodeNames("level 12 bowman."));
        assertEquals("", BotBrain.noCodeNames(""));
    }

    @Test
    void parsesAndValidatesReply() {
        BotBrain.Action a = BotBrain.parse("<think>hm</think>```json\n{\"action\": \"give_item\", \"arg\": \"Red Potion\", \"qty\": 5, \"say\": \"here\"}\n```");
        assertEquals(new BotBrain.Action("give_item", "Red Potion", 5, "here"), a);
        assertEquals("stay", BotBrain.parse("{\"action\":\"stay\"}").action());
        assertEquals(100000000, Integer.parseInt(BotBrain.parse("{\"action\": \"go_to_map\", \"arg\": 100000000}").arg()));
        assertNull(BotBrain.parse("{\"action\": \"dance\"}"));
        assertEquals("henesys", BotBrain.parse("{\"action\": \"go_to_map\", \"arg\": \"henesys\"}").arg());
        assertNull(BotBrain.parse("{\"action\": \"go_to_map\", \"arg\": \"\"}"));
        assertNull(BotBrain.parse("{\"action\": \"remember\"}"));
        assertNull(BotBrain.parse("no json here"));
        assertEquals("Up", BotBrain.parse("{\"action\": \"go\", \"arg\": \"Up\", \"say\": \"on it\"}").arg());
        assertEquals("P2", BotBrain.parse("{\"action\": \"go_platform\", \"arg\": \"P2\"}").arg());
        assertNull(BotBrain.parse("{\"action\": \"go\", \"arg\": \"sideways\"}"));
        assertEquals("farm_map", BotBrain.parse("{\"action\": \"farm_map\"}").action());
        assertEquals("top", BotBrain.parse("{\"action\": \"go_top\"}").arg());
        assertEquals("bottom", BotBrain.parse("{\"action\": \"go\", \"arg\": \"bottom\"}").arg());
        assertNull(BotBrain.parse("{\"action\": \"go_platform\", \"arg\": \"the top one\"}"));
    }

    @Test
    void resolvesMapNamesFromStringWz() {
        assertEquals(100000000, BotBrain.mapNamed("go to henesys", 0));
        assertEquals(100000000, BotBrain.mapNamed("go to henesys!", 105040300));
        assertEquals(200000000, BotBrain.mapNamed("take us to Orbis please", 0));
        assertEquals(-1, BotBrain.mapNamed("farm this spot", 0));
    }
}
