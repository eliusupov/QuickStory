package server.bot.party;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.util.Map;

/** Orbis PQ: the clouds and the centre tower, led by a bot and by a real player. */
@Tag("sim")
class BotOpqSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void theCloudsToALedPartysLight() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.CLOUDS, false, Map.of(), BotOpqSim.SIX)) {
            q.until("clouds", 5, () -> BotLpqSimTest.allOn(q.bots, BotOpq.CENTRE));
        }
    }

    /** A real leader: the clouds come to his feet, and he alone takes them to the light. */
    @Test
    void theCloudsComeToAPlayerWhoLeads() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.CLOUDS, true, Map.of(), Job.FIGHTER, Job.ASSASSIN, Job.FP_WIZARD, Job.HUNTER, Job.CLERIC)) {
            q.until("clouds for a player", 5, () -> BotLpqSimTest.lyingNear(q.s.map, BotOpq.CLOUD, q.lead.getPosition()) >= BotOpq.CLOUDS_NEEDED);
        }
    }

    /** Every piece on the scar that takes it, then Eak's way to the garden. */
    @Test
    void thePiecesGoOnTheStatue() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.CENTRE, false, Map.of("statusStg0", "1"), BotOpqSim.SIX)) {
            for (int i = 0; i < BotOpq.PIECES; i++) {
                BotOpqSim.give(q.bots.get(i).bot, BotOpq.PIECE + i, 1);
            }
            q.until("statue", 4, () -> BotLpqSimTest.allOn(q.bots, BotOpq.GARDEN));
        }
    }
}
