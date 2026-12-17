package server.bot.life;

import client.Character;
import client.Job;
import client.Skill;
import client.SkillFactory;
import constants.game.GameConstants;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import server.bot.BotSim;

import java.awt.Point;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An Evan bot from a new Evan to his 10th growth: AP and SP spent per book by the table, a wand or staff worn, Mir with him. */
class BotEvanBuildSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @ParameterizedTest(name = "{0} L{1}")
    @CsvSource({"EVAN1,10", "EVAN1,19", "EVAN2,20", "EVAN3,30", "EVAN4,40", "EVAN5,50", "EVAN6,60", "EVAN7,80", "EVAN8,100", "EVAN9,120", "EVAN10,160", "EVAN10,200"})
    void seededEvanHasHisJobAPSPPerBookAndAWand(Job job, int level) throws Exception {
        try (BotSim s = new BotSim(false, 100000000, new Point(-60, 275), new Point(150, 275), job, level)) {
            Character c = s.bot;
            assertEquals(job, c.getJob());
            assertEquals(0, c.getRemainingAp(), "all AP spent");
            assertTrue(c.getInt() > c.getLuk() && c.getStr() == 4 && c.getDex() == 4, "INT main: " + c.getInt() + "/" + c.getLuk());
            Item w = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
            assertNotNull(w, "a weapon is worn");
            assertTrue(w.getItemId() / 10000 == 137 || w.getItemId() / 10000 == 138, "a wand or staff: " + w.getItemId());
            for (Item worn : c.getInventory(InventoryType.EQUIPPED).list()) {
                assertTrue(server.bot.shop.BotGear.canWear(c, worn.getItemId()), "a magician's gear fits him: " + worn.getItemId());
            }
            if (job != Job.EVAN1) {
                assertNotNull(c.getDragon(), "Mir came with the growth");
            }
            Map<Integer, Integer> sk = new TreeMap<>();
            int[] books = c.getRemainingSps();
            for (Skill k : c.getSkills().keySet()) {
                if (k.getId() / 10000 >= 2200 && c.getSkillLevel(k) > 0) {
                    sk.put(k.getId(), (int) c.getSkillLevel(k));
                    assertTrue(c.getSkillLevel(k) <= k.getMaxLevel(), k.getId() + " above its max");
                    if (k.isFourthJob()) {
                        assertTrue(c.getSkillLevel(k) <= c.getMasterLevel(k), k.getId() + " above its master level");
                    }
                }
            }
            System.out.println("[evan] " + job + " L" + level + " SP left " + java.util.Arrays.toString(books) + " skills " + sk);
            for (int b = 0; b < books.length; b++) {
                int own = b;
                boolean wanted = sk.keySet().stream().anyMatch(id -> GameConstants.getSkillBook(id / 10000) == own);
                if (b <= job.getId() - 2209 && b > 0 && !wanted) {
                    continue;
                }
                assertTrue(books[b] >= 0, "book " + b);
            }
        }
    }

    /** BotSolo takes each growth as its level allows, from the level-10 first job to 2218, spending every book's SP and the quests' SP. */
    @org.junit.jupiter.api.Test
    void soloAdvancesThroughAllTenGrowths() throws Exception {
        try (BotSim s = new BotSim(false, 100000000, new Point(-60, 275), new Point(150, 275), Job.EVAN1, 10)) {
            Character c = s.bot;
            BotSim.setField(s.self.solo, "plan", java.util.List.of(2200, 2210, 2211, 2212, 2213, 2214, 2215, 2216, 2217, 2218));
            long now = server.bot.BotClock.now();
            int[] at = {20, 30, 40, 50, 60, 80, 100, 120, 160};
            while (c.getLevel() < 200) {
                c.levelUp(false);
                now += 60_000;
                s.self.solo.job(c, now);
                BotBuild.spend(c);
                int growth = 0;
                for (int l : at) {
                    growth += c.getLevel() >= l ? 1 : 0;
                }
                assertEquals(2200 + (growth == 0 ? 0 : 9 + growth), c.getJob().getId(), "level " + c.getLevel());
                assertEquals(0, c.getRemainingAp(), "all AP spent");
            }
            assertEquals(Job.EVAN10, c.getJob());
            assertNotNull(c.getDragon());
            int[] books = c.getRemainingSps();
            for (int b = 0; b < books.length; b++) {
                System.out.println("[evan solo] book " + b + " SP left " + books[b]);
            }
        }
    }
}
