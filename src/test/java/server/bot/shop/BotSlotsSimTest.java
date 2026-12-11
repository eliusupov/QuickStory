package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;
import server.bot.life.BotCashUse;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real UseCashItemHandler through a bot's hands: Vicious' Hammer (+1 slot, at most 2) and Scissors of Karma. */
@Tag("sim")
class BotSlotsSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static void give(Character bot, int cashId) {
        bot.getInventory(InventoryType.CASH).addItem(new Item(cashId, (short) 0, (short) 1));
        bot.setLastUsedCashItem(-10_000);
    }

    @Test
    void theHammerAddsOneSlotEachTimeAndStopsAtTwo() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Character bot = s.bot;
            Equip glove = new Equip(1082002, (short) 0);
            bot.getInventory(InventoryType.EQUIP).addItem(glove);
            int slots = glove.getUpgradeSlots();
            for (int i = 1; i <= 3; i++) {
                give(bot, BotCashUse.HAMMER);
                assertEquals(i <= 2, BotCashUse.hammer(bot, glove), "hammer " + i);
            }
            assertEquals(2, glove.getVicious());
            assertEquals(slots + 2, glove.getUpgradeSlots());
            assertTrue(BotSlots.hammerable(new Equip(1082002, (short) 0)));
            assertFalse(BotSlots.hammerable(glove));
        }
    }

    @Test
    void karmaMakesAnUntradeableKarmaAbleItemTradeable() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Character bot = s.bot;
            Equip seal = new Equip(1022073, (short) 0);
            bot.getInventory(InventoryType.EQUIP).addItem(seal);
            assertTrue(seal.isUntradeable());
            give(bot, BotCashUse.KARMA);
            assertTrue(BotCashUse.karma(bot, seal));
            assertFalse(seal.isUntradeable());
            assertEquals(0, bot.getItemQuantity(BotCashUse.KARMA, false), "the scissors are used up");
        }
    }
}
