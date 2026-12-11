package server.bot.shop;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class BotWorthTracksCacheTest {
    private static final String[] STATS = {null, "PAD", "MAD", "STR", "DEX", "ACC", "Speed"};

    private static BotWorth.Data data(Map<Integer, List<BotWorth.Opt>> scrolls, boolean stable) {
        return new BotWorth.Data() {
            public long npcSell(int id) {
                return 0;
            }

            public long shopPrice(int id) {
                return -1;
            }

            public BotWorth.Sub substitute(int id) {
                return null;
            }

            public long farm(int id) {
                return -1;
            }

            public Map<String, Integer> base(int id) {
                return Map.of();
            }

            public List<BotWorth.Opt> scrolls(int id) {
                return scrolls.getOrDefault(id, List.of());
            }

            public long ledger(int id) {
                return 0;
            }

            public double confidence(int id) {
                return 0;
            }

            public boolean stable() {
                return stable;
            }
        };
    }

    @Test
    void cachedTracksEqualTheUncachedBuildForRandomItemsAndStates() {
        Random rnd = new Random(2049);
        for (int round = 0; round < 30; round++) {
            Map<Integer, List<BotWorth.Opt>> scrolls = new java.util.HashMap<>();
            for (int id = 1; id <= 8; id++) {
                List<BotWorth.Opt> opts = new ArrayList<>();
                for (int n = rnd.nextInt(7); n > 0; n--) {
                    Map<String, Integer> gain = new java.util.LinkedHashMap<>();
                    for (int g = 1 + rnd.nextInt(3); g > 0; g--) {
                        gain.put(STATS[1 + rnd.nextInt(STATS.length - 1)], 1 + rnd.nextInt(5));
                    }
                    opts.add(new BotWorth.Opt(2040000 + rnd.nextInt(900), 1000L * (1 + rnd.nextInt(2000)), new int[]{10, 30, 60, 100}[rnd.nextInt(4)], gain));
                }
                scrolls.put(id, opts);
            }
            BotWorth.Data cached = data(scrolls, true);
            BotWorth.Data plain = data(scrolls, false);
            for (int i = 0; i < 400; i++) {
                int id = 1 + rnd.nextInt(8);
                String stat = STATS[rnd.nextInt(STATS.length)];
                long clean = 1 + rnd.nextInt(5) * 40_000L + rnd.nextInt(3);
                int tuc = rnd.nextInt(8);
                List<BotWorth.Best> want = BotWorth.tracksUncached(plain, id, stat, clean, tuc);
                assertEquals(want, BotWorth.tracks(cached, id, stat, clean, tuc));
                assertEquals(want, BotWorth.tracks(cached, id, stat, clean, tuc));
                assertEquals(want, BotWorth.tracks(plain, id, stat, clean, tuc));
            }
        }
    }

    @Test
    void aChangedPriceOrCleanValueIsNotServedFromTheCache() {
        Map<Integer, List<BotWorth.Opt>> scrolls = Map.of(1, List.of(new BotWorth.Opt(2040001, 5000, 60, Map.of("PAD", 2))));
        BotWorth.Data d = data(scrolls, true);
        List<BotWorth.Best> a = BotWorth.tracks(d, 1, "PAD", 100_000, 2);
        assertSame(a, BotWorth.tracks(d, 1, "PAD", 100_000, 2));
        List<BotWorth.Best> b = BotWorth.tracks(d, 1, "PAD", 200_000, 2);
        assertNotEquals(a, b);
        assertEquals(BotWorth.tracksUncached(d, 1, "PAD", 200_000, 2), b);
        BotWorth.Data other = data(Map.of(1, List.of(new BotWorth.Opt(2040001, 9000, 60, Map.of("PAD", 2)))), true);
        assertEquals(BotWorth.tracksUncached(other, 1, "PAD", 100_000, 2), BotWorth.tracks(other, 1, "PAD", 100_000, 2));
    }

    @Test
    void microMeasure() {
        List<BotWorth.Opt> opts = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            opts.add(new BotWorth.Opt(2040000 + i, 10_000L * (i + 1), new int[]{10, 30, 60, 100}[i % 4], Map.of(i % 2 == 0 ? "PAD" : "ACC", 1 + i % 3)));
        }
        BotWorth.Data d = data(Map.of(1, opts), true);
        int n = 300_000;
        long sink = 0;
        for (int i = 0; i < n; i++) {
            sink += BotWorth.tracksUncached(d, 1, "PAD", 100_000, 3).size() + BotWorth.tracks(d, 1, "PAD", 100_000, 3).size();
        }
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += BotWorth.tracksUncached(d, 1, "PAD", 100_000, 3).size();
        }
        long t1 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += BotWorth.tracks(d, 1, "PAD", 100_000, 3).size();
        }
        long t2 = System.nanoTime();
        System.out.println("TRACKS-MICRO uncached " + (t1 - t0) / n + " ns, cached " + (t2 - t1) / n + " ns per call, 12 scrolls (" + sink + ")");
    }
}
