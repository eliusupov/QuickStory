package server.bot.shop;

import client.Job;
import client.inventory.Equip;
import client.inventory.InventoryType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.ItemInformationProvider;
import server.bot.BotSim;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** owner: a beginner wants what beginners wanted, any weapon he can use (a snowboard over his first axe); a warrior keeps his branch's type. */
class BotBeginnerGearSimTest {
    private static final int AXE = 1312004, AQUA_SNOWBOARD = 1442013; // Hand Axe; Aqua Snowboard, lv 12, any job

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static BotSim wielding(Job job, int level) throws Exception {
        BotSim s = new BotSim(true, 100000000, new Point(0, 274), new Point(50, 274), job, level);
        s.bot.getInventory(InventoryType.EQUIPPED).removeItem((short) -11);
        Equip axe = (Equip) ItemInformationProvider.getInstance().getEquipById(AXE);
        axe.setPosition((short) -11);
        s.bot.getInventory(InventoryType.EQUIPPED).addItemFromDB(axe);
        return s;
    }

    @Test
    void aBeginnerWithAnAxeCanTakeUpASnowboard() throws Exception {
        try (BotSim s = wielding(Job.BEGINNER, 15)) {
            assertTrue(BotGear.canWear(BotGear.me(s.bot, List.of()), BotGear.Req.of(AQUA_SNOWBOARD), AQUA_SNOWBOARD), "a beginner has no branch to keep to");
        }
        try (BotSim s = wielding(Job.FIGHTER, 30)) {
            assertFalse(BotGear.canWear(BotGear.me(s.bot, List.of()), BotGear.Req.of(AQUA_SNOWBOARD), AQUA_SNOWBOARD), "a fighter keeps his branch's weapons");
        }
    }
}
