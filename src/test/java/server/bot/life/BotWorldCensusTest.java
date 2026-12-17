package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.JobFamily;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotWorldCensusTest {
    @Test
    void theMinuteLineCountsOnlineAndRosterPerFamily() {
        int[] online = new int[JobFamily.Family.values().length], roster = new int[online.length];
        for (int job : new int[]{0, 100, 1000, 1111, 1511, 2000, 2112, 2001, 2218}) {
            roster[JobFamily.of(job).ordinal()]++;
        }
        online[JobFamily.of(1311).ordinal()] = 5;
        assertEquals("bots online/roster: explorer 0/2 cygnus 5/3 aran 0/2 evan 0/2", BotWorld.census(online, roster));
    }
}
