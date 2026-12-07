package server.bot;

import client.Character;
import net.server.Server;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTravelTest {
    private static final int MUSHROOM_TOWN = 10000, SNAIL_FIELD = 50000, SOUTHPERRY = 2000000;

    @Tag("sim") // first call parses ~300 maps (~40 s)
    @Test
    void picksTheTrainingMapFromMobLevelsAndFindsTheRoute() {
        assertEquals(SNAIL_FIELD, BotTravel.trainingMap(MUSHROOM_TOWN, 1, 0));
        assertEquals(List.of(BotTravel.Kind.GOTO, BotTravel.Kind.PORTAL), kinds(BotTravel.route(MUSHROOM_TOWN, SNAIL_FIELD, false))); // 4 portal legs: @goto amherst, walk west
        assertEquals(List.of(20000, 30000, 40000), BotTravel.route(MUSHROOM_TOWN, 40000, false).stream().map(BotTravel.Link::to).toList()); // 3 legs: walked
        assertTrue(BotTravel.node(40000).mobs().size() > 0 && BotTravel.node(MUSHROOM_TOWN).mobs().isEmpty());
        int victoria = BotTravel.trainingMap(MUSHROOM_TOWN, 8, 0); // leaves the island by @goto
        assertTrue(victoria >= 100000000);
        assertEquals(BotTravel.Kind.GOTO, BotTravel.route(MUSHROOM_TOWN, victoria, false).get(0).kind());
    }

    @Test
    void shanksIsAnEdgeFromSouthperryOnlyWhenHeCanPay() {
        assertEquals(List.of(new BotTravel.Link(BotTravel.SHANKS.dest(), BotTravel.Kind.BOAT, null)), BotTravel.reach(SOUTHPERRY, true, false).get(BotTravel.SHANKS.dest()));
        assertNull(BotTravel.reach(SOUTHPERRY, false, false).get(BotTravel.SHANKS.dest()));
        assertFalse(BotTravel.boat(6, 5000));
        assertTrue(BotTravel.boat(7, 150));
    }

    private static List<BotTravel.Kind> kinds(List<BotTravel.Link> r) {
        return r.stream().map(BotTravel.Link::kind).toList();
    }

    /** Each leg: next() names the portal, standing on it enter() sends CHANGE_MAP through the real ChangeMapHandler. */
    @Tag("sim")
    @Test
    void legsGoThroughTheRealHandlerToSouthperry() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, MUSHROOM_TOWN, new Point(1077, 480), new Point(0, 0))) {
            Character bot = s.bot;
            bot.setMapTransitionComplete();
            Server srv = Server.getInstance(); // the sim mocks the world chain but not the client's direct channel lookup
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
            org.mockito.Mockito.doReturn(org.mockito.Mockito.mock(server.CashShop.class)).when(bot).getCashShop();
            BotTravel t = new BotTravel();
            walk(t, bot, 40000); // three portal legs
            assertEquals(40000, bot.getMapId());
            walk(t, bot, 1020000); // too far to walk: @goto amherst, then portals
            assertEquals(1020000, bot.getMapId());
            walk(t, bot, SOUTHPERRY);
            assertEquals(SOUTHPERRY, bot.getMapId());
            assertNull(t.next(bot));
            assertFalse(t.active());

            org.mockito.Mockito.when(srv.getCurrentTime()).thenReturn(System.currentTimeMillis() + 10_000);
            bot.gainMeso(150, false);
            BotTravel.boat(bot); // Shanks' conversation through the real NPC script path
            assertEquals(BotTravel.SHANKS.dest(), bot.getMapId());
            assertEquals(0, bot.getMeso());
        }
    }

    private static void walk(BotTravel t, Character bot, int dest) {
        t.to(dest);
        for (int legs = 0; t.active() && legs < 12; legs++) {
            Point at = t.next(bot);
            if (at == null) {
                break;
            }
            bot.setPosition(new Point(at));
            assertTrue(t.enter(bot), "map " + bot.getMapId());
        }
    }
}
