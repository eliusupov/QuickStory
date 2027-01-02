package server.bot.party;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.util.Map;

/** Orbis PQ from the clouds to the lobby: a bot leads five others through every room in one go, inside the event's 45 minutes. */
@Tag("sim")
class BotOpqRunSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void theWholeTower() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.CLOUDS, false, Map.of(), BotOpqSim.SIX)) {
            q.s.stepMs = 96; // no real player in the tower: the live beat there (BotRoster.SLOW_BEATS)
            for (int m : new int[]{BotOpq.WALKWAY, BotOpq.STORAGE, BotOpq.LOUNGE + 1, BotOpq.LOUNGE + 2, BotOpq.LOUNGE + 3, BotOpq.GARDEN}) {
                BotLpqSimTest.natives(q.s, m);
            }
            q.s.mapOf(BotOpq.MUSIC).getReactorById(BotOpq.PLAYER).setEventState((byte) 3);
            q.until("whole run", 27, () -> BotLpqSimTest.allOn(q.bots, BotOpq.TOWN));
        }
    }
}
