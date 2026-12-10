package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.fight.BotFight;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A mob every swing of his misses (hit chance 0) is no target: the live STUCK events were beginners standing at Kerning subway mobs they could not hit. */
@Tag("sim")
class BotUnhittableSimTest {
    private static final int SUBWAY = 103000101;
    private static final int BUBBLING = 1210103; // level 15, avoid 5

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void heDoesNotStandAtMobsHeCannotHit() throws Exception {
        List<BotEvents.Row> rows = new ArrayList<>();
        BotEvents.capture(rows::addAll);
        try (BotSim s = new BotSim(true, SUBWAY, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 9).live(SUBWAY)) {
            s.stats(10, 8, 4);
            for (client.inventory.Item it : new ArrayList<>(s.bot.getInventory(client.inventory.InventoryType.EQUIPPED).list())) {
                s.bot.getInventory(client.inventory.InventoryType.EQUIPPED).removeSlot(it.getPosition()); // the sim's kit is a sword with +1000 dex
            }
            s.bot.equipChanged();
            assertTrue(BotFight.neverHits(BotFight.swingAcc(s.bot), BUBBLING, 15 - 9), "setup: he can hit a Bubbling, acc " + BotFight.swingAcc(s.bot) + " dex " + s.bot.getTotalDex());
            s.self.leader = null;
            for (int[] m : s.natives) {
                s.mob(m[0], m[1], m[2]);
            }
            s.run(60_000, () -> false);
            BotEvents.flush();
            assertEquals(List.of(), s.tickErrors);
            long stuck = rows.stream().filter(r -> r.kind() == BotEvents.Kind.STUCK.ordinal()).count();
            assertEquals(0, stuck, "BUG: he stood at a mob he cannot hit until the stuck timer dropped it, " + stuck + " times");
        } finally {
            BotEvents.capture(null);
        }
    }
}
