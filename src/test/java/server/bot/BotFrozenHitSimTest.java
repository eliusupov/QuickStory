package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.move.BotNav;
import server.life.Monster;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sim")
class BotFrozenHitSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    /** A mob he had given up on (no progress for 5 s) that now stands on him and hits him is fought back, not waited out. */
    @Test
    void hitByAnIgnoredMobHeFightsBack() throws Exception {
        try (BotSim s = new BotSim(true, 100030000, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 1)) {
            s.self.leader = null;
            s.self.solo.off = true;
            BotNav.Plat pl = BotNav.of(s.map).plats.get(172);
            Point at = BotEval.stand(s, pl, pl.cx());
            s.bot.setPosition(at);
            s.kit(s.bot, 50, 50, 300, 0);
            s.bot.updateMaxHpMaxMp(50, 50);
            s.bot.updateHpMp(50, 50);
            Monster m = s.mob(1210100, at.x, at.y);
            assertTrue(s.run(30_000, () -> s.self.stats.taken > 0), "it hits him");
            int before = s.attacksOf(s.bot).size();
            s.self.target.ignored.put(m.getObjectId(), BotClock.now() + 30_000);
            s.run(4_000, () -> false);
            assertTrue(s.attacksOf(s.bot).size() - before >= 2, "he goes on fighting what hits him; mode " + s.self.mode());
        }
    }
}
