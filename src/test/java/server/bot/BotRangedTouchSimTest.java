package server.bot;

import client.Job;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.move.BotNav;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A shooter beside a mob on a narrow platform: the brace (walk to the middle) and the step back must not cancel each other, as the live bots that took hits for 20 minutes and never shot. */
@Tag("sim")
class BotRangedTouchSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void archerOnANarrowPlatformKeepsShootingTheMobBesideHim() throws Exception {
        try (BotSim s = new BotSim(true, 104040002, new Point(0, 0), new Point(0, 0), Job.HUNTER, 30)) {
            s.self.leader = null;
            s.self.solo.off = true;
            BotNav nav = BotNav.of(s.map);
            BotNav.Plat pl = nav.plats.get(nav.platformAt(new Point(-80, -506)));
            s.bot.setPosition(BotEval.stand(s, pl, -100));
            s.mob(1210102, -60, pl.y());
            int shots = 0;
            for (int i = 0; i < 6; i++) {
                s.run(5_000, () -> false);
            }
            synchronized (s.ownerClient) {
                for (byte[] p : s.ownerClient.got) {
                    if (BotSim.opcode(p) == SendOpcode.RANGED_ATTACK.getValue()) {
                        shots++;
                    }
                }
            }
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(shots >= 10, "BUG: the step back and the brace pulled him back and forth, " + shots + " shots in 30 s");
        }
    }
}
