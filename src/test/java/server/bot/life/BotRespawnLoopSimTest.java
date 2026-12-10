package server.bot.life;

import client.Job;
import client.inventory.InventoryType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Dead on the way to his training map (Sleepywood to 105050100 through 105050000): the respawn does not carry the trip on as an order, so the map is dropped and he does not walk into the same mobs at 50 HP. */
@Tag("sim")
class BotRespawnLoopSimTest {
    private static final int SLEEPYWOOD = 105040300, EN_ROUTE = 105050000, TRAINING = 105050100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aDeathOnTheWayDropsTheTrainingMapAndTheTripDoesNotResume() throws Exception {
        BotTravelMap.route(SLEEPYWOOD, TRAINING, false);
        try (BotSim s = new BotSim(true, EN_ROUTE, new Point(0, 0), new Point(0, 0), Job.MAGICIAN, 14)) {
            for (short slot = 1; slot <= 96; slot++) {
                s.bot.getInventory(InventoryType.USE).removeSlot(slot);
            }
            s.self.leader = null;
            s.self.solo.off = false;
            java.lang.reflect.Field choice = BotSolo.class.getDeclaredField("choice"), ourDest = BotSolo.class.getDeclaredField("ourDest"), level = BotSolo.class.getDeclaredField("choiceLevel");
            for (java.lang.reflect.Field f : new java.lang.reflect.Field[]{choice, ourDest, level}) {
                f.setAccessible(true);
            }
            choice.setInt(s.self.solo, TRAINING);
            ourDest.setInt(s.self.solo, TRAINING);
            level.setInt(s.self.solo, s.bot.getLevel());
            s.self.travel.to(TRAINING);
            BotWorld.Res r = new BotWorld.Res(s.bot.getId(), 1, s.bot.getName(), s.bot.getJob().getId());
            r.on = true;
            r.act = BotLife.Activity.TRAIN;
            r.actEnd = Long.MAX_VALUE;
            BotWorld.RES.put(s.bot.getId(), r);
            s.bot.updateHp(0);
            long start = BotClock.now();
            boolean[] back = {false};
            s.run(60_000, () -> back[0] |= BotClock.now() - start > 5_000 && s.bot.getMapId() == EN_ROUTE);
            BotWorld.RES.remove(s.bot.getId());

            assertTrue(s.self.avoid.getOrDefault(TRAINING, 0L) > BotClock.now(), "the map he died on the way to is dropped");
            assertFalse(back[0], "he does not walk back into the mobs after the respawn");
            assertNotEquals(TRAINING, s.self.travel.dest(), "the trip is not carried on");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
