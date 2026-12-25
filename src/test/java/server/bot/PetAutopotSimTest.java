package server.bot;

import client.Character;
import client.Client;
import client.Job;
import client.keybind.KeyBinding;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.processor.action.PetAutopotProcessor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pet drinks at once until HP is over the player's line, and not one potion more. */
@Tag("sim")
class PetAutopotSimTest {
    private static final int WHITE = 2000002; // 300 HP

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static int left(Character c) {
        return c.getInventory(InventoryType.USE).countById(WHITE);
    }

    private static boolean over(Character c, int max) {
        return c.getHp() * 100 / max >= 30 && c.getHp() <= max * 30 / 100 + 300 + max / 100;
    }

    private static void ask(Client c, Item pot) {
        PetAutopotProcessor.clientRequest(c, pot.getPosition(), WHITE);
    }

    @Test
    void fillsOverTheLineAtOnceAndNoFurther() throws Exception {
        try (BotSim s = BotEval.hunt(new BotEval.Case("pet", new BotEval.Spec(Job.FIGHTER, 60, 104040000), 104040000, 1))) {
            Character c = s.bot;
            Client cl = c.getClient();
            Field away = Character.class.getDeclaredField("awayFromWorld");
            away.setAccessible(true);
            ((AtomicBoolean) away.get(c)).set(false);
            Item pot = new Item(WHITE, (short) 0, (short) 200);
            c.getInventory(InventoryType.USE).addItem(pot);
            int max = c.getCurrentMaxHp(), line = max * 30 / 100, had = left(c);
            c.getKeymap().put(91, new KeyBinding(7, WHITE));
            assertTrue(line > 700, "setup: max HP " + max);

            c.updateHp(max);
            c.applyHpMpChange(0, -(max - 50), 0);
            assertEquals(had, left(c), "the pet never asked: the server drinks nothing by itself");
            ask(cl, pot);
            int full = (line - 50 + 299) / 300;
            assertTrue(full >= 3 && over(c, max), "one hit to 50 HP: filled over the line at once, HP " + c.getHp());
            assertTrue(had - left(c) <= full + 1, "and not more: " + (had - left(c)));

            for (int hit = 0; hit < 20; hit++) { // HP costs the server answers first (Dragon Roar), each followed by the client's own request
                BotClock.advance(1500);
                c.updateHp(line + 100);
                int before = left(c);
                c.applyHpMpChange(0, -200, 0);
                ask(cl, pot);
                ask(cl, pot);
                assertEquals(before - 1, left(c), "one potion was enough, hit " + hit);
            }

            BotClock.advance(1500);
            c.updateHp(max);
            int before = left(c);
            c.applyHpMpChange(0, -100, 0);
            assertEquals(before, left(c), "a hit well over the line drinks nothing");

            c.updateHp(max * 58 / 100); // the slider moved up to 60%
            for (int i = 0; i < 7; i++) {
                BotClock.advance(1500);
                c.updateHp(max * 58 / 100);
                ask(cl, pot);
            }
            BotClock.advance(1500);
            c.updateHp(50);
            ask(cl, pot);
            assertTrue(c.getHp() * 100 / max >= 60 && c.getHp() < max * 60 / 100 + 301 + max / 100, "fills to the new line: " + c.getHp() + "/" + max);
        }
    }
}
