package server.bot.life;

import client.Job;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import server.bot.BotEvents;
import server.bot.BotMaps;
import server.bot.BotSim;
import server.bot.move.BotNav;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exits live bots never reached on foot (they warped, NAV_FAIL c=1): each is walked, climbed and jumped to from the map's other door. */
@Tag("sim")
class BotTripExitSimTest {
    @ParameterizedTest
    @CsvSource({"101030103,west00,101030104", "221024400,under00,221024500", "110020000,west00,110020001", "105090100,east01,105090200",
            "220060200,top00,220060201"})
    void theExitIsReachedOnFoot(int map, String from, int to) throws Exception {
        BotSim.initOnce();
        Point start = BotMaps.portal(map, from);
        try (BotSim s = new BotSim(true, map, start, start, Job.FIGHTER, 60).live(3)) {
            s.self.lead(null);
            speed(s, 0, 0);
            s.bot.setMapTransitionComplete();
            s.self.travel.to(to);
            s.run(240_000, () -> s.bot.getMapId() != map);
            assertEquals(to, s.bot.getMapId(), "from " + s.bot.getPosition());
            assertEquals(BotEvents.Via.PORTAL.ordinal(), s.self.via, "walked, not warped");
        }
    }

    private static void speed(BotSim s, int speed, int jump) {
        for (Item it : s.bot.getInventory(InventoryType.EQUIPPED)) {
            if (it instanceof Equip e) {
                e.setSpeed((short) speed);
                e.setJump((short) jump);
            }
        }
    }

    /** Ice Valley II: up ten ropes to Jeff, who lets level 50s on; he is on the bot's screen from the last rope already, but is clicked from the floor. */
    @Test
    void jeffIsReached() throws Exception {
        BotSim.initOnce();
        Point start = BotMaps.portal(211040200, "under00");
        try (BotSim s = new BotSim(true, 211040200, start, start, Job.FIGHTER, 60).live(3)) {
            s.self.lead(null);
            speed(s, 0, 0);
            s.bot.setMapTransitionComplete();
            s.self.travel.to(211040300);
            s.run(240_000, () -> !s.self.travel.active()); // the sim runs no NPC script: the trip ends at his click
            assertTrue(s.self.body.phys.onGround() && BotTravel.clickable(s.bot.getPosition(), BotTravel.npc(s.bot, 2030000).getPosition()), "at " + s.bot.getPosition());
        }
    }

    /** The small steps of Eos Tower's 100th floor throw a hasted body off again and again: he does not bounce there for ever. */
    @Test
    void aTripThatNeverGetsOutOfAMapWarpsOn() throws Exception {
        BotSim.initOnce();
        Point start = BotMaps.portal(221024400, "under00");
        try (BotSim s = new BotSim(true, 221024400, start, start, Job.FIGHTER, 60).live(1)) {
            s.self.lead(null);
            speed(s, 40, 23);
            s.bot.setMapTransitionComplete();
            s.self.travel.to(221024500);
            s.run(BotTrip.WALK_MS + 60_000, () -> s.bot.getMapId() != 221024400);
            assertNotEquals(221024400, s.bot.getMapId());
        }
    }

    /** The Drake cave's halves do not join: the way to its top exit is the top door of the cave before, also for one who stands in the bottom half. */
    @Test
    void theRightDoorOfASplitMapIsTaken() throws Exception {
        BotSim.initOnce();
        for (String from : new String[]{"west01", "west00"}) {
            Point start = BotMaps.portal(105090200, from);
            try (BotSim s = new BotSim(true, 105090200, start, start, Job.CRUSADER, 70).live(3)) {
                BotNav.of(s.mapOf(105090100));
                s.self.lead(null);
                s.bot.setMapTransitionComplete();
                s.self.travel.to(105090300);
                s.run(600_000, () -> s.bot.getMapId() != 105090200 && s.bot.getMapId() != 105090100);
                assertEquals(105090300, s.bot.getMapId(), from + " from " + s.bot.getPosition());
                assertEquals(BotEvents.Via.PORTAL.ordinal(), s.self.via, from + ": walked, not warped");
            }
        }
    }
}
