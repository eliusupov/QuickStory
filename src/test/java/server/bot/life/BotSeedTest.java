package server.bot.life;

import server.bot.BotProbe;
import server.bot.BotSim;
import server.bot.shop.BotGear;
import server.bot.shop.BotShopData;

import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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

    @Test
    void fightersOfOneLevelDressDifferently() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(-60, 215), new Point(150, 215), Job.FIGHTER, 35)) {
            java.util.Set<Integer> types = new java.util.HashSet<>();
            java.util.Set<java.util.List<Integer>> outfits = new java.util.HashSet<>();
            for (int id = 60; id < 66; id++) {
                client.Character c = s.addBot(id, "F" + id, new Point(-60, 215), Job.FIGHTER, 35).bot();
                types.add(c.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId() / 10000);
                outfits.add(c.getInventory(InventoryType.EQUIPPED).list().stream().map(Item::getItemId).sorted().toList());
            }
            System.out.println("[variety] weapon types " + types + ", " + outfits.size() + " outfits of 6");
            assertTrue(types.size() > 1 && outfits.size() > 3, "BUG: six Fighters L35 look alike: types " + types + ", outfits " + outfits.size());
        }
    }

    @ParameterizedTest(name = "first job {0}")
    @CsvSource({"200,8", "100,10"})
    void aBeginnerOnMapleIslandIsLeveledAndGivenTheChair(int firstJob, int level) throws Exception {
        try (BotSim s = new BotSim(false, 10000, new Point(0, 0), new Point(100, 0), Job.BEGINNER, 1)) {
            BotSeed.skipIsland(s.bot, firstJob);
            assertEquals(level, s.bot.getLevel());
            assertTrue(s.bot.haveItemWithId(3010000, false), "the Relaxer");
        }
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
            assertTrue(java.util.Arrays.stream(BotBuild.GEAR.get(job.getId() / 10).weapons()).anyMatch(t -> t == type), "weapon type " + type + " is not his branch's");
            assertTrue(BotProbe.hpPotions(s.bot) > 0 && BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.MP) > 0, "both potion kinds");
            assertTrue(s.bot.getMeso() > 0);
            System.out.println("[seed] " + job + " L" + level + " weapon " + weapon.getItemId() + " hp " + s.bot.getCurrentMaxHp() + " mp " + s.bot.getCurrentMaxMp()
                    + " AP left " + s.bot.getRemainingAp() + " SP left " + s.bot.getRemainingSp() + " mesos " + s.bot.getMeso()
                    + " worn " + s.bot.getInventory(InventoryType.EQUIPPED).list().size());
        }
    }

    @Test
    void cleanStripsGearHeCannotWearAndDoesNotRedress() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(-60, 215), new Point(150, 215), Job.FIGHTER, 35)) {
            client.Character c = s.bot;
            c.getInventory(InventoryType.EQUIPPED).removeItem((short) -11, (short) 1, false);
            int bad = java.util.stream.IntStream.range(1302000, 1302200).filter(id -> server.ItemInformationProvider.getInstance().getEquipStats(id) != null && !BotGear.canWear(c, id)).findFirst().getAsInt();
            Item w = server.ItemInformationProvider.getInstance().getEquipById(bad);
            w.setPosition((short) -11);
            c.getInventory(InventoryType.EQUIPPED).addItemFromDB(w);
            int worn = c.getInventory(InventoryType.EQUIPPED).list().size();
            BotSeed.clean(c);
            assertEquals(null, c.getInventory(InventoryType.EQUIPPED).getItem((short) -11), "the unwearable weapon is gone and nothing replaced it for free");
            assertEquals(worn - 1, c.getInventory(InventoryType.EQUIPPED).list().size());
        }
    }
}
