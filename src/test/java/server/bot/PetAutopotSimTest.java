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
import server.TimerManager;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pet drinks one potion per request, and another only after a wait and only while HP is still under the line. */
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

    private static void pass(long ms) {
        BotClock.advance(ms);
        TimerManager.getInstance().runDue();
    }

    private static void ask(Client c, Item pot) {
        PetAutopotProcessor.clientRequest(c, pot.getPosition(), WHITE);
    }

    @Test
    void oneAtATimeAndOnlyWhileUnderTheLine() throws Exception {
        try (BotSim s = BotEval.hunt(new BotEval.Case("pet", new BotEval.Spec(Job.FIGHTER, 60, 104040000), 104040000, 1))) {
            Character c = s.bot;
            Client cl = c.getClient();
            Field away = Character.class.getDeclaredField("awayFromWorld");
            away.setAccessible(true);
            ((AtomicBoolean) away.get(c)).set(false);
            Item pot = new Item(WHITE, (short) 0, (short) 50);
            c.getInventory(InventoryType.USE).addItem(pot);
            int max = c.getCurrentMaxHp(), had = left(c);
            assertTrue(max > 1500, "setup: max HP " + max);
            int line = max / 2;

            c.updateHp(line);
            ask(cl, pot);
            ask(cl, pot);
            assertEquals(had - 1, left(c), "a burst of requests is one potion");
            pass(5000);
            assertEquals(had - 1, left(c), "over the line: no more");

            c.updateHp(line - 800); // three potions to get back over the line, which the server knows to within 5%
            ask(cl, pot);
            assertEquals(had - 2, left(c));
            pass(1000);
            assertEquals(had - 2, left(c), "waits between potions");
            pass(300);
            assertEquals(had - 3, left(c));
            pass(1300);
            assertEquals(had - 4, left(c));
            pass(1300);
            pass(1300);
            assertEquals(had - 4, left(c), "stops once over the line");

            c.getKeymap().put(91, new KeyBinding(7, WHITE));
            c.updateHp(line - 100 + 200);
            c.addMPHP(-250, 0);
            ask(cl, pot);
            assertEquals(had - 5, left(c), "the server's own drink and the client's request for the same hit are one potion");
            pass(5000);
            c.updateHp(max);
            c.addMPHP(-100, 0);
            assertEquals(had - 5, left(c), "a hit well over the line drinks nothing");
        }
    }
}
