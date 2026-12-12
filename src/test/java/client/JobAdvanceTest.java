package client;

import org.junit.jupiter.api.Test;
import scripting.AbstractPlayerInteraction;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobAdvanceTest {
    private final AbstractPlayerInteraction pi = mock(AbstractPlayerInteraction.class);

    private Character chr(Job job, int level) {
        Client client = mock(Client.class);
        when(client.getAbstractPlayerInteraction()).thenReturn(pi);
        when(pi.canGetFirstJob(org.mockito.ArgumentMatchers.anyInt())).thenReturn(true);
        when(pi.canHoldAll(anyList(), anyList())).thenReturn(true);
        Character chr = mock(Character.class);
        when(chr.getJob()).thenReturn(job);
        when(chr.getLevel()).thenReturn(level);
        when(chr.getClient()).thenReturn(client);
        return chr;
    }

    @Test
    void levelsAndChoicesPerTier() {
        assertEquals(List.of(), JobAdvance.options(0, 7));
        assertEquals(List.of(Job.MAGICIAN), JobAdvance.options(0, 9));
        assertEquals(List.of(Job.WARRIOR, Job.MAGICIAN, Job.BOWMAN, Job.THIEF, Job.PIRATE), JobAdvance.options(0, 10));
        assertEquals(List.of(), JobAdvance.options(100, 29));
        assertEquals(List.of(Job.FIGHTER, Job.PAGE, Job.SPEARMAN), JobAdvance.options(100, 30));
        assertEquals(List.of(Job.FP_WIZARD, Job.IL_WIZARD, Job.CLERIC), JobAdvance.options(200, 30));
        assertEquals(List.of(Job.HUNTER, Job.CROSSBOWMAN), JobAdvance.options(300, 30));
        assertEquals(List.of(Job.ASSASSIN, Job.BANDIT), JobAdvance.options(400, 30));
        assertEquals(List.of(Job.BRAWLER, Job.GUNSLINGER), JobAdvance.options(500, 30));
        assertEquals(List.of(Job.CRUSADER), JobAdvance.options(110, 70));
        assertEquals(List.of(Job.HERO), JobAdvance.options(111, 120));
        assertEquals(List.of(), JobAdvance.options(112, 200));
        assertEquals(Job.FP_WIZARD, JobAdvance.match(JobAdvance.options(200, 30), "fp"));
        assertNull(JobAdvance.match(JobAdvance.options(200, 30), "wizard"));
    }

    @Test
    void beginnerBecomesWarriorWithStarterWeaponAndStatReset() {
        Character chr = chr(Job.BEGINNER, 10);

        assertNull(JobAdvance.advance(chr, Job.WARRIOR));

        verify(chr).changeJob(Job.WARRIOR);
        verify(pi).gainItem(1302077, (short) 1);
        verify(chr).resetStats();
    }

    @Test
    void aLateFirstJobGetsTheSkillPointsOfTheLevelsPastTen() {
        Character chr = chr(Job.BEGINNER, 14);

        assertNull(JobAdvance.advance(chr, Job.THIEF));

        verify(chr).gainSp(12, 0, true);
    }

    @Test
    void fighterBecomesCrusaderAtSeventyWithNothingElse() {
        Character chr = chr(Job.FIGHTER, 70);

        assertNull(JobAdvance.advance(chr, Job.CRUSADER));

        verify(chr).changeJob(Job.CRUSADER);
        verify(pi, never()).gainItem(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyShort());
    }

    @Test
    void heroGetsSkillBookAndMasteryGrants() {
        Character chr = chr(Job.CRUSADER, 120);

        assertNull(JobAdvance.advance(chr, Job.HERO));

        verify(chr).changeJob(Job.HERO);
        verify(pi).gainItem(2280003, (short) 1);
        verify(pi).teachSkill(1121001, (byte) 0, (byte) 10, -1L);
        verify(pi).teachSkill(1121010, (byte) 0, (byte) 10, -1L);
    }

    @Test
    void refusedBelowLevel() {
        Character chr = chr(Job.FIGHTER, 69);

        String refusal = JobAdvance.advance(chr, Job.CRUSADER);

        assertNotNull(refusal);
        assertTrue(refusal.contains("70"));
        verify(chr, never()).changeJob(Job.CRUSADER);
    }

    @Test
    void questClassesAreRefused() {
        for (Job job : new Job[]{Job.NOBLESSE, Job.DAWNWARRIOR1, Job.LEGEND, Job.ARAN1, Job.EVAN, Job.EVAN1}) {
            Character chr = chr(job, 200);
            String refusal = JobAdvance.advance(chr, Job.WARRIOR);
            assertTrue(refusal.contains("quest"), job + ": " + refusal);
            verify(chr, never()).changeJob(Job.WARRIOR);
        }
    }
}
