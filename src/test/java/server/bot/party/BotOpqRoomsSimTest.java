package server.bot.party;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.util.Map;

/** Orbis PQ: the walkway, the storage and the sealed room. */
@Tag("sim")
class BotOpqRoomsSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void theWalkwaysThirtyPieces() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.WALKWAY, false, Map.of("statusStg0", "1"), BotOpqSim.SIX)) {
            q.natives();
            q.until("walkway", 8, () -> q.holds(BotOpq.PIECE) && BotLpqSimTest.allOn(q.bots, BotOpq.CENTRE));
        }
    }

    @Test
    void theStoragesCellionsOneAfterTheOther() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.STORAGE, false, Map.of("statusStg0", "1"), BotOpqSim.SIX)) {
            q.natives();
            q.until("storage", 8, () -> q.holds(BotOpq.PIECE + 1) && BotLpqSimTest.allOn(q.bots, BotOpq.CENTRE));
        }
    }

    @Test
    void theSealedRoomsPlatforms() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.SEALED, false, Map.of("statusStg0", "1"), BotOpqSim.SIX)) {
            q.until("sealed", 8, () -> q.holds(BotOpq.PIECE + 3) && BotLpqSimTest.allOn(q.bots, BotOpq.CENTRE));
        }
    }
}
