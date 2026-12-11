package server.bot.brain;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.maps.MapleMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotWhereTest {
    @Test
    void mapAreaAndWorldAsAPlayerReadsThem() {
        Character c = Mockito.mock(Character.class);
        MapleMap m = Mockito.mock(MapleMap.class);
        Mockito.when(c.getMap()).thenReturn(m);
        Mockito.when(c.getWorld()).thenReturn(0);
        Mockito.when(m.getMapName()).thenReturn("Henesys Hunting Ground I");
        Mockito.when(m.getStreetName()).thenReturn("Victoria Road");
        assertEquals("Henesys Hunting Ground I (Victoria Road), world Scania", BotBrain.where(c));
        Mockito.when(m.getStreetName()).thenReturn(null);
        assertEquals("Henesys Hunting Ground I, world Scania", BotBrain.where(c));
    }
}
