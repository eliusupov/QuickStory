package client;

import org.junit.jupiter.api.Test;
import scripting.AbstractPlayerInteraction;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobAdvanceNewClassesTest {
    private final AbstractPlayerInteraction pi = mock(AbstractPlayerInteraction.class);
    private final Set<Integer> done = new HashSet<>();
    private Job job;
    private int level;
    private int sp;

    private Character chr(Job start, int lv) {
        job = start;
        level = lv;
        Client client = mock(Client.class);
        when(client.getAbstractPlayerInteraction()).thenReturn(pi);
        when(pi.canGetFirstJob(anyInt())).thenReturn(true);
        when(pi.canHoldAll(anyList(), anyList())).thenReturn(true);
        when(pi.isQuestCompleted(anyInt())).thenAnswer(a -> done.contains(a.<Integer>getArgument(0)));
        when(pi.forceCompleteQuest(anyInt())).thenAnswer(a -> done.add(a.<Integer>getArgument(0)));
        Character chr = mock(Character.class);
        when(chr.getJob()).thenAnswer(a -> job);
        when(chr.getLevel()).thenAnswer(a -> level);
        when(chr.getRemainingSp()).thenAnswer(a -> sp);
        when(chr.getClient()).thenReturn(client);
        doAnswer(a -> {
            job = a.getArgument(0);
            return null;
        }).when(chr).changeJob(org.mockito.ArgumentMatchers.any());
        return chr;
    }

    private Character at(Job j, int lv) {
        return chr(j, lv);
    }

    @Test
    void cygnusLevelsAndChoices() {
        assertEquals(List.of(), JobAdvance.options(1000, 9));
        assertEquals(List.of(Job.DAWNWARRIOR1, Job.BLAZEWIZARD1, Job.WINDARCHER1, Job.NIGHTWALKER1, Job.THUNDERBREAKER1), JobAdvance.options(1000, 10));
        assertEquals(List.of(), JobAdvance.options(1500, 29));
        assertEquals(List.of(Job.THUNDERBREAKER2), JobAdvance.options(1500, 30));
        assertEquals(List.of(Job.BLAZEWIZARD3), JobAdvance.options(1210, 70));
        assertEquals(List.of(), JobAdvance.options(1311, 119));
        assertEquals(List.of(Job.WINDARCHER4), JobAdvance.options(1311, 120));
        assertEquals(List.of(), JobAdvance.options(1412, 120));
        assertEquals("You are already at your final job.", JobAdvance.blocker(1412));
        assertEquals("Level 30 needed for your next job advancement.", JobAdvance.blocker(1100));
    }

    @Test
    void dawnWarriorFirstJobTakesTheScriptRewards() {
        Character chr = at(Job.NOBLESSE, 10);

        assertNull(JobAdvance.advance(chr, Job.DAWNWARRIOR1));

        assertEquals(Job.DAWNWARRIOR1, job);
        verify(pi).canGetFirstJob(1);
        verify(pi).gainItem(1302077, (short) 1);
        verify(pi).gainItem(1142066, (short) 1);
        verify(chr).resetStats();
        verify(pi).forceCompleteQuest(20101);
        verify(chr, never()).gainSp(anyInt(), anyInt(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void everyKnightLineHasItsQuestAndStarterGear() {
        Object[][] lines = {{Job.BLAZEWIZARD1, 20102, 1372043, 1}, {Job.WINDARCHER1, 20103, 1452051, 1}, {Job.NIGHTWALKER1, 20104, 1472061, 1}, {Job.THUNDERBREAKER1, 20105, 1482014, 1}};
        for (Object[] l : lines) {
            Character chr = at(Job.NOBLESSE, 10);
            assertNull(JobAdvance.advance(chr, (Job) l[0]));
            verify(pi).forceCompleteQuest((Integer) l[1]);
            verify(pi).gainItem((Integer) l[2], (short) 1);
        }
        verify(pi).gainItem(2060000, (short) 2000);
        verify(pi).gainItem(2070000, (short) 800);
    }

    @Test
    void aLateKnightFirstJobGetsThreeSpAPastTen() {
        Character chr = at(Job.NOBLESSE, 13);

        assertNull(JobAdvance.advance(chr, Job.BLAZEWIZARD1));

        verify(chr).gainSp(9, 0, true);
    }

    @Test
    void secondJobTakesMedalAndExamProofAndRefusesLeftoverSp() {
        Character chr = at(Job.NIGHTWALKER1, 31);
        sp = 4;
        assertTrue(JobAdvance.advance(chr, Job.NIGHTWALKER2).contains("too much SP"));
        assertEquals(Job.NIGHTWALKER1, job);

        sp = 3;
        when(pi.haveItem(4032099, 30)).thenReturn(true);
        assertNull(JobAdvance.advance(chr, Job.NIGHTWALKER2));

        assertEquals(Job.NIGHTWALKER2, job);
        verify(pi).gainItem(1142067, (short) 1);
        verify(pi).gainItem(4032099, (short) -30);
        verify(pi).forceCompleteQuest(20204);
        verify(pi, never()).gainItem(4031012, (short) -1);
    }

    @Test
    void thirdJobChecksSpAndTakesTheMedal() {
        Character chr = at(Job.DAWNWARRIOR2, 70);
        sp = 1;
        assertTrue(JobAdvance.advance(chr, Job.DAWNWARRIOR3).contains("too much SP"));

        sp = 0;
        assertNull(JobAdvance.advance(chr, Job.DAWNWARRIOR3));

        assertEquals(Job.DAWNWARRIOR3, job);
        verify(pi).gainItem(1142068, (short) 1);
        verify(pi).forceCompleteQuest(20311);
        verify(chr, never()).removePartyQuestItem("JBQ");
    }

    @Test
    void chiefKnightStepIsTheTitleOnly() {
        Character chr = at(Job.THUNDERBREAKER3, 120);
        sp = 50;

        assertNull(JobAdvance.advance(chr, Job.THUNDERBREAKER4));

        assertEquals(Job.THUNDERBREAKER4, job);
        verify(pi).gainItem(1142069, (short) 1);
        verify(pi).forceStartQuest(20408);
        verify(pi).forceCompleteQuest(20408);
        verify(pi, never()).gainItem(2280003, (short) 1);
    }

    @Test
    void aranLevelsAndChoices() {
        assertEquals(List.of(), JobAdvance.options(2000, 9));
        assertEquals(List.of(Job.ARAN1), JobAdvance.options(2000, 10));
        assertEquals(List.of(), JobAdvance.options(2100, 29));
        assertEquals(List.of(Job.ARAN2), JobAdvance.options(2100, 30));
        assertEquals(List.of(Job.ARAN3), JobAdvance.options(2110, 70));
        assertEquals(List.of(Job.ARAN4), JobAdvance.options(2111, 120));
        assertEquals(List.of(), JobAdvance.options(2112, 200));
    }

    @Test
    void aranChainTakesMedalsBookAndQuests() {
        Character chr = at(Job.LEGEND, 10);
        assertNull(JobAdvance.advance(chr, Job.ARAN1));
        verify(pi).gainItem(1142129, (short) 1);
        verify(chr).resetStats();
        verify(pi).forceCompleteQuest(21101);
        verify(pi, never()).canGetFirstJob(anyInt());
    }

    @Test
    void aranLaterStepsAndTheMapleWarriorBook() {
        Character chr = at(Job.ARAN1, 30);
        assertNull(JobAdvance.advance(chr, Job.ARAN2));
        verify(pi).gainItem(1142130, (short) 1);
        verify(pi).forceCompleteQuest(21201);

        level = 70;
        when(pi.haveItem(4032312)).thenReturn(true);
        assertNull(JobAdvance.advance(chr, Job.ARAN3));
        verify(pi).gainItem(1142131, (short) 1);
        verify(pi).gainItem(4032312, (short) -1);
        verify(pi).forceCompleteQuest(21302);

        level = 120;
        assertNull(JobAdvance.advance(chr, Job.ARAN4));
        verify(pi).gainItem(1142132, (short) 1);
        verify(pi).gainItem(2280003, (short) 1);
        verify(pi).forceCompleteQuest(21401);
        assertEquals(Job.ARAN4, job);
    }

    @Test
    void aranGetsHisSkillsOnTheAdvanceAndNeverTwice() {
        Character chr = at(Job.LEGEND, 10);
        QuestGrants.Granted granted = new QuestGrants.Granted();
        assertNull(JobAdvance.advance(chr, Job.ARAN1, granted));
        verify(pi).teachSkill(21000000, (byte) 0, (byte) 10, -1L);
        assertEquals(1, granted.skills);

        assertTrue(QuestGrants.claim(chr).isEmpty());
        verify(pi, org.mockito.Mockito.times(1)).teachSkill(21000000, (byte) 0, (byte) 10, -1L);
    }

    @Test
    void aranSkillsAppearAtTheirQuestLevels() {
        Character chr = at(Job.ARAN1, 9);
        assertTrue(QuestGrants.claim(chr).isEmpty());
        verify(pi, never()).teachSkill(anyInt(), org.mockito.ArgumentMatchers.anyByte(), org.mockito.ArgumentMatchers.anyByte(), org.mockito.ArgumentMatchers.anyLong());

        for (level = 10; level <= 30; level++) {
            QuestGrants.Granted g = QuestGrants.claim(chr);
            assertEquals(level == 10 || level == 22 ? 1 : 0, g.skills, "level " + level);
        }
        verify(pi).teachSkill(21000000, (byte) 0, (byte) 10, -1L);
        verify(pi).teachSkill(21001003, (byte) 0, (byte) 20, -1L);

        job = Job.ARAN2;
        int[][] later = {{31, 21100000}, {37, 21100005}, {45, 21100004}, {54, 21100002}};
        for (int[] l : later) {
            level = l[0] - 1;
            assertTrue(QuestGrants.claim(chr).isEmpty(), "level " + level);
            level = l[0];
            assertEquals(1, QuestGrants.claim(chr).skills, "level " + level);
            verify(pi).teachSkill(l[1], (byte) 0, (byte) (l[1] == 21100002 ? 30 : 20), -1L);
        }

        level = 69;
        job = Job.ARAN3;
        assertTrue(QuestGrants.claim(chr).isEmpty());
        level = 70;
        assertEquals(1, QuestGrants.claim(chr).skills);
        verify(pi).teachSkill(21110002, (byte) 0, (byte) 20, -1L);
    }

    @Test
    void evanLevelsAndChoices() {
        assertEquals(List.of(), JobAdvance.options(2001, 9));
        assertEquals(List.of(Job.EVAN1), JobAdvance.options(2001, 10));
        int[] levels = {20, 30, 40, 50, 60, 80, 100, 120, 160};
        for (int i = 0; i < levels.length; i++) {
            int from = i == 0 ? 2200 : 2209 + i;
            assertEquals(List.of(), JobAdvance.options(from, levels[i] - 1), "from " + from);
            assertEquals(List.of(Job.getById(2210 + i)), JobAdvance.options(from, levels[i]), "from " + from);
        }
        assertEquals(List.of(), JobAdvance.options(2218, 200));
        assertEquals("You are already at your final job.", JobAdvance.blocker(2218));
    }

    @Test
    void evanAdvancesWalkAllTenQuestsWithNoItems() {
        Character chr = at(Job.EVAN, 160);
        for (int id = 2200; id <= 2218; id += id == 2200 ? 10 : 1) {
            assertNull(JobAdvance.advance(chr, Job.getById(id)));
            assertEquals(id, job.getId());
        }
        for (int q = 22100; q <= 22109; q++) {
            verify(pi).forceCompleteQuest(q);
        }
        verify(chr).resetStats();
        verify(pi, never()).gainItem(anyInt(), org.mockito.ArgumentMatchers.anyShort());
    }

    @Test
    void evanSpGoesToTheBookOfTheQuestsGrowthLevelByLevel() {
        Character chr = at(Job.EVAN1, 10);
        int[] perLevel = new int[31];
        int[] expected = new int[31];
        int[][] rewards = {{10, 1}, {12, 1}, {13, 2}, {14, 1}, {16, 1}, {18, 1}, {20, 1}, {21, 1}, {22, 1}, {23, 1}, {25, 1}, {26, 1}, {28, 1}, {30, 2}};
        for (int[] r : rewards) {
            expected[r[0]] = r[1];
        }
        for (level = 10; level <= 30; level++) {
            job = level < 20 ? Job.EVAN1 : level < 30 ? Job.EVAN2 : Job.EVAN3;
            perLevel[level] = QuestGrants.claim(chr).sp;
            assertEquals(expected[level], perLevel[level], "level " + level);
            assertTrue(QuestGrants.claim(chr).isEmpty(), "second claim at " + level);
        }
        verify(chr, atLeastOnce()).gainSp(1, 0, false);
    }

    @Test
    void evanSpTotalsPerBookByThirty() {
        Character chr = at(Job.EVAN3, 30);
        QuestGrants.Granted g = QuestGrants.claim(chr);
        assertEquals(16, g.sp);
        assertEquals(0, g.skills);
        verify(chr, org.mockito.Mockito.times(7)).gainSp(1, 0, false);
        verify(chr, org.mockito.Mockito.times(7)).gainSp(1, 1, false);
        verify(chr, org.mockito.Mockito.times(2)).gainSp(1, 2, false);
    }

    @Test
    void anEvanBeforeHisFirstJobAndAnExplorerClaimNothing() {
        assertTrue(QuestGrants.claim(at(Job.EVAN, 50)).isEmpty());
        assertTrue(QuestGrants.claim(at(Job.HERO, 120)).isEmpty());
        assertTrue(QuestGrants.claim(at(Job.DAWNWARRIOR2, 120)).isEmpty());
        verify(pi, never()).forceCompleteQuest(anyInt());
        assertFalse(done.contains(21703));
    }

    @Test
    void evanKeepsOnlyTheEchoAtTheTopAndAranToo() {
        Character chr = at(Job.EVAN10, 200);
        QuestGrants.claim(chr);
        verify(pi).teachSkill(20011005, (byte) 1, (byte) 1, -1L);
        chr = at(Job.ARAN4, 200);
        QuestGrants.claim(chr);
        verify(pi).teachSkill(20001005, (byte) 1, (byte) 1, -1L);
        assertNotNull(done);
    }

    @Test
    void cygnusThirdJobSkillQuestsUnlockAtOneHundredAndOneHundredTen() {
        Character chr = at(Job.NIGHTWALKER3, 99);
        assertTrue(QuestGrants.claim(chr).isEmpty());
        level = 100;
        assertEquals(1, QuestGrants.claim(chr).skills);
        verify(pi).teachSkill(14111005, (byte) 0, (byte) 20, -1L);
        level = 110;
        assertEquals(1, QuestGrants.claim(chr).skills);
        verify(pi).teachSkill(14110004, (byte) 0, (byte) 20, -1L);
        assertTrue(QuestGrants.claim(chr).isEmpty());
        assertTrue(done.contains(20604) && done.contains(20614));

        job = Job.DAWNWARRIOR2;
        level = 120;
        assertTrue(QuestGrants.claim(chr).isEmpty());
    }
}
