package server.bot.party;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.util.Map;

/** Orbis PQ: on the way up, sixteen rows of portals and five levers. */
@Tag("sim")
class BotOpqClimbSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void thePortalsAndTheLevers() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.WAY_UP, false, Map.of("statusStg0", "1"), BotOpqSim.SIX)) {
            q.until("way up", 12, () -> q.holds(BotOpq.PIECE + 5) && BotLpqSimTest.allOn(q.bots, BotOpq.CENTRE));
        }
    }
}
