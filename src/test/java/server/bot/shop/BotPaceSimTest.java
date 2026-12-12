package server.bot.shop;

import client.Job;
import client.inventory.Equip;
import client.inventory.InventoryType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.ItemInformationProvider;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** owner: bots look ahead in time, not a fixed 5 levels: soon gear is worth most of its value, far gear little; one future piece per slot. */
class BotPaceSimTest {
    private static final int WIZARD_STAFF = 1382002, MAPLE_STAFF = 1382009, MAPLE_LAMA_STAFF = 1382012; // lv 25, 35, 43

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void tearDown() {
        BotPace.clear();
    }

    private static void server(int minsPerLevel) {
        BotPace.clear();
        for (int l = 2; l <= 70; l++) {
            BotPace.level(0, l, minsPerLevel);
        }
    }

    private static BotSim mage(int level) throws Exception {
        BotSim s = new BotSim(true, 100000000, new Point(0, 274), new Point(50, 274), Job.FP_WIZARD, level);
        s.bot.getInventory(InventoryType.EQUIPPED).removeItem((short) -11);
        Equip staff = (Equip) ItemInformationProvider.getInstance().getEquipById(WIZARD_STAFF);
        staff.setPosition((short) -11);
        s.bot.getInventory(InventoryType.EQUIPPED).addItemFromDB(staff);
        s.bot.setExp(0);
        return s;
    }

    @Test
    void soonGearIsWorthMostOfItsValueFarGearLittleAndThereIsNoFixedLevelCut() throws Exception {
        server(20);
        try (BotSim s = mage(41)) {
            double soon = BotGear.aheadShare(s.bot, MAPLE_LAMA_STAFF); // 2 levels x 20 min
            assertEquals(1 / (1 + (40 / 60.0) / BotGear.HALF_HOURS), soon, 1e-6, "40 minutes off");
        }
        try (BotSim s = mage(30)) {
            double far = BotGear.aheadShare(s.bot, MAPLE_LAMA_STAFF); // 13 levels x 20 min, past the old 5-level cut
            assertTrue(far > 0 && far < 0.5, "13 levels off is still worth a little: " + far);
            int id = s.bot.getId();
            for (int l = 2; l <= 70; l++) {
                BotPace.level(id, l, 5); // he levels four times as fast as the server
            }
            assertTrue(BotGear.aheadShare(s.bot, MAPLE_LAMA_STAFF) > far, "a fast leveller wears it sooner, so it is worth more to him");
        }
    }

    @Test
    void oneFuturePiecePerSlotAndNothingAtOrUnderHisLevel() throws Exception {
        server(20);
        try (BotSim s = mage(33)) {
            assertTrue(BotGear.aheadShare(s.bot, MAPLE_LAMA_STAFF) > 0);
            assertEquals(0, BotGear.aheadShare(s.bot, WIZARD_STAFF), "under his level: not a future piece");
            s.bot.getInventory(InventoryType.EQUIP).addItem(ItemInformationProvider.getInstance().getEquipById(MAPLE_STAFF));
            assertEquals(0, BotGear.aheadShare(s.bot, MAPLE_LAMA_STAFF), "a future staff already waits in his bag");
        }
    }

    @Test
    void withNoLevellingKnownNothingIsBoughtAhead() throws Exception {
        BotPace.clear();
        try (BotSim s = mage(41)) {
            assertEquals(0, BotGear.aheadShare(s.bot, MAPLE_LAMA_STAFF), 1e-9);
        }
    }
}
