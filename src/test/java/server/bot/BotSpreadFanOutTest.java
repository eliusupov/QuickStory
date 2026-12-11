package server.bot;

import server.bot.life.BotSolo;
import server.bot.life.BotTravel;
import server.bot.life.BotTravelMap;
import server.bot.life.BotZones;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A wave of bots of similar level leaves one town: they fill the maps around it ring by ring, none past its cap, none left empty while a nearer one has room. */
@org.junit.jupiter.api.Tag("sim")
public class BotSpreadFanOutTest {
    static final int RING = 8; // portal legs on foot: "within reach" for the count of empty good maps

    record Run(Map<Integer, Integer> load, int none, int near, int empty, double maxOverMean) {
    }

    static Run wave(int town, int lo, int hi, int n) {
        Map<Integer, Integer> load = new HashMap<>();
        int none = 0, near = 0;
        Map<Integer, java.util.List<BotTravel.Link>> walk = BotTravelMap.reach(town, false, false);
        for (int i = 0; i < n; i++) {
            int level = lo + i % (hi - lo + 1);
            int m = BotSolo.choose(town, level, BotTrainingSpreadTest.fighter(level), true, Set.of(), Set.of(), Set.of(), load, i * 31L);
            if (m < 0) {
                none++;
                continue;
            }
            load.merge(m, 1, Integer::sum);
            near += walk.containsKey(m) && walk.get(m).size() <= RING ? 1 : 0;
        }
        int level = (lo + hi) / 2;
        BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
        BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
        int empty = (int) walk.entrySet().stream().filter(e -> e.getValue().size() <= RING && BotZones.trainable(e.getKey(), BotTravelMap.node(e.getKey()).mobs())
                && BotSolo.suits(e.getKey(), level, f, tough) && !load.containsKey(e.getKey())).count();
        double mean = load.values().stream().mapToInt(Integer::intValue).average().orElse(1);
        double max = load.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        return new Run(load, none, near, empty, max / mean);
    }

    static void report(String name, Run r) {
        System.out.println("FANOUT " + name + " maps=" + r.load.size() + " none=" + r.none + " nearBots=" + r.near + " emptyGoodNear=" + r.empty + String.format(" max/mean=%.2f ", r.maxOverMean)
                + new TreeMap<>(r.load));
    }

    static void noneOverCap(Run r) {
        r.load.forEach((m, n) -> assertTrue(n <= BotZones.capOf(m), "map " + m + " has " + n + " of " + BotZones.capOf(m)));
    }

    /** Ludibrium town, level 30-38: the first Brown Teddy map and the Cloud / Sky Terrace maps either side of it. */
    @Test
    void ludibriumWaveFansOutToTheNeighbours() {
        Run r = wave(220000000, 30, 38, 150);
        report("ludi", r);
        noneOverCap(r);
        assertTrue(r.near >= 0.8 * (150 - r.none), "only " + r.near + " bots took a map near the town");
        assertTrue(r.empty <= 1, "good maps near the town left empty: " + r.empty); // the draw is random: one straggler map may stay empty
    }

    /** Sleepywood, level 20-35: the Ant Tunnel and on to the Cave of Evil Eye. */
    @Test
    void sleepywoodWaveGoesDeeperThanTheFirstAntTunnelMaps() {
        Run r = wave(105040300, 20, 35, 300);
        report("sleepywood", r);
        noneOverCap(r);
        int evilEye = r.load.entrySet().stream().filter(e -> e.getKey() / 100 == 1050701 || e.getKey() / 100 == 1050702 || e.getKey() / 100 == 1050703 || e.getKey() / 100 == 1050704)
                .mapToInt(Map.Entry::getValue).sum();
        System.out.println("FANOUT sleepywood evilEye=" + evilEye);
        assertTrue(evilEye >= 3, "Evil Eye got " + evilEye);
    }

    /** Ellinia town, level 8-20: the tree and dungeon maps above the town. */
    @Test
    void elliniaWaveFillsTheMapsAboveTheTown() {
        Run r = wave(101000000, 8, 20, 150);
        report("ellinia", r);
        noneOverCap(r);
        assertTrue(r.empty <= 1, "good maps near the town left empty: " + r.empty); // the draw is random: one straggler map may stay empty
    }
}
