package server.partyquest;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HenesysPqRewardTest {
    /** One prize a run, the pool's chances: the plain gloves and bandana a fifth each, a stat colour 3-5%; no Brown Gloves, no Green Bandana. */
    @Test
    void theRollFollowsThePoolPlainOnesMost() {
        assertEquals(10000, Arrays.stream(HenesysPqReward.POOL).mapToInt(e -> e[1]).sum());
        Map<Integer, Integer> n = new HashMap<>();
        Random rnd = new Random(1);
        for (int i = 0; i < 200_000; i++) {
            n.merge(HenesysPqReward.roll(rnd), 1, Integer::sum);
        }
        for (int[] e : HenesysPqReward.POOL) {
            assertEquals(e[1] * 20, n.get(e[0]), 600, "item " + e[0]);
        }
        assertFalse(n.containsKey(1082149) || n.containsKey(1002391));
        assertTrue(n.get(1082002) > 3 * n.get(1082146) && n.get(1002019) > 5 * n.get(1002081));
    }

    @Test
    void toryGivesThisPrizeAndOneHatForTenCakes() throws Exception {
        String tory = Files.readString(Path.of("scripts", "npc", "1012112.js"));
        assertEquals(2, tory.split("Java.type\\('server.partyquest.HenesysPqReward'\\).give\\(cm.getPlayer\\(\\)\\)", -1).length - 1);
        assertFalse(tory.contains("giveEventReward"));
        assertTrue(tory.contains("cm.gainItem(1002798, 1);"));
        assertTrue(tory.contains("cm.hasItem(4001158, 10)") && tory.contains("cm.gainItem(4001158, -10)"));
    }
}
