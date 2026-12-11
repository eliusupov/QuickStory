package server.bot.life;

import client.Character;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;
import server.bot.move.BotNav;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot that leaves a map does it like a player: finishes the mob and takes the drops, walks to the portal, and teleports only where no real player sees it. */
@Tag("sim")
class BotTripLeaveSimTest {
    private static final int MAP = 100020000, SNAIL = 100100, TOWN = 10000, FIELD = 50000;
    private static final Point START = new Point(-60, 215);

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static BotSim solo(int map, Point at) throws Exception {
        BotSim s = new BotSim(true, map, at, new Point(0, 0), Job.FIGHTER, 40).live(7);
        Server srv = Server.getInstance();
        net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
        org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
        s.self.leader = null;
        s.self.solo.off = true;
        s.bot.setMapTransitionComplete();
        return s;
    }

    @Test
    void picksANewMapMidFightFinishesLootsAndEntersThePortalStandingOnIt() throws Exception {
        try (BotSim s = solo(MAP, START)) {
            BotNav nav = BotNav.of(s.map);
            BotTravel.Link link = BotTravelMap.node(MAP).links().stream()
                    .filter(l -> nav.platformAt(s.map.getPortal(l.portal()).getPosition()) == s.platform()).findFirst().orElseThrow();
            Point portal = s.map.getPortal(link.portal()).getPosition();
            BotTravelMap.route(MAP, link.to(), BotTravel.boat(s.bot.getLevel(), s.bot.getMeso()));
            s.mob(SNAIL, START.x - 30, 215);
            assertTrue(s.run(10_000, () -> s.self.engage.fighting), "he is in a fight");
            long kills = s.self.stats.killsEver;
            s.self.travel.to(link.to());
            Point[] last = {null};
            assertTrue(s.run(90_000, () -> {
                if (s.bot.getMapId() == MAP) {
                    last[0] = new Point(s.bot.getPosition());
                }
                return s.bot.getMapId() == link.to();
            }), "he left by the portal");
            assertTrue(s.self.stats.killsEver > kills, "he finished the mob first");
            assertTrue(s.map.getMapObjectsInRange(START, Double.POSITIVE_INFINITY, java.util.List.of(server.maps.MapObjectType.ITEM)).stream()
                    .noneMatch(o -> o instanceof server.maps.MapItem it && !it.isPickedUp() && it.canBePickedBy(s.bot)), "he left drops of his lying");
            assertTrue(Math.abs(last[0].x - portal.x) <= BotTravel.REACH_X && Math.abs(last[0].y - portal.y) <= BotTravel.REACH_Y, "left from " + last[0] + ", portal at " + portal);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Runs the trip to the field; the position he last stood on in the town. */
    private static Point[] warpFrom(BotSim s, long maxMs) throws Exception {
        BotTravelMap.route(TOWN, FIELD, BotTravel.boat(s.bot.getLevel(), s.bot.getMeso()));
        s.self.travel.to(FIELD);
        Point[] last = {null, null};
        s.run(maxMs, () -> {
            if (s.bot.getMapId() == TOWN) {
                last[0] = new Point(s.bot.getPosition());
                return false;
            }
            return true;
        });
        return new Point[]{new Point(last[0])};
    }

    @Test
    void aTeleportWaitsUntilNoRealPlayerCanSee() throws Exception {
        Point at = new Point(1077, 480);
        try (BotSim s = solo(TOWN, at)) {
            Character viewer = s.player(2, new Point(at.x + 50, at.y));
            Point[] r = warpFrom(s, 120_000);
            assertTrue(s.bot.getMapId() != TOWN, "he teleported away");
            assertTrue(Math.abs(r[0].x - viewer.getPosition().x) > 500 || Math.abs(r[0].y - viewer.getPosition().y) > 400, "vanished in sight at " + r[0] + ", viewer at " + viewer.getPosition());
        }
        try (BotSim s = solo(TOWN, at)) {
            Point[] r = warpFrom(s, 5_000);
            assertTrue(s.bot.getMapId() != TOWN, "alone he teleports at once");
            assertTrue(r[0].distance(at) < 50, "and where he stands: " + r[0]);
        }
    }

    @Test
    void aHurtBotTeleportsAtOnceEvenInSight() throws Exception {
        Point at = new Point(1077, 480);
        try (BotSim s = solo(TOWN, at)) {
            s.player(2, new Point(at.x + 50, at.y));
            s.bot.updateHp(1);
            Point[] r = warpFrom(s, 5_000);
            assertTrue(s.bot.getMapId() != TOWN, "he fled");
            assertTrue(r[0].distance(at) < 50, "from where he stood: " + r[0]);
        }
    }
}
