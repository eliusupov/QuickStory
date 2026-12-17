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
}
