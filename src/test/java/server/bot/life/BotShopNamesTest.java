package server.bot.life;

import client.Character;
import client.Job;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BotShopNamesTest {
    @Test
    void titlesAreAsciiAndFit() {
        for (String t : BotShopNames.TITLES) {
            assertTrue(isOk(t), t);
        }
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getName()).thenReturn("Stephanie1234");
        Mockito.when(c.getJob()).thenReturn(Job.FP_MAGE);
        Random rng = new Random(1);
        for (int i = 0; i < 5000; i++) {
            String t = BotShopNames.pick(c, rng);
            assertTrue(isOk(t), t);
        }
    }

    private static boolean isOk(String t) {
        return !t.isBlank() && t.length() <= BotShopNames.MAX_LEN && t.chars().allMatch(ch -> ch >= 32 && ch < 127);
    }
}
