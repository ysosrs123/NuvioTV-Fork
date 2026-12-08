package com.nuvio.tv.core.player

/** Arc's own memory caches give back what is already past its freshness limit, for a paused small box short of memory. */
object PausedCacheRelease {
    /**
     * Drops the entries of [map] stored more than [ttlMs] before [nowMs], the ones a read would no longer use;
     * returns how many went. Holds the map's own lock, as a synchronized map wants for iterating.
     */
    fun <K, V> dropOlderThan(map: MutableMap<K, V>, nowMs: Long, ttlMs: Long, storedAtMs: (V) -> Long): Int =
        synchronized(map) {
            val iterator = map.values.iterator()
            var dropped = 0
            while (iterator.hasNext()) {
                if (nowMs - storedAtMs(iterator.next()) > ttlMs) {
                    iterator.remove()
                    dropped++
                }
            }
            dropped
        }
}
