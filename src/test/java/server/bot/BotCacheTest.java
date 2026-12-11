package server.bot;

import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The lock-free lookups give exactly what the old scans and computeIfAbsent calls gave. */
class BotCacheTest {
    @Test
    void getMakesOnceLikeComputeIfAbsent() {
        Map<Integer, int[]> a = new ConcurrentHashMap<>();
        Map<Integer, int[]> b = new ConcurrentHashMap<>();
        AtomicInteger made = new AtomicInteger();
        for (int round = 0; round < 3; round++) {
            for (int k = 0; k < 500; k++) {
                int key = k * 7 % 211;
                int[] x = BotCache.get(a, key, i -> {
                    made.incrementAndGet();
                    return new int[]{i};
                });
                int[] y = b.computeIfAbsent(key, i -> new int[]{i});
                assertEquals(y[0], x[0]);
                assertEquals(x, BotCache.get(a, key, i -> new int[]{-1}), "a second look-up returns the stored value");
            }
        }
        assertEquals(211, made.get());
        assertEquals(b.keySet(), a.keySet());
    }

    @Test
    void nullMakerStoresNothing() {
        Map<Integer, String> m = new HashMap<>();
        assertNull(BotCache.get(m, 1, k -> null));
        assertEquals(0, m.size());
    }

    @Test
    void bySlotEqualsGetItemPerSlot() {
        Inventory inv = new Inventory(null, InventoryType.USE, (byte) 96);
        int[] slots = {1, 2, 5, 17, 40, 95, 96};
        for (int s : slots) {
            Item it = new Item(2000000 + s, (short) s, (short) (s + 1));
            inv.addItemFromDB(it);
        }
        Item[] by = inv.bySlot();
        assertEquals(97, by.length);
        for (short s = 1; s <= inv.getSlotLimit(); s++) {
            assertEquals(inv.getItem(s), by[s], "slot " + s);
        }
        assertNull(by[0]);
    }

    @Test
    void intCacheMatchesComputeIfAbsent() {
        BotIntCache<int[]> a = new BotIntCache<>();
        Map<Integer, int[]> b = new ConcurrentHashMap<>();
        AtomicInteger made = new AtomicInteger();
        java.util.Random rnd = new java.util.Random(7);
        for (int n = 0; n < 20_000; n++) { // mob-id-like keys, negatives and zero, enough to grow the table many times
            int key = n % 5 == 0 ? rnd.nextInt() : n % 5 == 1 ? 0 : 100_100 + rnd.nextInt(3000) * 1000;
            int[] x = a.get(key, i -> {
                made.incrementAndGet();
                return new int[]{i};
            });
            int[] y = b.computeIfAbsent(key, i -> new int[]{i});
            assertEquals(y[0], x[0]);
            assertEquals(x, a.get(key, i -> new int[]{-1}), "a second look-up returns the stored value");
        }
        assertEquals(b.size(), made.get());
        assertNull(a.get(-77, i -> null));
        assertEquals(5, a.get(-77, i -> new int[]{5})[0], "a null make keeps nothing");
    }

    @Test
    void intCacheMakesOnceAcrossThreads() throws Exception {
        BotIntCache<Integer> c = new BotIntCache<>();
        AtomicInteger made = new AtomicInteger();
        Thread[] ts = new Thread[8];
        for (int t = 0; t < ts.length; t++) {
            ts[t] = new Thread(() -> {
                for (int k = 0; k < 5000; k++) {
                    int key = k;
                    assertEquals(key * 3, c.get(key, i -> {
                        made.incrementAndGet();
                        return i * 3;
                    }));
                }
            });
            ts[t].start();
        }
        for (Thread t : ts) {
            t.join();
        }
        assertEquals(5000, made.get());
    }
}
