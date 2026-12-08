package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Farming like a player: kills what is nearest, loots what he may take, so kills per minute stay up and few drops lie forgotten. */
@Tag("sim")
class BotTrainSimTest {
    private static final int RUN_MS = 120_000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static int[] farm(int map, Job job, int level) throws Exception {
        BotEval.Case c = new BotEval.Case("train", new BotEval.Spec(job, level, map), map, map);
        try (BotSim s = BotEval.hunt(c)) {
            s.self.leader = null; // a resident trains alone
            BotNav nav = BotNav.of(s.map);
            int[] last = {-1, 0};
            s.run(RUN_MS, () -> {
                int p = nav.platformAt(s.bot.getPosition());
                if (p >= 0 && p != last[0]) {
                    last[1] += last[0] >= 0 ? 1 : 0;
                    last[0] = p;
                }
                return false;
            });
            int left = 0;
            for (MapObject o : s.map.getMapObjectsInRange(s.bot.getPosition(), Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
                if (o instanceof MapItem it && !it.isPickedUp() && it.canBePickedBy(s.bot) && BotClock.now() - it.getDropTime() > 10_000) {
                    left++;
                }
            }
            long taken = s.self.stats.taken;
            System.out.println("[train] " + job + " L" + level + " map " + map + ": kills " + s.live.kills + ", drops " + s.live.drops + ", left on the map " + left + ", damage taken " + taken + ", attacks " + s.attacks().size() + ", platform changes " + last[1]);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw " + s.tickErrors);
            return new int[]{s.live.kills, s.live.drops, left, last[1]};
        }
    }

    /** Nearest mob first, own platform first, loot before leaving a platform: in 2 min he kills most of what respawns and few drops stay behind. */
    @Test
    void killsAndLootsWhatIsAround() throws Exception {
        int[] r = farm(104040000, Job.FIGHTER, 40);
        assertTrue(r[0] >= 41, "BUG: only " + r[0] + " kills in 2 min"); // 45 at the old 666 ms swing, 45 * 666 / 727 at the recorded 727 ms
        assertTrue(r[3] <= 1, "BUG: " + r[3] + " platform changes, a resident stays on his spot");
        assertTrue(r[2] <= 10, "BUG: " + r[2] + " drops of his left lying on the map");
    }
}
