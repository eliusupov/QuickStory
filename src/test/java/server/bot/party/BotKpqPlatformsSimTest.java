package server.bot.party;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotSim;
import server.bot.move.BotNav;

import client.Character;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.maps.MapItem;
import server.maps.MapObject;

import java.awt.Point;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kerning PQ stage 1: every class walks from the spawn onto every Ligator platform. */
@Tag("sim")
class BotKpqPlatformsSimTest {
    private static final int STAGE1 = 103000800;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @org.junit.jupiter.api.BeforeEach
    void freshRoutes() {
        server.bot.move.BotRouteLearn.reset();
    }

    /** Every class walks from the stage spawn onto every platform with a Ligator spawn. */
    @Test
    void everyClassReachesEveryLigatorPlatform() throws Exception {
        Point spawn;
        try (BotSim probe = new BotSim(STAGE1, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        List<String> fails = new java.util.ArrayList<>();
        for (Job job : new Job[]{Job.WARRIOR, Job.MAGICIAN, Job.BOWMAN, Job.THIEF, Job.PIRATE}) for (String tick : new String[]{"16", "60", "16-216"}) {
            try (BotSim s = new BotSim(false, STAGE1, spawn, spawn, job, 23)) {
                java.util.Random rnd = new java.util.Random(job.getId());
                s.steps = tick.equals("16-216") ? () -> 16 + rnd.nextInt(201) : () -> Integer.parseInt(tick); // the live server's ticks come 18-600 ms apart
                BotNav nav = BotNav.of(s.map);
                java.util.TreeSet<Integer> plats = new java.util.TreeSet<>();
                for (int[] n : s.natives) {
                    plats.add(nav.platformAt(new Point(n[1], n[2])));
                }
                s.run(3000, () -> false); // he lands from the portal
                int start = s.platform();
                for (int p : plats) {
                    if (p != start && !nav.bfs(start).containsKey(p)) {
                        fails.add(job + " tick " + tick + " no route from " + start + " to " + nav.plats.get(p));
                        continue;
                    }
                    s.self.farmSpot = nav.plats.get(p).centre();
                    if (!s.run(60_000, () -> s.platform() == p)) {
                        fails.add(job + " tick " + tick + " walked but never reached " + nav.plats.get(p) + ", at " + s.bot.getPosition() + " climbing " + s.self.body.phys.climbing() + " ground " + s.self.body.phys.onGround() + " mode " + s.self.mode() + " plan " + s.self.move.route.plan);
                    }
                }
            }
        }
        assertTrue(fails.isEmpty(), String.join("\n", fails));
    }
}
