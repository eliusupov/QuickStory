package server.bot.party;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.util.Map;

/** Orbis PQ: the garden, Minerva freed, the prize and the way home. */
@Tag("sim")
class BotOpqGardenSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void theGardenThePrizeAndHome() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.GARDEN, false, Map.of("statusStg0", "1"), BotOpqSim.SIX)) {
            for (int i = 1; i <= BotOpq.PIECES; i++) {
                q.eim.setProperty("statusStg" + i, "1");
                BotOpq.scar(q.s.mapOf(BotOpq.CENTRE), BotOpq.PIECE + i - 1).forceHitReactor((byte) 1);
            }
            q.natives();
            q.until("garden", 8, () -> BotLpqSimTest.allOn(q.bots, BotOpq.TOWN));
        }
    }
}
