package server.bot.fight;

import client.BuffStat;
import client.Character;
import client.Job;
import client.SkillFactory;
import constants.skills.Assassin;
import constants.skills.Rogue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sim")
class BotDismissSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static void up(Character c, int skill) {
        c.changeSkillLevel(SkillFactory.getSkill(skill), (byte) 20, 20, -1);
        SkillFactory.getSkill(skill).getEffect(20).applyTo(c);
    }

    /** Star throws and dagger swings alike: he leaves Dark Sight before the attack lands. */
    @Test
    void noAttackComesOutOfDarkSight() throws Exception {
        for (Job job : new Job[]{Job.ASSASSIN, Job.BANDIT}) {
            Point st = new Point(0, 0);
            try (BotSim s = new BotSim(true, 104040000, st, st, job, 40)) {
                up(s.self.bot, Rogue.DARK_SIGHT);
                assertNotNull(s.self.bot.getBuffedValue(BuffStat.DARKSIGHT), job + " no Dark Sight");
                s.self.farm = true;
                Point at = s.self.bot.getPosition();
                s.mob(100100, at.x + 60, at.y);
                boolean hit = s.run(60_000, () -> s.self.stats.dealt > 0 || s.self.stats.killsEver > 0);
                assertTrue(hit, job + " never attacked");
                assertNull(s.self.bot.getBuffedValue(BuffStat.DARKSIGHT), job + " attacked from Dark Sight");
            }
        }
    }

    /** Haste brought into a town ends there, his own or a party member's, and no party buff brings it back; in the field it stays. */
    @Test
    void noHasteInTown() throws Exception {
        for (int map : new int[]{100000000, 104040000}) {
            Point st = new Point(0, 0);
            try (BotSim s = new BotSim(true, map, st, st, Job.ASSASSIN, 40)) {
                boolean town = map == 100000000;
                assertEquals(town, s.map.isTown(), "map " + map);
                up(s.self.bot, Assassin.HASTE);
                assertNotNull(s.self.bot.getBuffedValue(BuffStat.SPEED));
                s.run(500, () -> false);
                assertEquals(town, s.self.bot.getBuffedValue(BuffStat.SPEED) == null, "map " + map);
                assertEquals(town, BotBuff.townBars(s.self.bot, SkillFactory.getSkill(Assassin.HASTE).getEffect(20)));
                assertFalse(town && s.self.bot.getBuffedValue(BuffStat.JUMP) != null);
            }
        }
    }
}
