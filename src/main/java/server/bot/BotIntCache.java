package server.bot;

import java.util.function.IntFunction;

/** BotCache.get for an int key: a hit boxes nothing and takes no lock. Copy-on-write, for caches that fill once (WZ data by mob id). */
public final class BotIntCache<V> {
    private record Table(int[] keys, Object[] vals, int size) {
    }

    private volatile Table table = new Table(new int[64], new Object[64], 0);

    @SuppressWarnings("unchecked")
    public V get(int key, IntFunction<? extends V> make) {
        Object v = find(table, key);
        return v != null ? (V) v : put(key, make);
    }

    private static Object find(Table t, int key) {
        int mask = t.keys.length - 1;
        for (int i = slot(key, mask); ; i = i + 1 & mask) {
            Object v = t.vals[i];
            if (v == null || t.keys[i] == key) {
                return v;
            }
        }
    }

    private static int slot(int key, int mask) {
        return key * 0x9E3779B1 >>> 16 & mask;
    }

    @SuppressWarnings("unchecked")
    private synchronized V put(int key, IntFunction<? extends V> make) {
        Table t = table;
        Object old = find(t, key);
        if (old != null) {
            return (V) old;
        }
        V made = make.apply(key);
        if (made == null) {
            return null; // like computeIfAbsent: nothing kept
        }
        int cap = (t.size + 1) * 2 > t.keys.length ? t.keys.length * 2 : t.keys.length;
        int[] keys = new int[cap];
        Object[] vals = new Object[cap];
        for (int i = 0; i < t.keys.length; i++) {
            if (t.vals[i] != null) {
                place(keys, vals, t.keys[i], t.vals[i]);
            }
        }
        place(keys, vals, key, made);
        table = new Table(keys, vals, t.size + 1);
        return made;
    }

    private static void place(int[] keys, Object[] vals, int key, Object val) {
        int mask = keys.length - 1;
        int i = slot(key, mask);
        while (vals[i] != null) {
            i = i + 1 & mask;
        }
        keys[i] = key;
        vals[i] = val;
    }
}
