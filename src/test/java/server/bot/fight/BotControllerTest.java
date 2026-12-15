package server.bot.fight;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotClient;
import server.life.Monster;
import server.life.MonsterStats;

import static org.junit.jupiter.api.Assertions.assertNull;

/** A bot has no client to run mob AI, so winning the damage lead never makes it the mob's player controller (BotMobs drives the mob instead, see BotMobsTest). */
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

    /** A real player's client runs a boss he controls: a bot's damage lead does not hand it to the server driver (each hand-over snapped the boss). */
    @Test
    void aPlayersBossStaysHis() throws Exception {
        MonsterStats st = new MonsterStats();
        st.setBoss(true);
        Monster boss = new Monster(9300012, st);
        Character player = Mockito.mock(Character.class);
        Mockito.when(player.getClient()).thenReturn(Mockito.mock(client.Client.class));
        java.lang.reflect.Method set = Monster.class.getDeclaredMethod("setController", Character.class); // the player's path needs a live map
        set.setAccessible(true);
        set.invoke(boss, player);
        Character bot = Mockito.mock(Character.class);
        Mockito.when(bot.isAlive()).thenReturn(true);
        Mockito.when(bot.getClient()).thenReturn(new BotClient(0, 1));
        boss.aggroSwitchController(bot, true);
        org.junit.jupiter.api.Assertions.assertSame(player, boss.getController());
        org.junit.jupiter.api.Assertions.assertFalse(boss.isBotDriven());
    }
}
