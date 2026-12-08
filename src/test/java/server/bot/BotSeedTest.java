package server.bot;

import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One seeded character per weapon family: job and level reached, the branch's weapon type worn, potions and mesos in the bag. */
class BotSeedTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @ParameterizedTest(name = "{0} L{1}")
    @CsvSource({"FIGHTER,35,130", "ASSASSIN,40,147", "PRIEST,75,137"}) // weapon item type: sword, claw, wand (the 2H sword and the staff also count)
    void seededCharacterHasJobLevelGearAndStock(Job job, int level, int weaponType) throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(-60, 215), new Point(150, 215), job, level)) {
            assertEquals(job, s.bot.getJob());
            assertEquals(level, s.bot.getLevel());
            Item weapon = s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
            assertNotNull(weapon, "a weapon is worn");
            int type = weapon.getItemId() / 10000;
            assertTrue(type == weaponType || type == weaponType + 10, "weapon type " + type);
            assertTrue(BotProbe.hpPotions(s.bot) > 0 && BotShop.count(BotShop.uses(s.bot), BotShop.Kind.MP) > 0, "both potion kinds");
            assertTrue(s.bot.getMeso() > 0);
            System.out.println("[seed] " + job + " L" + level + " weapon " + weapon.getItemId() + " hp " + s.bot.getCurrentMaxHp() + " mp " + s.bot.getCurrentMaxMp()
                    + " AP left " + s.bot.getRemainingAp() + " SP left " + s.bot.getRemainingSp() + " mesos " + s.bot.getMeso()
                    + " worn " + s.bot.getInventory(InventoryType.EQUIPPED).list().size());
        }
    }
}
