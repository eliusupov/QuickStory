package server.bot.life;

import server.bot.Bot;
import server.bot.BotTrainingSpreadTest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sim")
class BotHotspotTest {
    static final int HOME = 100000000, BOTS_PER_MAP = 4; // 3,000 bots over the maps of the bands they train in

    @AfterEach
    void clean() {
        Bot.rng = null;
    }

    /** One channel, bots (four a map of the band) of five neighbouring levels pick one after the other: the busiest fifth of the band's maps holds most of them, nearly every map of the band he can farm still has someone, no cap is broken. */
    @Test
    void theTopQuintileOfEachBandHoldsTheMajorityAndCoverageStaysHigh() {
        for (int from : new int[]{10, 20, 30, 40, 55}) {
            Bot.rng = new Random(5 + from);
            Set<Integer> band = new HashSet<>();
            var mid = BotTrainingSpreadTest.fighter(from + 2); // the maps a bot in the middle of the band can really farm
            for (int level = from; level < from + 5; level++) {
                int l = level;
                var f = BotTrainingSpreadTest.fighter(l);
                var tough = f.withMaxHp(f.maxHp() * server.bot.life.BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
                BotTravelMap.reach(HOME, true, true).keySet().stream().filter(m -> BotZones.fits(l, m) && BotZones.trainable(m, BotTravelMap.node(m).mobs()) && BotSolo.suits(m, l, f, tough) && BotTravelMap.score(BotTravelMap.node(m), mid, BotTravelMap::mob) > 0).forEach(band::add);
            }
            Set<Integer> top = new HashSet<>(band.stream().filter(BotZones::hot).toList());
            assertTrue(top.size() >= 0.1 * band.size() && top.size() <= 0.3 * band.size(), "about a fifth of band " + from + " is hot: " + top.size() + " of " + band.size());
            Map<Integer, Integer> load = new HashMap<>();
            int placed = 0, inTop = 0;
            int bots = BOTS_PER_MAP * band.size();
            for (int i = 0; i < bots; i++) {
                int level = from + i % 5;
                int m = BotSolo.choose(HOME, level, BotTrainingSpreadTest.fighter(level), true, Set.of(), Set.of(), Set.of(), load, i * 31L);
                if (m >= 0) {
                    load.merge(m, 1, Integer::sum);
                    placed++;
                    inTop += top.contains(m) ? 1 : 0;
                }
            }
            long visited = band.stream().filter(load::containsKey).count();
            System.out.println("HOT hot=" + top.size() + " band " + from + " maps=" + band.size() + " placed=" + placed + " top-fifth share=" + String.format("%.2f", inTop / (double) placed) + " coverage=" + String.format("%.2f", visited / (double) band.size()));
            load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n));
            int topRoom = top.stream().mapToInt(BotZones::capOf).sum(); // owner: a hotspot fills first but never past its room
            assertTrue(inTop >= 0.8 * Math.min(topRoom, placed), "band " + from + ": hot maps hold " + inTop + " of their room " + topRoom);
            assertTrue(visited >= 0.9 * band.size(), "band " + from + ": " + visited + " of " + band.size() + " maps visited");
        }
    }
}
