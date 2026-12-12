package server.bot.life;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotSim;

import java.awt.Point;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot hunting, looting and trading blows is never moved or posed by the fight systems while a viewer still draws his chair. */
@Tag("sim")
class BotChairHuntSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aHuntNeverMovesABotThatTheViewerDrawsSitting() throws Exception {
        try (BotSim s = new BotSim(true, 104040000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40).live(7)) {
            int n = 0;
            for (int[] m : s.natives) {
                if (n++ < 24) {
                    s.mob(m[0], m[1], m[2]);
                }
            }
            hunt(s);
        }
    }

    @Test
    void aSwimHuntNeverMovesABotThatTheViewerDrawsSitting() throws Exception {
        Point at = new Point(-169, 630);
        try (BotSim s = new BotSim(false, 230020000, at, at, Job.FIGHTER, 40).live(3)) {
            for (int i = 0; i < 600 && server.bot.move.BotSwim.of(s.map) == null; i++) {
                Thread.sleep(100);
            }
            for (Point p : new Point[]{new Point(-1412, 490), new Point(-1158, 362), new Point(-813, 381), new Point(-513, 523), new Point(-158, 574)}) {
                s.mob(3230104, p.x, p.y);
            }
            hunt(s);
        }
    }

    private static void hunt(BotSim s) throws Exception {
        BotSim.setField(s.bot, "awayFromWorld", new AtomicBoolean(false));
        BotChairViewerSimTest.relaxer(s.bot);
        Bot b = s.self;
        b.leader = null;
        BotChairViewerSimTest.Viewer v = new BotChairViewerSimTest.Viewer(s);
        Random r = new Random(5);
        int sits = 0;
        for (long t = 0; t < 4 * 60_000; t += BotSim.STEP_MS) {
            s.run(BotSim.STEP_MS, () -> false);
            if (r.nextInt(250) == 0 && b.bot.getChair() < 0) {
                BotChair.sit(b.bot);
            }
            v.drain();
            v.sync(b.bot);
            if (b.bot.getChair() >= 1000000 && v.chair.getOrDefault(b.bot.getId(), 0) != 0) {
                sits++;
            }
        }
        assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        assertTrue(sits > 20, "seated bot-steps " + sits);
        assertTrue(v.bad.isEmpty(), v.bad.size() + " bad: " + v.bad.subList(0, Math.min(16, v.bad.size())));
    }
}
