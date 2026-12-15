package server.bot.party;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ludi PQ stage 1: up the ropes from the floor, as the Ratz above make him go. */
@Tag("sim")
class BotLpqRopeSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    static final Job[] JOBS = {Job.HUNTER, Job.FIGHTER, Job.FP_WIZARD, Job.ASSASSIN, Job.CLERIC, Job.BANDIT, Job.SPEARMAN, Job.CROSSBOWMAN, Job.BOWMAN, Job.THIEF, Job.MAGICIAN, Job.WARRIOR};

    /** Each job from each leg's start to its end platform on `map`, holding the spot as a farm spot. */
    static String legs(int map, int[][] legs) throws Exception {
        StringBuilder bad = new StringBuilder();
        for (Job job : JOBS) {
            for (int[] leg : legs) {
                try (BotSim s = new BotSim(true, map, new Point(leg[0], leg[1]), new Point(leg[0], leg[1]), job, job.getId() % 100 == 0 ? 20 : 40)) {
                    s.self.lead(null);
                    Point to = new Point(leg[2], leg[3]);
                    s.self.farmSpot = to; // he holds this spot: from elsewhere he goes back to it
                    server.bot.move.BotNav nav = server.bot.move.BotNav.of(s.map);
                    int goal = nav.platformAt(to);
                    boolean ok = goal >= 0 && s.run(60_000, () -> s.self.body.phys.onGround() && nav.platformAt(s.bot.getPosition()) == goal);
                    if (!ok) {
                        bad.append(job).append(' ').append(java.util.Arrays.toString(leg)).append(" ended at ").append(s.bot.getPosition()).append(" noWay ").append(s.self.move.noWay).append("; ");
                    }
                }
            }
        }
        return bad.toString();
    }

    @Test
    void climbsStageOnesRopes() throws Exception {
        String bad = legs(BotLpq.FIRST, new int[][]{{0, 130, 0, -180}, {0, -180, 150, -450}, {0, 130, 150, -450}, {-150, -1147, -50, -1399}, {-60, -1147, -50, -1399}, {130, -572, 150, -713}, {150, -713, 240, -968}, {60, -713, 240, -968}, {100, -450, 240, -968}});
        assertTrue(bad.isEmpty(), bad);
    }

    /** Henesys PQ's ropes beside the floors' ends. */
    @Test
    void climbsHenesysPqRopes() throws Exception {
        String bad = legs(910010000, new int[][]{{-700, -207, -650, -562}, {-700, -207, -540, -447}, {-200, -87, 300, -393}, {0, 273, 0, -207}, {0, -207, 4, -690}, {-700, -207, 4, -690}, {300, -87, 4, -690}, {-600, 213, 4, -690}});
        assertTrue(bad.isEmpty(), bad);
    }

    /** Eos Tower 101st floor (the Ludi PQ lobby): from the doors up to the sign. */
    @Test
    void climbsToTheLudiPqSign() throws Exception {
        String bad = legs(221024500, new int[][]{{-206, 2001, 189, 1670}, {173, 2005, 189, 1670}, {-206, 2001, 41, 1714}, {-206, 2001, 89, 1792}, {200, 1670, 41, 1833}, {-150, 1787, 89, 1754}, {-206, 2001, -51, 1913}});
        assertTrue(bad.isEmpty(), bad);
    }
}
