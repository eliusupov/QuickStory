package server.bot.fight;

import client.Character;
import client.Disease;
import client.Job;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** v84 client rules for the Cygnus jobs (bot-client-formulas.md N): accuracy / avoid 0x7a2162, weapon crit skill 0x7873cd. */
class BotCygnusClientTest {
    @Test
    void thunderBreakerIsAnOrdinaryPirateNotABrawler() {
        for (int job : new int[]{1500, 1510, 1511, 1512}) {
            assertEquals(30 + 15, BotFight.baseAccuracy(job, 50, 50), "accuracy " + job);
            assertEquals(25 + 12, BotFight.baseAvoid(job, 50, 50), "avoid " + job);
        }
        assertEquals(45 + 15, BotFight.baseAccuracy(511, 50, 50));
        assertEquals(25 + 75, BotFight.baseAvoid(511, 50, 50));
    }

    @Test
    void otherCygnusAranAndEvanJobsFollowTheirHundredsDigit() {
        assertEquals(40 + 25, BotFight.baseAccuracy(1100, 50, 50), "Dawn Warrior, warrior");
        assertEquals(40 + 25, BotFight.baseAccuracy(1200, 50, 50), "Blaze Wizard, mage");
        assertEquals(30 + 15, BotFight.baseAccuracy(1311, 50, 50), "Wind Archer, bowman");
        assertEquals(30 + 15, BotFight.baseAccuracy(1412, 50, 50), "Night Walker, thief");
        assertEquals(40 + 25, BotFight.baseAccuracy(1000, 50, 50), "Noblesse");
        assertEquals(40 + 25, BotFight.baseAccuracy(2112, 50, 50), "Aran, warrior");
        assertEquals(40 + 25, BotFight.baseAccuracy(2218, 50, 50), "Evan, mage");
        for (int job : new int[]{1100, 1200, 1311, 1412, 2112, 2218}) {
            assertEquals(25 + 12, BotFight.baseAvoid(job, 50, 50), "avoid " + job);
        }
    }

    @Test
    void weaponCritSkillReadsTheCygnusIdsOnlyForJobsInTheThousand() {
        assertEquals(13000000, BotFightPhys.weaponCritSkill(1311, 45, true));
        assertEquals(13000000, BotFightPhys.weaponCritSkill(1300, 46, true));
        assertEquals(14100001, BotFightPhys.weaponCritSkill(1412, 47, true));
        assertEquals(3000001, BotFightPhys.weaponCritSkill(2112, 45, true), "Aran is job / 1000 == 2");
        assertEquals(4100001, BotFightPhys.weaponCritSkill(410, 47, true));
        assertEquals(0, BotFightPhys.weaponCritSkill(1311, 45, false), "bow crit needs a ranged attack");
        assertEquals(0, BotFightPhys.weaponCritSkill(1412, 47, false));
        assertEquals(15110000, BotFightPhys.weaponCritSkill(1511, 48, false));
        assertEquals(15110000, BotFightPhys.weaponCritSkill(512, 48, false), "knuckle: no job test");
    }

    @Test
    void cygnusCritSkillsHaveTheirSkillWzPropAndDamage() {
        assertEquals(12, BotAran.levelInt(13000000, 1, "prop"));
        assertEquals(105, BotAran.levelInt(13000000, 1, "damage"));
        assertEquals(21, BotAran.levelInt(14100001, 1, "prop"));
        assertEquals(113, BotAran.levelInt(14100001, 1, "damage"));
        assertEquals(12, BotAran.levelInt(15110000, 1, "prop"));
        assertEquals(105, BotAran.levelInt(15110000, 1, "damage"));
    }

    @Test
    void knuckleSwingRollsThePhysicalLineOnlyWithTheCritSkillLearned() {
        BotFight.Attacker att = BotFight.attacker(1511, 1482000, 50, 50, 10, 50, 100, 5, 60, 70, 6, 0, 0);
        assertNotNull(thunderBreaker(1511, 5, att));
        assertNull(thunderBreaker(1511, 0, att));
        assertNull(thunderBreaker(512, 0, att), "a Brawler has no 15110000");
    }

    private static BotKeydown.Line thunderBreaker(int job, int critLevel, BotFight.Attacker att) {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getJob()).thenReturn(Job.getById(job));
        Mockito.when(c.getSkillLevel(15110000)).thenReturn(critLevel);
        Mockito.when(c.hasDisease(Disease.DARKNESS)).thenReturn(false);
        return BotMelee.critPunch(c, 0, 100, 1482000, att, 5);
    }
}
