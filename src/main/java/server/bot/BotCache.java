package server.bot;

import java.util.Map;
import java.util.function.Function;

/** A read-mostly cache lookup that takes no bin lock on a hit: computeIfAbsent locks the bin even when the key is there, and 14 tick threads share these maps. */
public final class BotCache {
    private BotCache() {
    }

    public static <K, V> V get(Map<K, V> cache, K key, Function<? super K, ? extends V> make) {
        V v = cache.get(key);
        return v != null ? v : cache.computeIfAbsent(key, make);
    }
}
