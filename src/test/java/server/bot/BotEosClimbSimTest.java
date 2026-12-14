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
                    boolean ok = s.run(120_000, () -> s.bot.getMapId() == f[3]);
                    if (!ok) {
                        bad.append(f[0]).append(' ').append(job).append(" at ").append(s.bot.getPosition()).append("; ");
                    }
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    @Test
    void passesAFloorWithItsMobs() throws Exception {
        try (BotSim s = new BotSim(true, 221023700, new Point(224, 1750), new Point(0, 0), Job.FIGHTER, 50)) {
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
            s.live(7);
            for (int[] m : s.natives) {
                s.mob(m[0], m[1], m[2]);
            }
            s.self.leader = null;
            s.bot.setMapTransitionComplete();
            BotTravelMap.route(221023700, 221023800, false);
            s.self.travel.to(221023800);
            boolean ok = s.run(180_000, () -> s.bot.getMapId() == 221023800);
                        assertTrue(ok);
        }
    }

    @Test
    /** Six pass together: none stops for the Trixter hanging 154 px over the floor, which no swing from the floor reaches. */
    void sixPassTogether() throws Exception {
        try (BotSim s = new BotSim(true, 221023700, new Point(224, 1750), new Point(0, 0), Job.FIGHTER, 38)) {
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
            s.live(11);
            for (int[] m : s.natives) {
                s.mob(m[0], m[1], m[2]);
            }
            java.util.List<Bot> all = new java.util.ArrayList<>(java.util.List.of(s.self));
            Job[] jobs = {Job.ASSASSIN, Job.HUNTER, Job.FP_WIZARD, Job.PAGE, Job.CLERIC};
            for (int i = 0; i < jobs.length; i++) {
                all.add(s.addBot(990_100 + i, "eos" + i, new Point(224 - 30 * i, 1750), jobs[i], 36 + i));
            }
            BotTravelMap.route(221023700, 221023800, false);
            for (Bot b : all) {
                b.leader = null;
                b.bot.setMapTransitionComplete();
                b.travel.to(221023800);
            }
            long t0 = BotClock.now();
            java.util.Map<String, Long> at = new java.util.TreeMap<>();
            s.run(300_000, () -> {
                for (Bot b : all) {
                    if (b.bot.getMapId() == 221023800) at.putIfAbsent(b.bot.getName(), BotClock.now() - t0);
                }
                return at.size() == all.size();
            });
            for (Bot b : all) {
                assertTrue(at.containsKey(b.bot.getName()), b.bot.getName() + " never got up, at " + b.bot.getPosition());
                assertTrue(b.target.ignored.isEmpty(), b.bot.getName() + " chased a mob he could not hit (the hanging Trixter)");
            }
        }
    }
}
