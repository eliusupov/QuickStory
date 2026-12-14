package server.bot;

import client.Job;
import server.bot.life.BotTravelMap;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Eos Tower: from the bottom of a floor (under00) up the ladders to top00 and the next floor. */
@Tag("sim")
class BotEosClimbSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void climbsFloorsUp() throws Exception {
        int[][] floors = {{221020000, 204, 1799, 221020100}, {221023700, 224, 1750, 221023800}, {221023100, 0, 0, 221023200}};
        StringBuilder bad = new StringBuilder();
        for (int[] f : floors) {
            for (Job job : new Job[]{Job.FIGHTER, Job.FP_WIZARD}) {
                try (BotSim s = new BotSim(true, f[0], new Point(f[1], f[2]), new Point(0, 0), job, 50)) {
                    Server srv = Server.getInstance();
                    net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
                    org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
                    if (f[2] == 0) {
                        s.warp(s.bot, s.mapOf(f[0]), s.mapOf(f[0]).getPortal("under00").getPosition());
                    }
                    s.self.leader = null;
                    s.bot.setMapTransitionComplete();
                    BotTravelMap.route(f[0], f[3], false);
                    s.self.travel.to(f[3]);
                    long t0 = BotClock.now();
                    boolean ok = s.run(120_000, () -> s.bot.getMapId() == f[3]);
                    System.out.println("EOS " + f[0] + " " + job + " ok=" + ok + " ms=" + (BotClock.now() - t0) + " at " + s.bot.getMapId() + " " + s.bot.getPosition());
                    if (!ok) {
                        bad.append(f[0]).append(' ').append(job).append(" at ").append(s.bot.getPosition()).append("; ");
                    }
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }
}
