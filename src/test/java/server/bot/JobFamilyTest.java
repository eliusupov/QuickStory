package server.bot;

import client.Job;
import org.junit.jupiter.api.Test;
import server.bot.JobFamily.Family;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobFamilyTest {
    @Test
    void everyJobHasOneFamilyAndTheBeginnerStagesAreExactlyFour() {
        for (Job j : Job.values()) {
            int id = j.getId();
            Family f = JobFamily.of(id);
            Family want = id / 1000 == 1 ? Family.CYGNUS : id == 2000 || id / 100 == 21 ? Family.ARAN : id == 2001 || id / 100 == 22 ? Family.EVAN : Family.EXPLORER;
            assertEquals(want, f, j.name());
            assertEquals(id == 0 || id == 1000 || id == 2000 || id == 2001, JobFamily.beginner(id), j.name());
        }
    }

    @Test
    void explorerJobsKeepTheirOldArithmetic() {
        for (Job j : Job.values()) {
            int id = j.getId();
            if (id >= 100 && id < 600) {
                assertEquals(id / 100, JobFamily.branch(id));
                assertEquals(id / 100, JobFamily.line(id));
                assertEquals(1 << (id / 100 - 1), JobFamily.reqBit(id));
                assertEquals(id, JobFamily.asExplorer(id));
                assertEquals(j.name(), JobFamily.display(j));
            }
        }
        assertEquals(0, JobFamily.reqBit(0));
        assertEquals(Job.BEGINNER.name(), JobFamily.display(Job.BEGINNER));
    }

    @Test
    void newFamiliesShareTheBranchBitAndHaveTheirOwnLine() {
        assertEquals(1, JobFamily.branch(1111));
        assertEquals(4, JobFamily.branch(1412));
        assertEquals(5, JobFamily.branch(1510));
        assertEquals(1, JobFamily.branch(2112), "Aran is a warrior");
        assertEquals(2, JobFamily.branch(2218), "Evan is a magician");
        assertEquals(8, JobFamily.reqBit(1400), "Night Walker wears thief gear");
        assertEquals(2, JobFamily.reqBit(2210));
        assertEquals(0, JobFamily.reqBit(1000) | JobFamily.reqBit(2000) | JobFamily.reqBit(2001));
        assertEquals(14, JobFamily.line(1412));
        assertEquals(21, JobFamily.line(2111));
        assertEquals(22, JobFamily.line(2217));
        assertEquals(0, JobFamily.line(2001));
        assertEquals(300, JobFamily.asExplorer(1311));
        assertEquals(200, JobFamily.asExplorer(2216));
        assertEquals(0, JobFamily.asExplorer(1000));
    }

    @Test
    void displayNamesReadLikeAPlayerWouldSayThem() {
        assertEquals("Dawn Warrior", JobFamily.display(Job.DAWNWARRIOR3));
        assertEquals("Blaze Wizard", JobFamily.display(Job.BLAZEWIZARD1));
        assertEquals("Wind Archer", JobFamily.display(Job.WINDARCHER2));
        assertEquals("Night Walker", JobFamily.display(Job.NIGHTWALKER3));
        assertEquals("Thunder Breaker", JobFamily.display(Job.THUNDERBREAKER2));
        assertEquals("Aran", JobFamily.display(Job.ARAN4));
        assertEquals("Evan", JobFamily.display(Job.EVAN10));
        assertEquals("NOBLESSE", JobFamily.display(Job.NOBLESSE));
        assertFalse(JobFamily.display(Job.EVAN).isEmpty());
        assertTrue(JobFamily.display(Job.FP_MAGE).equals("FP_MAGE"));
    }
}
