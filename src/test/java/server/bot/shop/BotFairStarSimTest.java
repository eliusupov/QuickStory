package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.BotSim;
import server.bot.fight.BotAmmo;

import java.awt.Point;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The v84 data: Subi 15, Wolbi 17, Kumbi 21, Tobi 23, Wooden Top 19 attack. */
class BotFairStarSimTest {
    private static final int SUBI = 2070000, WOLBI = 2070001, KUMBI = 2070003, TOBI = 2070004, WOODEN_TOP = 2070009;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static Character thief(BotSim t, int mesos) {
        for (Item it : new ArrayList<>(t.bot.getInventory(InventoryType.USE).list())) {
            if (it.getItemId() / 10000 == 207) {
                t.bot.getInventory(InventoryType.USE).removeSlot(it.getPosition()); // the seeded kit's own stars
            }
        }
        t.bot.gainMeso(mesos - t.bot.getMeso(), false);
        return t.bot;
    }

    private static Item set(Character c, int id) {
        return new Item(id, (short) 0, ItemInformationProvider.getInstance().getSlotMax(c.getClient(), id));
    }

    private static void give(Character c, int id, int sets) {
        for (int i = 0; i < sets; i++) {
            c.getInventory(InventoryType.USE).addItem(set(c, id));
        }
        BotPlan.stale(c.getId());
    }

    private static BotSim sim() throws Exception {
        return new BotSim(true, 100000000, new Point(0, 274), new Point(50, 274), Job.ASSASSIN, 50);
    }

    @Test
    void aThiefWithAWoodenTopRefusesWolbiAndTakesKumbi() throws Exception {
        try (BotSim t = sim()) {
            Character thief = thief(t, 5_000_000);
            give(thief, WOODEN_TOP, BotAmmo.sets(thief.getId()));
            assertEquals("false true", BotSupply.fairStar(thief, set(thief, WOLBI), 1_000) + " " + BotSupply.fairStar(thief, set(thief, KUMBI), 1_000));
        }
    }

    /** Owner: he upgrades every one of his sets, not one, and the more attack a star adds the more he pays. */
    @Test
    void heWantsBetterStarsForEverySetAndPaysByTheirAttack() throws Exception {
        try (BotSim t = sim()) {
            Character thief = thief(t, 5_000_000);
            int sets = BotAmmo.sets(thief.getId());
            give(thief, SUBI, sets);
            BotPlan.of(thief);
            assertTrue(BotPrices.wanted(KUMBI) > 0, "his plan asks for them: demand");
            long wolbi = BotSupply.starLimit(thief, set(thief, WOLBI)), kumbi = BotSupply.starLimit(thief, set(thief, KUMBI)), tobi = BotSupply.starLimit(thief, set(thief, TOBI));
            assertTrue(0 < wolbi && wolbi < kumbi && kumbi < tobi, wolbi + " < " + kumbi + " < " + tobi);
            assertTrue(kumbi >= 100_000, "hundreds of thousands for a Kumbi: " + kumbi);

            give(thief, KUMBI, sets - 1); // one Subi set of his best ones is left
            assertTrue(BotSupply.starLimit(thief, set(thief, KUMBI)) > 0, "one better set is not enough");
            give(thief, KUMBI, 1);
            assertEquals(0, BotSupply.starLimit(thief, set(thief, KUMBI)), "every set is a Kumbi");
            assertTrue(BotSupply.starLimit(thief, set(thief, TOBI)) > 0, "a Tobi still beats them");
        }
    }

    /** What he carries past his sets goes: a Subi to the NPC, a star no NPC sells to his stall. */
    @Test
    void starsPastHisSetsAreSold() throws Exception {
        try (BotSim t = sim(); MockedStatic<BotValue> shops = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS)) { // the sim has no NPC shops
            shops.when(() -> BotValue.shopPrice(SUBI)).thenReturn(500);
            Character thief = thief(t, 5_000_000);
            int sets = BotAmmo.sets(thief.getId());
            give(thief, SUBI, 3);
            give(thief, WOLBI, 2);
            give(thief, KUMBI, sets);
            long subis = BotSupply.sellList(thief).stream().filter(s -> s.type() == InventoryType.USE && thief.getInventory(InventoryType.USE).getItem(s.slot()).getItemId() == SUBI).count();
            assertEquals(3, subis);
            for (Item it : thief.getInventory(InventoryType.USE).list()) {
                if (it.getItemId() / 1000 == 2070) {
                    assertEquals(it.getItemId() == SUBI ? BotValue.Fate.SELL : it.getItemId() == WOLBI ? BotValue.Fate.KEEP : BotValue.Fate.USE, BotValue.fate(thief, it), "star " + it.getItemId());
                }
            }
        }
    }

    /** Owner: demand lifts a Kumbi, but it never costs more than the better Tobi, whether or not a Tobi has sold yet. */
    @Test
    void demandLiftsAKumbiButNeverOverATobi() {
        BotPrices.reset();
        Item kumbi = new Item(KUMBI, (short) 0, (short) 500), tobi = new Item(TOBI, (short) 0, (short) 1000);
        long start = BotPrices.fair(kumbi), top = BotPrices.fair(tobi);
        for (int buyer = 1; buyer <= 40; buyer++) {
            BotLedger.close(KUMBI, BotPrices.fair(kumbi), 1, buyer, "stall");
            BotLedger.tick();
            assertTrue(BotPrices.fair(kumbi) <= BotPrices.fair(tobi), "after " + buyer + " sales: Kumbi " + BotPrices.fair(kumbi) + ", Tobi " + BotPrices.fair(tobi));
        }
        assertTrue(BotPrices.fair(kumbi) > 2 * start, "nobody sets it: sales alone moved it from " + start + " to " + BotPrices.fair(kumbi));
        assertTrue(BotPrices.fair(tobi) >= top, "Tobi was " + top + ", now " + BotPrices.fair(tobi));
        BotPrices.reset();
    }
}
