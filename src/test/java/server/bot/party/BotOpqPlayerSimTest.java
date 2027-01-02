package server.bot.party;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;
import java.util.Map;

/** Orbis PQ with a real player: he leads and only stands by Eak, or he is a member of a bot's party. */
@Tag("sim")
class BotOpqPlayerSimTest {
    private static final Job[] FIVE = {Job.FIGHTER, Job.ASSASSIN, Job.FP_WIZARD, Job.HUNTER, Job.CLERIC};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static BotOpqSim led(int mapId) throws Exception {
        BotOpqSim q = new BotOpqSim(mapId, true, Map.of("statusStg0", "1"), FIVE);
        q.lead.setPosition(q.s.map.getGroundBelow(server.bot.life.BotTravel.npc(q.s.self.bot, BotOpq.EAK).getPosition()));
        return q;
    }

    @Test
    void sealedRoom() throws Exception {
        try (BotOpqSim q = led(BotOpq.SEALED)) {
            q.until("player leads: sealed", 6, () -> {
                q.talks(() -> true);
                return q.holds(BotOpq.PIECE + 3);
            });
        }
    }

    @Test
    void wayUp() throws Exception {
        try (BotOpqSim q = led(BotOpq.WAY_UP)) {
            q.until("player leads: way up", 8, () -> {
                q.talks(() -> true);
                return q.holds(BotOpq.PIECE + 5);
            });
        }
    }

    @Test
    void music() throws Exception {
        try (BotOpqSim q = led(BotOpq.MUSIC)) {
            q.s.map.getReactorById(BotOpq.PLAYER).setEventState((byte) 1);
            q.until("player leads: music", 5, () -> {
                q.talks(() -> "0".equals(q.eim.getProperty("statusStg3")));
                return q.holds(BotOpq.PIECE + 2);
            });
        }
    }

    @Test
    void lounge() throws Exception {
        try (BotOpqSim q = led(BotOpq.LOUNGE)) {
            for (int r = 1; r <= 3; r++) {
                BotLpqSimTest.natives(q.s, BotOpq.LOUNGE + r);
            }
            q.until("player leads: lounge", 8, () -> BotLpqSimTest.lyingNear(q.s.map, BotOpq.LOUNGE_SHARD, q.lead.getPosition()) >= BotOpq.LOUNGE_SHARDS);
        }
    }

    @Test
    void garden() throws Exception {
        try (BotOpqSim q = led(BotOpq.GARDEN)) {
            q.natives();
            q.until("player leads: garden", 9, () -> BotLpqSimTest.lyingNear(q.s.map, BotOpq.GRASS, q.lead.getPosition()) > 0);
        }
    }

    /** A bot leads; the player stands on one platform and stays there: the bots fill up around him. */
    @Test
    void aMemberOnAPlatformCounts() throws Exception {
        try (BotOpqSim q = new BotOpqSim(BotOpq.SEALED, false, Map.of("statusStg0", "1", "statusStg4", "0", "stage4_0", "2", "stage4_1", "0", "stage4_2", "1"), FIVE)) {
            Point seat = new Point(q.s.map.getArea(0).x + 40, q.s.map.getArea(0).y);
            q.joins(q.s.map.getGroundBelow(seat));
            q.until("player member: sealed", 6, () -> q.holds(BotOpq.PIECE + 3));
        }
    }
}
