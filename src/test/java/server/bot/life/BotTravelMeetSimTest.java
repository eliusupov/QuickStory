package server.bot.life;

import server.bot.BotSim;
import server.bot.move.BotNav;

import net.server.Server;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A traveling bot meets a Pig on his platform: over N trips he jumps over it, kills it or walks into it, and every trip ends on the destination map. */
@Tag("sim")
class BotTravelMeetSimTest {
    private static final int MAP = 100020000, PIG = 1210100, SNAIL = 100100, TRIPS = 24;
    private static final Point START = new Point(-60, 215);

    @Test
    void meetingAMobOnTheWayVariesAndTheTripCompletes() throws Exception {
        BotSim.initOnce();
        List<BotTravel.Plan> plans = new ArrayList<>();
        int jumps = 0, clean = 0; // lone-mob trips that jumped, and those that took no hit
        for (int i = 0; i < TRIPS; i++) {
            try (BotSim s = new BotSim(true, MAP, START, new Point(0, 215)).live(100 + i)) {
                Server srv = Server.getInstance();
                net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
                org.mockito.Mockito.when(srv.getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
                org.mockito.Mockito.doReturn(org.mockito.Mockito.mock(server.CashShop.class)).when(s.bot).getCashShop();
                s.kit(4000, 1500, 100, 100);
                s.bot.setMapTransitionComplete();
                BotNav nav = BotNav.of(s.map);
                BotTravel.Link link = BotTravelMap.node(MAP).links().stream()
                        .filter(l -> nav.platformAt(s.map.getPortal(l.portal()).getPosition()) == s.platform()).findFirst().orElseThrow();
                Point portal = s.map.getPortal(link.portal()).getPosition();
                int mid = (START.x + portal.x) / 2;
                int id = i % 2 == 0 ? PIG : SNAIL;
                s.mob(id, mid, 215);
                if (i % 3 == 0) {
                    s.mob(id, mid + 60, 215);
                }
                BotTravelMap.route(MAP, link.to(), false); // the route search parses maps: done before the sim clock runs
                s.self.travel.to(link.to());
                int[] last = {0};
                s.run(90_000, () -> {
                    if (s.self.travel.meetOid != last[0] && s.self.travel.meetPlan != null) {
                        last[0] = s.self.travel.meetOid;
                        plans.add(s.self.travel.meetPlan);
                    }
                    return s.bot.getMapId() == link.to();
                });
                assertEquals(link.to(), s.bot.getMapId(), "trip " + i + " finished at " + s.bot.getPosition() + ", plans " + plans);
                assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
                if (i % 3 != 0 && plans.get(plans.size() - 1) == BotTravel.Plan.JUMP) {
                    jumps++;
                    clean += s.bot.getHp() == s.bot.getCurrentMaxHp() ? 1 : 0;
                }
            }
        }
        assertTrue(jumps > 0 && clean * 2 >= jumps, clean + " of " + jumps + " lone-mob jump trips untouched");
        for (BotTravel.Plan p : BotTravel.Plan.values()) {
            assertTrue(plans.contains(p), p + " never chosen in " + plans);
        }
    }

    @Test
    void weightsFollowLevelsAndMobCount() {
        assertEquals(BotTravel.Plan.JUMP, BotTravel.pick(40, 40, 1, true, true, true, 0.1));
        assertEquals(BotTravel.Plan.KILL, BotTravel.pick(40, 40, 1, false, true, true, 0.1));
        assertEquals(BotTravel.Plan.WALK, BotTravel.pick(40, 40, 1, true, false, false, 0.5));
        assertEquals(BotTravel.Plan.WALK, BotTravel.pick(40, 5, 1, false, false, false, 0.99));
    }
}
