package server.bot.move;

import org.junit.jupiter.api.Test;
import server.bot.BotMaps;
import server.bot.physics.BotPhysics;
import server.maps.Foothold;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A lower floor he reaches by walking off the end is a fall, never a jump (Henesys Hunting Ground 1: floor 105 over 102, a cliff wall at the end). */
class BotWalkOffTest {
    private static final int MAP = 100020000, UPPER = 105, LOWER = 102;

    @Test
    void walkingOffTheLedgeIsTheOnlyWayDownAndPressesNoJump() {
        MapleMap map = BotMaps.real(MAP);
        BotNav nav = BotNav.of(map);
        List<BotNav.Edge> down = nav.graph.get(UPPER).stream().filter(e -> e.to() == LOWER).toList();
        assertFalse(down.isEmpty());
        assertTrue(down.stream().allMatch(e -> e.kind() == BotNav.Kind.DROP), down.toString());
        for (int id = 1; id <= 5; id++) {
            assertEquals(BotNav.Kind.DROP, BotPath.route(nav, BotPath.Profile.of(id, 50), UPPER, LOWER, 500, java.util.Set.of()).get(0).kind());
        }

        BotNav.Edge e = down.get(0);
        BotNav.Plat from = nav.plats.get(UPPER);
        Foothold fh = map.getFootholds().findBelow(new Point(500, from.y() - 30));
        BotBody body = new BotBody(BotPhysics.forMap(map), 500, BotNav.footingY(fh, 500), 0);
        for (long t = 50; t <= 8000; t += 50) {
            int keys = body.keys(e, from, null);
            assertEquals(0, keys & BotPhysics.JUMP, "jump pressed at " + body.phys.xi() + "," + body.phys.yi());
            body.advance(t, keys);
            if (body.phys.onGround() && nav.platformOf(body.phys, new Point(body.phys.xi(), body.phys.yi())) == LOWER) {
                return;
            }
        }
        throw new AssertionError("never landed on " + LOWER + " at " + body.phys.xi() + "," + body.phys.yi());
    }
}
