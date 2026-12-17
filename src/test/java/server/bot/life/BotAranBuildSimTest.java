package server.bot.life;

import client.Character;
import client.Job;
import client.Skill;
import client.SkillFactory;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import server.bot.BotProbe;
import server.bot.BotSim;
import server.bot.shop.BotGear;
import server.bot.shop.BotShopData;

import java.awt.Point;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An Aran bot from a new Legend to his 4th job: his AP and SP spent by the table, a polearm worn, potions bought. */
class BotAranBuildSimTest {
    private static final int POLEARM = 144;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static Map<Integer, Integer> skills(Character c) {
        Map<Integer, Integer> out = new TreeMap<>();
        for (Skill sk : c.getSkills().keySet()) {
            if (sk.getId() / 10000 >= 2100 && c.getSkillLevel(sk) > 0) {
                out.put(sk.getId(), (int) c.getSkillLevel(sk));
            }
        }
        return out;
    }

    @ParameterizedTest(name = "{0} L{1}")
    @CsvSource({"ARAN1,10", "ARAN1,29", "ARAN2,30", "ARAN2,69", "ARAN3,70", "ARAN3,119", "ARAN4,120", "ARAN4,150"})
    void seededAranHasHisJobAPSPAndAPolearm(Job job, int level) throws Exception {
        try (BotSim s = new BotSim(false, 140010000, new Point(-60, 215), new Point(150, 215), job, level)) {
            Character c = s.bot;
            assertEquals(job, c.getJob());
            assertEquals(level, c.getLevel());
            Item w = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
            assertNotNull(w, "a weapon is worn");
            assertEquals(POLEARM, w.getItemId() / 10000, "an Aran wears a polearm only");
            assertTrue(BotProbe.hpPotions(c) > 0 && BotShopData.count(BotShopData.uses(c), BotShopData.Kind.MP) > 0, "both potion kinds");
            assertEquals(0, c.getRemainingAp(), "all AP spent");
            assertTrue(c.getStr() > c.getDex() && c.getInt() == 4 && c.getLuk() == 4, "STR main, DEX second: " + c.getStr() + "/" + c.getDex());
            Map<Integer, Integer> sk = skills(c);
            System.out.println("[aran] " + job + " L" + level + " weapon " + w.getItemId() + " str " + c.getStr() + " dex " + c.getDex() + " SP left " + c.getRemainingSp() + " skills " + sk);
            for (int id : sk.keySet()) {
                assertTrue(sk.get(id) <= SkillFactory.getSkill(id).getMaxLevel(), id + " above its max");
                assertTrue(BotGear.canWear(c, w.getItemId()), "his own polearm fits him");
            }
        }
    }

    @Test
    void firstJobSpendsHisSixtyOnePointsOnTheFourSkills() throws Exception {
        try (BotSim s = new BotSim(false, 140010000, new Point(-60, 215), new Point(150, 215), Job.ARAN2, 30)) {
            Map<Integer, Integer> sk = skills(s.bot);
            int spent = 0;
            for (int id : new int[]{21000002, 21000000, 21001001, 21001003}) {
                spent += sk.getOrDefault(id, 0);
            }
            assertEquals(61, spent, "Double Swing, Combo Ability, Combat Step, Polearm Booster " + sk);
        }
    }

    /** The quests' skills (QuestGrants) come with their level; until then his rows skip them and the SP waits. */
    @Test
    void aSkillTheQuestsHaveNotGivenYetIsNotBought() throws Exception {
        try (BotSim s = new BotSim(false, 140010000, new Point(-60, 215), new Point(150, 215), Job.ARAN2, 30)) {
            java.util.Set<Integer> no = BotBuildAran.ungranted(s.bot, 2110);
            assertTrue(no.containsAll(java.util.Set.of(21100000, 21100002, 21100004, 21100005, 21110002)), "level 31+ quests: " + no);
            assertTrue(!no.contains(21000000) && !no.contains(21001003), "Combo Ability and Polearm Booster are his: " + no);
            s.bot.gainSp(5, 0, false);
            BotBuild.spend(s.bot);
            for (int id : no) {
                assertEquals(0, s.bot.getSkillLevel(SkillFactory.getSkill(id)), id + " bought before the quest gave it");
            }
            assertEquals(5, s.bot.getRemainingSp() + skills(s.bot).getOrDefault(21100001, 0) - 1, "the SP went to Triple Swing or waits: " + skills(s.bot));
        }
    }

    @Test
    @org.junit.jupiter.api.Disabled("JobAdvance FOURTH_JOB_SKILLS has no 2112 entry: Aran 4th-job skills stay master 0; enable once it teaches them")
    void fourthJobGivesEverySkillOfHisTableAMasterLevelSoItsBookCanBeBought() throws Exception {
        try (BotSim s = new BotSim(false, 140010000, new Point(-60, 215), new Point(150, 215), Job.ARAN4, 120)) {
            for (int[] row : BotBuild.tableOf(s.bot)) {
                Skill sk = SkillFactory.getSkill(row[0]);
                if (row[0] / 10000 == 2112 && sk.isFourthJob()) {
                    assertTrue(s.bot.getMasterLevel(sk) > 0, row[0] + " has no master level: no SP, no book");
                }
            }
        }
    }
}
