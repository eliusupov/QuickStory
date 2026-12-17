package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The v84 data: Wolbi 17, Kumbi 21, Wooden Top 19 attack. */
class BotFairStarSimTest {
    private static final int WOLBI = 2070001, KUMBI = 2070003, WOODEN_TOP = 2070009;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    /** A thief holding 8 stacks of Wooden Top refuses Wolbi (worse) and takes Kumbi (better) at a price he can pay: fairStar is not what keeps him from Kumbi. */
    @Test
    void aThiefWithAWoodenTopRefusesWolbiAndTakesKumbi() throws Exception {
        try (BotSim t = new BotSim(true, 100000000, new Point(0, 274), new Point(50, 274), Job.ASSASSIN, 50)) {
            Character thief = t.bot;
            for (Item it : new java.util.ArrayList<>(thief.getInventory(InventoryType.USE).list())) {
                if (it.getItemId() / 10000 == 207) {
                    thief.getInventory(InventoryType.USE).removeSlot(it.getPosition()); // the seeded kit's own stars
                }
            }
            short full = server.ItemInformationProvider.getInstance().getSlotMax(thief.getClient(), WOODEN_TOP); // Claw Mastery's bigger stack
            for (int i = 0; i < 8; i++) { // the band's 8 full stacks: not short of stars, so only a better star is taken
                thief.getInventory(InventoryType.USE).addItem(new Item(WOODEN_TOP, (short) 0, full));
            }
            thief.gainMeso(5_000_000, false);
            BotPlan.stale(thief.getId());
            boolean wolbi = BotSupply.fairStar(thief, new Item(WOLBI, (short) 0, (short) 800), 1_000);
            boolean kumbi = BotSupply.fairStar(thief, new Item(KUMBI, (short) 0, (short) 800), 1_000);
            Item k = new Item(KUMBI, (short) 0, (short) 800);
            assertEquals("false true", wolbi + " " + kumbi);
        }
    }
}
