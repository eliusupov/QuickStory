package server.bot;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.life.Monster;
import server.life.MonsterStats;

import static org.junit.jupiter.api.Assertions.assertNull;

/** A bot has no client to run mob AI, so winning the damage lead must never hand it the mob (the owner's client moves and knocks it back). */
class BotControllerTest {
    @Test
    void botNeverBecomesController() {
        Monster mob = new Monster(100100, new MonsterStats());
        Character bot = Mockito.mock(Character.class);
        Mockito.when(bot.isLoggedinWorld()).thenReturn(true);
        Mockito.when(bot.getClient()).thenReturn(new BotClient(0, 1));
        mob.aggroSwitchController(bot, true);
        assertNull(mob.getController());
    }
}
