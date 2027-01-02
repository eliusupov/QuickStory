package server.bot.move;

import client.Job;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.physics.BotPhysics;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotHopSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    /** The owner's own hop from Ludi PQ's box h005, logs/client-truth.log 1797286126620 and ..7130: {type, x, y, vy, fh, stance, ms}, up to the landing. */
    private static final int[][] RECORDED = {{4, -58, -723, 0, 375, 4, 0}, {0, -58, -723, 0, 375, 4, 30}, {3, 61, -925, 0, 0, 4, 0}, {0, 61, -916, 180, 0, 6, 90}};

    @Test
    void aBoxPortalIsTheClientsHopAndNoMapChange() throws Exception {
        int stage = 922010600;
        try (BotSim s = new BotSim(true, stage, new Point(-58, -723), new Point(-58, -723), Job.CLERIC, 38)) {
            long now = BotClock.now();
            BotBody body = new BotBody(BotPhysics.forMap(s.map), -58, -723, now);
            body.sendGapMs = Integer.MAX_VALUE; // keep the fragments to read them
            s.self.body = body;
            int seen = s.ownerClient.got.size();
            for (int i = 0; i < 10; i++) {
                if (i == 3) {
                    s.self.move.enter(s.map.getPortal("h005"));
                }
                body.advance(now += BotPhysics.TICK_MS, 0);
            }

            assertEquals(new Point(61, -913), new Point(body.phys.xi(), body.phys.yi()));
            List<int[]> f = body.recorded();
            int from = 0;
            while (f.get(from)[0] != 4) {
                from++;
            }
            for (int i = 0; i < RECORDED.length; i++) {
                int[] r = RECORDED[i], g = f.get(from + i);
                String at = "fragment " + i + " " + java.util.Arrays.toString(g);
                assertEquals(r[0], g[0], at);
                assertEquals(r[1], g[1], 1, at);
                assertEquals(r[2], g[2], 1, at);
                assertEquals(r[3], g[4], at);
                assertEquals(r[4], g[5], at);
                assertEquals(r[5], g[6] & ~1, at);
                assertEquals(r[6], g[7], 1, at);
            }
            assertTrue(s.ownerClient.got.subList(seen, s.ownerClient.got.size()).stream().map(BotSim::opcode)
                    .noneMatch(o -> o == SendOpcode.REMOVE_PLAYER_FROM_MAP.getValue() || o == SendOpcode.SPAWN_PLAYER.getValue()), "the viewers saw him leave the map");
        }
    }
}
