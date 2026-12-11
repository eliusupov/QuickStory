package server.bot.life;

import server.bot.Bot;

import org.junit.jupiter.api.Test;
import server.maps.MapleMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BotPassThroughTest {
    private static MapleMap map(int id) {
        MapleMap m = mock(MapleMap.class);
        when(m.getId()).thenReturn(id);
        return m;
    }

    @Test
    void aSoloBotWithATrainingMapPassesThroughEveryOtherMapAndFightsOnItsOwn() throws Exception {
        Bot b = new Bot();
        java.lang.reflect.Field f = BotSolo.class.getDeclaredField("choice");
        f.setAccessible(true);
        assertFalse(b.solo.passing(map(220010500)), "no training map yet: he fights where he is");
        f.setInt(b.solo, 220010600);
        assertTrue(b.solo.passing(map(220010500)), "Terrace Hall is on the way");
        assertFalse(b.solo.passing(map(220010600)), "his own map");
        b.stay = true;
        assertFalse(b.solo.passing(map(220010500)), "ordered to stay: not his trip");
    }
}
