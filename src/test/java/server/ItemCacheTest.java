package server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemCacheTest {
    @Test
    void behavesLikeAHashMapForNullsAndAbsentKeys() {
        ItemCache<Integer, String> c = new ItemCache<>();
        assertFalse(c.containsKey(1));
        assertNull(c.get(1));
        c.put(1, null);
        assertTrue(c.containsKey(1));
        assertNull(c.get(1));
        c.put(2, "a");
        assertEquals("a", c.get(2));
        assertEquals("b", c.computeIfAbsent(3, k -> "b"));
        assertEquals("a", c.computeIfAbsent(2, k -> "x"));
        assertNull(c.computeIfAbsent(4, k -> null));
        assertFalse(c.containsKey(4));
        assertEquals(3, c.size());
    }

    @Test
    void manyWritersLoseNothing() throws Exception {
        ItemCache<Integer, Integer> c = new ItemCache<>();
        int threads = 8, per = 40_000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int base = t;
            fs.add(pool.submit(() -> {
                go.await();
                for (int i = 0; i < per; i++) {
                    int k = i * threads + base;
                    c.put(k, k % 7 == 0 ? null : k); // 8 writers on disjoint keys, with resizes underway
                    c.get(i);
                }
                return null;
            }));
        }
        go.countDown();
        for (Future<?> f : fs) {
            f.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(threads * per, c.size());
        for (int k = 0; k < threads * per; k++) {
            assertTrue(c.containsKey(k), "lost " + k);
            assertEquals(k % 7 == 0 ? null : k, c.get(k));
        }
    }

    @Test
    void providerAnswersTheSameFromManyThreadsAsFromOne() throws Exception {
        server.bot.BotSim.initOnce();
        try (server.bot.BotSim keepConfig = new server.bot.BotSim(100020000, new java.awt.Point(0, 215), new java.awt.Point(0, 215))) {
            providerRun();
        }
    }

    private static void providerRun() throws Exception {
        ItemInformationProvider ip = ItemInformationProvider.getInstance();
        int[] ids = {1002000, 1302000, 2000000, 2000001, 2040000, 2070000, 4000000, 4000001, 1040002, 1072001, 5000000, 3010000, 9999999};
        List<String> alone = new ArrayList<>();
        for (int id : ids) {
            alone.add(read(ip, id));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<List<String>>> fs = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            fs.add(pool.submit(() -> {
                List<String> out = new ArrayList<>();
                for (int id : ids) {
                    out.add(read(ItemInformationProvider.getInstance(), id));
                }
                return out;
            }));
        }
        for (Future<List<String>> f : fs) {
            assertEquals(alone, f.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();
    }

    private static String read(ItemInformationProvider ip, int id) {
        return ip.getSlotMax(null, id) + "/" + ip.isPickupRestricted(id) + "/" + ip.isUntradeableRestricted(id) + "/" + ip.getWholePrice(id);
    }
}
