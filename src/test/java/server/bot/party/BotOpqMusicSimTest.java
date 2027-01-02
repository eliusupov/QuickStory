package server.bot.party;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.util.Map;

/** Orbis PQ: the music hall, each day its own record on its own ledge. */
@Tag("sim")
class BotOpqMusicSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private void day(int day) throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.MUSIC, false, Map.of("statusStg0", "1"), BotOpqSim.SIX)) {
            q.s.map.getReactorById(BotOpq.PLAYER).setEventState((byte) day);
            q.until("music day " + day, 2, () -> q.holds(BotOpq.PIECE + 2) && BotLpqSimTest.allOn(q.bots, BotOpq.CENTRE));
        }
    }

    @Test
    void sunday() throws Exception {
        day(0);
    }

    @Test
    void monday() throws Exception {
        day(1);
    }

    @Test
    void tuesday() throws Exception {
        day(2);
    }

    @Test
    void wednesday() throws Exception {
        day(3);
    }

    @Test
    void thursday() throws Exception {
        day(4);
    }

    @Test
    void friday() throws Exception {
        day(5);
    }

    @Test
    void saturday() throws Exception {
        day(6);
    }
}
