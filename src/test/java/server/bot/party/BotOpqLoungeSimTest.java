package server.bot.party;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.util.Map;

/** Orbis PQ: the lounge and its four side rooms. */
@Tag("sim")
class BotOpqLoungeSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void theLoungesFortyPieces() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.LOUNGE, false, Map.of("statusStg0", "1"), BotOpqSim.SIX)) {
            for (int r = 1; r <= 3; r++) {
                BotLpqSimTest.natives(q.s, BotOpq.LOUNGE + r);
            }
            q.until("lounge", 10, () -> q.holds(BotOpq.PIECE + 4) && BotLpqSimTest.allOn(q.bots, BotOpq.CENTRE));
        }
    }
}
