package server;

import java.util.AbstractMap;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** The item caches' map: lock-free reads for the many threads that fill it (ticks, warm-up), and a null value ("known absent") is kept like a HashMap keeps it. */
final class ItemCache<K, V> extends AbstractMap<K, V> {
    private static final Object NONE = new Object();
    private final ConcurrentHashMap<K, Object> m = new ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    private static <V> V out(Object o) {
        return o == NONE ? null : (V) o;
    }

    @Override
    public V get(Object key) {
        return out(m.get(key));
    }

    @Override
    public boolean containsKey(Object key) {
        return m.containsKey(key);
    }

    @Override
    public V put(K key, V value) {
        return out(m.put(key, value == null ? NONE : value));
    }

    @Override
    public V remove(Object key) {
        return out(m.remove(key));
    }

    /** Not atomic: two threads may both compute, the first stored wins (the values are the same WZ data). */
    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> f) {
        Object cur = m.get(key);
        if (cur != null) {
            return out(cur);
        }
        V v = f.apply(key);
        if (v == null) {
            return null;
        }
        Object won = m.putIfAbsent(key, v);
        return won == null ? v : out(won);
    }

    @Override
    public int size() {
        return m.size();
    }

    @Override
    public void clear() {
        m.clear();
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        Map<K, V> copy = new HashMap<>();
        m.forEach((k, v) -> copy.put(k, out(v)));
        return Collections.unmodifiableMap(copy).entrySet();
    }
}
