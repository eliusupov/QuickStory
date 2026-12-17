package server.bot.party;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotLpqDarkSightTest {
    private static Character with(int skill) {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getSkillLevel(skill)).thenReturn(5);
        return c;
    }

    @Test
    void rogueAndNightWalkerDarkSightBothCarryTheGolemDuty() {
        assertEquals(4001003, BotLpq.darkSightId(with(4001003)));
        assertEquals(14001003, BotLpq.darkSightId(with(14001003)));
        assertTrue(BotLpq.darkSight(with(14001003)));
        assertFalse(BotLpq.darkSight(with(2101002)));
        assertEquals(0, BotLpq.darkSightId(with(2101002)));
    }
}
