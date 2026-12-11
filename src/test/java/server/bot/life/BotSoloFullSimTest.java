package server.bot.life;

import server.bot.BotTrainingSpreadTest;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real Map.wz / Mob.wz: 970 bots of level 1 to 8 on the world's one channel, so many that the maps of their bands fill up. What each does, as BotSolo's choice does it. */
@Tag("sim")
class BotSoloFullSimTest {
    static final int HOME = 100000000, BOTS = 970;
    static final List<Integer> CHANNELS = List.of(1);

    record Result(int trained, int stretched, int hopped, int idle) {
    }

    private static Result run(boolean makeDo) {
        Random rnd = new Random(7);
        Map<Integer, Map<Integer, Integer>> load = new HashMap<>();
        CHANNELS.forEach(c -> load.put(c, new HashMap<>()));
        int trained = 0, stretched = 0, hopped = 0, idle = 0;
        for (int i = 0; i < BOTS; i++) {
            int level = 1 + rnd.nextInt(8);
            int ch = CHANNELS.get(rnd.nextInt(CHANNELS.size()));
            BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
            boolean want = makeDo && rnd.nextDouble() < 0.7;
            BotSolo.Settle r = BotSolo.settle(HOME, level, f, true, Set.of(), Set.of(), i * 31L, -1, null, 0, ch, CHANNELS, load::get, c -> Set.of(), true, want);
            boolean hop = r.hop() > 0;
            if (hop) {
                ch = r.hop();
                r = BotSolo.settle(HOME, level, f, true, Set.of(), Set.of(), i * 31L, -1, null, r.wide(), ch, CHANNELS, load::get, c -> Set.of(), false, false);
            }
            if (r.map() < 0) {
                idle++;
                continue;
            }
            load.get(ch).merge(r.map(), 1, Integer::sum);
            boolean inBand = BotZones.fits(level, r.map());
            trained += inBand && !hop ? 1 : 0;
            hopped += hop ? 1 : 0;
            stretched += inBand ? 0 : 1;
        }
        load.values().forEach(l -> l.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n)));
        return new Result(trained, stretched, hopped, idle);
    }

    @Test
    void botsWithFullBandsTakeAnOffBandMapInsteadOfIdling() {
        Result before = run(false), after = run(true);
        System.out.println("FULLSIM bots=" + BOTS + " channels-only " + before + " with off-band " + after);
        assertTrue(before.hopped() == 0 && after.hopped() == 0, "one channel: nowhere to hop: " + after);
        assertTrue(after.stretched() > 0, "no off-band map taken: " + after);
        assertTrue(after.idle() < before.idle(), "idle " + before.idle() + " -> " + after.idle());
    }
}
