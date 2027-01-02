package server.bot.move;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.BotMaps;
import server.bot.party.BotKpqPuzzle;
import server.bot.physics.BotPhysics;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ludi PQ stage 8's stacked number boxes (39 px a row): from any box to any other a bot hops, at any speed and jump, and never goes round by the ladder. */
class BotBoxJumpTest {
    private static final int MAP = 922010800, LIMIT_MS = 12_000;
    private static final int[][] SPOTS = {{-216, -223}, {-150, -223}, {-216, -184}, {-150, -184}, {-83, -184}, {-216, -145}, {-150, -145}, {-83, -145}, {-12, -145}, {-100, -106}};
    private static final int[][] STATS = {{100, 100}, {110, 100}, {100, 102}, {107, 105}, {120, 100}, {120, 110}, {140, 100}, {100, 123}, {140, 120}, {140, 123}};

    @BeforeEach
    void noDatabase() {
        BotRouteLearn.reset();
        server.bot.BotClock.useManual(1_000_000);
    }

    @AfterEach
    void realClock() {
        BotRouteLearn.reset();
        server.bot.BotClock.useSystem();
    }

    @Test
    void anyBoxFromAnyBoxAtAnySpeedAndJump() {
        MapleMap map = BotMaps.real(MAP);
        BotNav nav = BotNav.of(map);
        List<String> bad = new ArrayList<>();
        for (int[] st : STATS) {
            for (int a = 0; a < SPOTS.length; a++) {
                for (int z = 0; z < SPOTS.length; z++) {
                    if (a == z) {
                        continue;
                    }
                    for (int seed = 0; seed < 3; seed++) {
                        String r = run(map, nav, st, SPOTS[a], SPOTS[z], seed);
                        if (r != null) {
                            bad.add(st[0] + "/" + st[1] + " " + a + "->" + z + " " + r);
                        }
                    }
                }
            }
        }
        assertTrue(bad.isEmpty(), bad.size() + " bad: " + bad.subList(0, Math.min(25, bad.size())));
    }

    private static String run(MapleMap map, BotNav nav, int[] st, int[] from, int[] to, int seed) {
        BotBody b = new BotBody(BotPhysics.forMap(map), from[0], from[1], 0);
        b.phys.setStats(st[0], st[1]);
        StringBuilder hops = new StringBuilder();
        BotRoute r = new BotRoute((k, m) -> hops.append(m).append("; "));
        r.who = BotPath.Profile.of(1000 + seed, 30 + 20 * seed);
        Point spot = new Point(to[0], to[1]);
        int still = 0;
        long t = 0;
        while (t < LIMIT_MS && still < 6) {
            t += 50;
            server.bot.BotClock.advance(50);
            Point at = new Point(b.phys.xi(), b.phys.yi());
            b.advance(t, Math.max(0, BotKpqPuzzle.step(nav, b, r, at, spot, false)));
            still = b.phys.onGround() && Math.abs(b.phys.xi() - spot.x) <= 20 && Math.abs(b.phys.yi() - spot.y) <= 2 ? still + 1 : 0;
        }
        boolean ladder = hops.indexOf("LADDER") >= 0, late = still < 6;
        return ladder || late ? (late ? "LATE " : "") + t + " ms: " + hops : null;
    }
}
