package server.bot.life;

import server.bot.BotSim;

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
    void findsTheRoute() {
        assertEquals(List.of(BotTravel.Kind.GOTO, BotTravel.Kind.PORTAL), kinds(BotTravelMap.route(MUSHROOM_TOWN, SNAIL_FIELD, false))); // 4 portal legs: @goto amherst, walk west
        assertEquals(List.of(20000, 30000, 40000), BotTravelMap.route(MUSHROOM_TOWN, 40000, false).stream().map(BotTravel.Link::to).toList()); // 3 legs: walked
        assertTrue(BotTravelMap.node(40000).mobs().size() > 0 && BotTravelMap.node(MUSHROOM_TOWN).mobs().isEmpty());
        assertEquals(BotTravel.Kind.GOTO, BotTravelMap.route(MUSHROOM_TOWN, 100000000, false).get(0).kind()); // leaves the island by @goto
    }

    @Test
    void shanksIsAnEdgeFromSouthperryOnlyWhenHeCanPay() {
        assertEquals(List.of(new BotTravel.Link(BotTravel.SHANKS.dest(), BotTravel.Kind.BOAT, null)), BotTravelMap.reach(SOUTHPERRY, true, false).get(BotTravel.SHANKS.dest()));
        assertNull(BotTravelMap.reach(SOUTHPERRY, false, false).get(BotTravel.SHANKS.dest()));
        assertFalse(BotTravel.boat(6, 5000));
        assertTrue(BotTravel.boat(7, 150));
    }

    @Test
    void pisonRidesBotsToFlorinaBeachAndBack() {
        List<BotTravel.Link> there = BotTravelMap.route(104000000, 110000000, true);
        assertEquals(List.of(new BotTravel.Link(110000000, BotTravel.Kind.NPC, "1002002")), there);
        assertEquals(List.of(new BotTravel.Link(104000000, BotTravel.Kind.NPC, "1081001")), BotTravelMap.route(110000000, 104000000, true));
        assertEquals(1500, BotTravel.RIDES.stream().filter(r -> r.npc() == 1002002).findFirst().orElseThrow().fee());
    }

    @Test
    void thePqExitRoomsLeadOutByTheirNpc() {
        assertEquals(List.of(new BotTravel.Link(221024500, BotTravel.Kind.NPC, "2040047")), BotTravelMap.route(922010000, 221024500, true));
        assertEquals(List.of(new BotTravel.Link(103000000, BotTravel.Kind.NPC, "9020002")), BotTravelMap.route(103000890, 103000000, true));
        assertEquals(List.of(new BotTravel.Link(100000200, BotTravel.Kind.NPC, "1012113")), BotTravelMap.route(910010300, 100000200, true));
    }

    @Test
    void theKerningTrainTakesBotsToKerningSquareAndBack() {
        List<BotTravel.Link> there = BotTravelMap.route(103000000, 103040000, true);
        assertEquals(List.of(103000100, 103000310, 103040000), there.stream().map(BotTravel.Link::to).toList());
        assertEquals(List.of(BotTravel.Kind.PORTAL, BotTravel.Kind.NPC, BotTravel.Kind.PORTAL), kinds(there));
        assertEquals("1052007", there.get(1).portal());
        assertEquals(List.of(103000310, 103000100, 103000000), BotTravelMap.route(103040000, 103000000, true).stream().map(BotTravel.Link::to).toList());
    }

    @Test
    void theHeliosElevatorConnectsKoreanFolkTownToTheTowerTopAndBack() {
        List<BotTravel.Link> up = BotTravelMap.route(222000000, 222020200, true);
        assertEquals(List.of(222020000, 222020100, 222020200), up.stream().map(BotTravel.Link::to).toList());
        assertEquals("in00", up.get(2).portal());
        assertEquals(List.of(222020100, 222020000, 222000000), BotTravelMap.route(222020200, 222000000, true).stream().map(BotTravel.Link::to).toList());
    }

    /** NLC's Free Market portal cannot be walked to from the roof at (849, -989): he goes by @goto and the portal of a town that can, and only stands at the portal where he can walk to it. */
    @Tag("sim") // the @goto search parses ~1000 maps
    @Test
    void aPortalHeCannotWalkToIsRoutedRound() {
        server.maps.MapleMap map = server.bot.BotMaps.real(600000000);
        server.maps.Portal market = org.mockito.Mockito.mock(server.maps.Portal.class);
        org.mockito.Mockito.when(market.getPosition()).thenReturn(new Point(2021, 18));
        org.mockito.Mockito.when(map.getPortal("market00")).thenReturn(market);
        Character bot = org.mockito.Mockito.mock(Character.class);
        org.mockito.Mockito.when(bot.getMapId()).thenReturn(600000000);
        org.mockito.Mockito.when(bot.getMap()).thenReturn(map);
        org.mockito.Mockito.when(bot.getLevel()).thenReturn(100);
        org.mockito.Mockito.when(bot.getPosition()).thenReturn(new Point(849, -989));
        BotTravel t = new BotTravel();
        t.to(910000000);
        assertEquals(new Point(849, -989), t.next(bot)); // @goto leg: no walk
        org.mockito.Mockito.when(bot.getPosition()).thenReturn(new Point(4617, 501));
        BotTravel street = new BotTravel();
        street.to(910000000);
        assertEquals(new Point(2021, 18), street.next(bot)); // from the street he walks up to it
        org.mockito.Mockito.when(bot.getPosition()).thenReturn(new Point(2025, 21));
        BotTravel on = new BotTravel();
        on.to(910000000);
        assertEquals(new Point(2021, 18), on.next(bot)); // on the ledge itself the portal is the way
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
