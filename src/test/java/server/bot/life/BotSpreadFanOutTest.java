package server.bot.life;

import server.bot.BotTrainingSpreadTest;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A wave of bots of similar level leaves one town: the emptiest suitable map takes the next one, so every map holds one before any holds two. */
@org.junit.jupiter.api.Tag("sim")
public class BotSpreadFanOutTest {
    static final int RING = 8; // portal legs on foot from the town

    record Run(Map<Integer, Integer> load, int none, int suitable, int empty, int thirdWhileEmpty) {
        int maxLoad() {
            return load.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        }

        String histogram() {
            Map<Integer, Integer> h = new TreeMap<>();
            load.values().forEach(n -> h.merge(n, 1, Integer::sum));
            return h.toString();
        }
    }

    /** `transit` maps hold that many bots standing there unclaimed (passing through). */
    static Run wave(int town, int lo, int hi, int n, Map<Integer, Integer> transit) {
        Map<Integer, Integer> load = new HashMap<>(transit);
        Map<Integer, List<BotTravel.Link>> walk = BotTravelMap.reach(town, false, false);
        int level = (lo + hi) / 2;
        BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
        BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
        List<Integer> suitable = walk.entrySet().stream().filter(e -> e.getValue().size() <= RING && BotZones.trainable(e.getKey(), BotTravelMap.node(e.getKey()).mobs())
                && BotSolo.suits(e.getKey(), level, f, tough) && BotSolo.perSwing(e.getKey(), f, null)[0] > 0).map(Map.Entry::getKey).toList();
        int none = 0, third = 0;
        server.bot.Bot.rng = new java.util.Random(town);
        for (int i = 0; i < n; i++) {
            int l = lo + i % (hi - lo + 1);
            int m = BotSolo.choose(town, l, BotTrainingSpreadTest.fighter(l), true, Set.of(), Set.of(), Set.of(), load, i * 31L);
            if (m < 0) {
                none++;
                continue;
            }
            third += load.getOrDefault(m, 0) >= 2 && suitable.stream().anyMatch(x -> load.getOrDefault(x, 0) == 0) ? 1 : 0;
            load.merge(m, 1, Integer::sum);
        }
        server.bot.Bot.rng = null;
        int empty = (int) suitable.stream().filter(x -> load.getOrDefault(x, 0) == 0).count();
        return new Run(load, none, suitable.size(), empty, third);
    }

    static void report(String name, Run r) {
        System.out.println("FANOUT " + name + " suitableInReach=" + r.suitable + " emptyAfter=" + r.empty + " maxLoad=" + r.maxLoad() + " thirdWhileEmpty=" + r.thirdWhileEmpty + " none=" + r.none
                + " maps=" + r.load.size() + " occupancy(bots:maps)=" + r.histogram());
    }

    static void noneOverCap(Run r) {
        r.load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n + " of " + BotZones.capOf(m)));
    }

    /** Ludibrium town, level 30-38: the Cloud and Sky Terrace maps either side of Terrace Hall, the clock tower and the Lost Time maps up, down, left and right. */
    @Test
    void ludibriumWaveFillsEveryMapBeforeAnyGetsASecond() {
        Run r = wave(220000000, 30, 38, 60, Map.of());
        report("ludi", r);
        noneOverCap(r);
        assertEquals(0, r.thirdWhileEmpty, "a map got its third bot while a suitable map in reach was empty");
        assertTrue(r.maxLoad() <= 2, "most crowded map holds " + r.maxLoad() + " " + r.histogram());
        assertEquals(0, r.empty, "suitable maps in reach left empty");
    }

    @Test
    void sleepywoodWaveFillsTheAntTunnelAndTheCaveOfEvilEye() {
        Run r = wave(105040300, 20, 35, 110, Map.of());
        report("sleepywood", r);
        noneOverCap(r);
        assertEquals(0, r.thirdWhileEmpty);
        int evilEye = (int) r.load.keySet().stream().filter(m -> m / 100 >= 1050701 && m / 100 <= 1050704).count();
        assertTrue(evilEye >= 3, "Evil Eye maps used: " + evilEye);
    }

    @Test
    void elliniaWaveFillsTheTreeMapsAboveTheTown() {
        Run r = wave(101000000, 8, 20, 60, Map.of());
        report("ellinia", r);
        noneOverCap(r);
        assertEquals(0, r.thirdWhileEmpty);
        assertTrue(r.maxLoad() <= 2, "most crowded map holds " + r.maxLoad() + " " + r.histogram());
    }

    /** Bots standing in Terrace Hall on their way through hold no claim on it, but they are there: the hub counts as crowded and is left out until the others are filled. */
    @Test
    void mapsWithBotsPassingThroughAreNotFilledFirst() {
        int hub = 220010500;
        Run r = wave(220000000, 30, 38, 20, Map.of(hub, 4));
        report("ludi-transit", r);
        assertEquals(0, r.load.getOrDefault(hub, 4) - 4, "bots were sent to the hub with 4 passing through");
        assertEquals(0, r.thirdWhileEmpty);
    }

    @Test
    void aBotLeavesACrowdForAnEmptierMapOnlyWhenItGainsTwo() {
        int level = 34, here = 220010500;
        BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
        Map<Integer, Integer> all = new HashMap<>();
        BotTravelMap.reach(220000000, true, true).keySet().forEach(m -> all.put(m, BotZones.capOf(m))); // every map in reach is full ...
        all.put(here, 1);
        assertEquals(here, BotSolo.choose(220000000, level, f, true, Set.of(), Set.of(), Set.of(), all, 1L, here), "one other: stays");
        all.put(here, 2);
        List<Integer> maps = BotTravelMap.reach(220000000, true, true).keySet().stream().filter(m -> m != here && BotSolo.suits(m, level, f, f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS))).toList();
        int near = maps.stream().filter(m -> m / 1000 == 220010).findFirst().orElseThrow();
        all.put(near, 1);
        assertEquals(here, BotSolo.choose(220000000, level, f, true, Set.of(), Set.of(), Set.of(), all, 1L, here), "two others here, one there: no gain, stays");
        all.put(near, 0);
        assertEquals(near, BotSolo.choose(220000000, level, f, true, Set.of(), Set.of(), Set.of(), all, 1L, here), "two others here, none there: moves");
    }
}
