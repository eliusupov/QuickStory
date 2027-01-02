package server.bot.life;

import client.Character;
import client.Job;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Owner: a bot on the move who comes onto a real player's screen stops for 2 seconds, then goes on. */
@Tag("sim")
class BotNoticeSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void clear() {
        BotNotice.players = List.of();
    }

    @Test
    void heStopsTwoSecondsOnAPlayersScreenAndGoesOn() throws Exception {
        try (BotSim s = new BotSim(true, 104040000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 30)) {
            s.self.lead(null);
            server.bot.move.BotNav nav = server.bot.move.BotNav.of(s.map);
            server.bot.move.BotNav.Plat floor = nav.plats.values().stream().max(java.util.Comparator.comparingInt(p -> p.x2() - p.x1())).orElseThrow();
            Point from = nav.groundNear(floor.x1() + 40, floor.y(), 200), to = nav.groundNear(floor.x2() - 40, floor.y(), 200);
            assertTrue(to.x - from.x > 1000, "a long floor: " + floor);
            s.bot.setPosition(from);
            Character p = s.player(9, new Point(from.x + 700, from.y));
            BotNotice.players = List.of(p);
            long[] stood = {0, 0}; // longest stand, this one's start
            int[] lastX = {from.x}, stands = {0}, stopX = {0};
            s.run(20_000, () -> {
                int x = s.bot.getPosition().x;
                long now = BotClock.now();
                if (s.self.mode().startsWith("stops")) {
                    stands[0] += stood[1] == 0 ? 1 : 0;
                    stood[1] = stood[1] == 0 ? now : stood[1];
                    stood[0] = Math.max(stood[0], now - stood[1]);
                    stopX[0] = x;
                } else {
                    stood[1] = 0;
                    s.self.travel.cancel();
                }
                lastX[0] = Math.max(lastX[0], x);
                return stands[0] > 0 && stood[1] == 0 && Math.abs(x - stopX[0]) > 300; // well on his way, still within a screen of him: a walk off and back is another meeting
            });
            System.out.println("##NOTICE stands " + stands[0] + " " + stood[0] + " ms at " + stopX[0] + " player " + p.getPosition() + " went to " + lastX[0] + " " + s.self.notes());
            assertEquals(1, stands[0], "once per meeting");
            assertTrue(Math.abs(s.bot.getPosition().x - stopX[0]) > 300, "he goes on");
            assertTrue(stood[0] >= 1900 && stood[0] <= 2100, "2 s: " + stood[0]);
            assertTrue(Math.abs(stopX[0] - p.getPosition().x) <= 410, "on the player's screen");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
