package server.bot.life;

import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.move.BotNav;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A drop on the platform a trip crosses is picked up on the way: trips no longer leave piles behind. */
@Tag("sim")
class BotTripLootSimTest {
    private static final int MAP = 100020000, SNAIL = 100100;
    private static final Point START = new Point(-60, 215);

    @Test
    void aDropOnTheWayIsTakenAndTheTripCompletes() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, MAP, START, new Point(0, 215)).live(7)) {
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
            s.kit(4000, 1500, 100, 100);
            s.bot.setMapTransitionComplete();
            BotNav nav = BotNav.of(s.map);
            BotTravel.Link link = BotTravelMap.node(MAP).links().stream()
                    .filter(l -> nav.platformAt(s.map.getPortal(l.portal()).getPosition()) == s.platform()).findFirst().orElseThrow();
            Point portal = s.map.getPortal(link.portal()).getPosition();
            Monster from = s.mob(SNAIL, START.x - 40, 215);
            s.map.spawnItemDrop(from, s.bot, new Item(4000000, (short) 0, (short) 1), new Point((START.x + portal.x) / 2, 215), (byte) 0, false);
            MapItem drop = s.map.getMapObjectsInRange(START, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM)).stream()
                    .map(o -> (MapItem) o).findFirst().orElseThrow();
            drop.setDropTime(BotClock.now());
            BotTravelMap.route(MAP, link.to(), false);
            s.self.travel.to(link.to());
            s.run(90_000, () -> s.bot.getMapId() == link.to());
            assertTrue(drop.isPickedUp(), "the drop on his way was left lying");
            assertEquals(link.to(), s.bot.getMapId());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Live (Orbis): loot on the way swings at every mob in reach, and on a spawn spot they never run out: 20+ min on one map. He walks on. */
    @Test
    void aMobThatNeverDiesBesideADropDoesNotHoldTheTrip() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, MAP, START, new Point(0, 215)).live(7)) {
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
            s.kit(4000, 1500, 100, 100);
            s.bot.setMapTransitionComplete();
            BotNav nav = BotNav.of(s.map);
            BotTravel.Link link = BotTravelMap.node(MAP).links().stream()
                    .filter(l -> nav.platformAt(s.map.getPortal(l.portal()).getPosition()) == s.platform()).findFirst().orElseThrow();
            Monster wall = s.mob(SNAIL, START.x + 20, 215);
            wall.setStartingHp(Integer.MAX_VALUE / 2);
            s.map.spawnItemDrop(wall, s.bot, new Item(4000000, (short) 0, (short) 1), new Point(START.x + 25, 215), (byte) 0, false);
            s.map.getMapObjectsInRange(START, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM)).forEach(o -> ((MapItem) o).setDropTime(BotClock.now() - 60_000));
            BotTravelMap.route(MAP, link.to(), false);
            s.self.travel.to(link.to());
            s.run(120_000, () -> s.bot.getMapId() == link.to());
            assertEquals(link.to(), s.bot.getMapId(), "held by the mob beside the drop");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
