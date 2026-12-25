package server.bot.fight;

import client.Character;
import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotRoster;
import server.bot.BotSim;
import server.bot.move.BotNav;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real player's spot is half a screen each way; a bot leaves that to the player and keeps hunting on the same map. Map 100020000, Pigs. */
@Tag("sim")
class BotYieldSpotSimTest {
    private static final int PIG = 1210100;
    private static final int MAP = 100020000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static boolean hers(BotSim s, Character p, Monster m) {
        BotNav nav = BotNav.of(s.map);
        return nav.platformAt(m.getPosition()) == nav.platformAt(p.getPosition()) && Math.abs(m.getPosition().x - p.getPosition().x) <= BotFarm.SECTION_PX / 2;
    }

    @Test
    void theMobsByThePlayerAreLeftAndTheOthersFought() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(600, 215), new Point(250, 215), Job.FIGHTER, 40)) {
            s.self.lead(null);
            Character p = s.player(2, new Point(700, 215));
            List<Monster> mobs = new ArrayList<>();
            for (int x = 100; x < 900; x += 100) {
                mobs.add(s.mob(PIG, x, 215));
            }
            assertTrue(mobs.stream().anyMatch(m -> hers(s, p, m)) && mobs.stream().anyMatch(m -> !hers(s, p, m)));
            Monster t = s.self.target.target(s.map, s.bot.getPosition());
            assertNotNull(t, "the rest of the platform is still his");
            assertFalse(hers(s, p, t), "at x " + t.getPosition().x);
            p.setPosition(new Point(100, 215)); // the player walks over: so does his spot
            t = s.self.target.target(s.map, s.bot.getPosition());
            assertNotNull(t);
            assertFalse(hers(s, p, t), "at x " + t.getPosition().x);
            Monster was = t;
            s.self.target.yieldSpot(); // "can i have this spot"
            t = s.self.target.target(s.map, s.bot.getPosition());
            assertNotNull(t, "he hunts on");
            assertFalse(t == was, "another mob than the one he was asked to leave");
        }
    }

    @Test
    void aCrowdKeepsHuntingOnThePlayersMap() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(250, 215), new Point(250, 215), Job.FIGHTER, 40).live(3)) {
            s.self.lead(null);
            Character p = s.player(2, new Point(700, 215));
            org.mockito.Mockito.when(p.getClient().getPlayer()).thenReturn(p);
            for (int x = 0; x < 900; x += 60) {
                s.mob(PIG, x, 215);
            }
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int i = 1; i < 3; i++) {
                Bot b = s.addBot(900 + i, "Y" + i, new Point(300 + 40 * i, 215), Job.FIGHTER, 40);
                b.lead(null);
                bots.add(b);
            }
            BotRoster.GROUP.set(bots);
            try {
                for (Bot b : bots) {
                    b.solo.off = true; // only the hunt here, not where he would train next
                }
                s.run(120_000, () -> false);
                assertTrue(s.tickErrors.isEmpty(), () -> s.tickErrors.toString());
                assertTrue(s.live.kills > 10, "kills " + s.live.kills);
                for (Bot b : bots) {
                    assertEquals(MAP, b.bot().getMapId());
                    assertTrue(b.avoid.isEmpty(), "the map is not given up");
                }
            } finally {
                BotRoster.GROUP.remove();
            }
        }
    }
}
