package com.nuvio.tv.core.image

import coil3.memory.MemoryCache
import com.nuvio.tv.data.repository.OpenFilesGuard

/** Keep full-size heroes from evicting hundreds of small posters during a long browse.
 * Both LRUs share the existing total budget; no extra bitmap references are retained here.
 *
 * [folderPosterCap] > 0 (boxes up to 3.2 GB, so 3 GB boxes are covered): posters a collection folder adds on top of Home's are kept to that
 * many while the folder is open and let go when it closes. Each holds a hardware picture with open handles, and
 * folder and Home posters together reached a thousand picture buffers on a small TV.
 */
class ArtworkMemoryCache(
    bytes: Long,
    private val undatedLimitMs: () -> Long = { posterMemoryLimitMs(PosterUpdates.interval) },
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val storedBefore: () -> Long = { PosterUpdates.memoryStoredBefore() },
    private val folderPosterCap: Int = 0,
) : MemoryCache {
    private val lock = Any()
    private val folderAdded = LinkedHashSet<MemoryCache.Key>()
    private var foldersOpen = 0
    private val small = MemoryCache.Builder().maxSizeBytes(bytes - largeBudget(bytes)).build()
    private val large = MemoryCache.Builder().maxSizeBytes(largeBudget(bytes)).build()
    override val initialMaxSize = bytes
    override var maxSize: Long
        get() = synchronized(lock) { small.maxSize + large.maxSize }
        set(value) = synchronized(lock) {
            require(value >= 0)
            small.maxSize = value - largeBudget(value)
            large.maxSize = largeBudget(value)
        }
    val posterMaxSize: Long get() = synchronized(lock) { small.maxSize }
    override val size: Long get() = synchronized(lock) { small.size + large.size }
    override val keys: Set<MemoryCache.Key> get() = synchronized(lock) { small.keys + large.keys }
    override fun get(key: MemoryCache.Key): MemoryCache.Value? = synchronized(lock) {
        val value = small[key] ?: large[key] ?: return@synchronized null
        val storedAt = value.extras[STORED_AT] as? Long
        if (storedAt != null && (now() - storedAt >= undatedLimitMs() || storedAt < storedBefore())) {
            small.remove(key)
            large.remove(key)
            null
        } else {
            value
        }
    }
    override fun set(key: MemoryCache.Key, value: MemoryCache.Value) = synchronized(lock) {
        // Each cached picture can hold an open handle: with too many open, half of the posters are let go.
        if (OpenFilesGuard.isHigh()) small.trimToSize(small.size / 2)
        // Art from hosts that may change it under the same address goes back to the disk rules after a while.
        val entry = if (imageHost(key.key) != null && !isImmutableArtworkUrl(key.key)) {
            MemoryCache.Value(value.image, value.extras + (STORED_AT to now()))
        } else {
            value
        }
        // Remove the other variant if Coil upgrades the image behind a common URL key.
        if (entry.image.size <= 1024 * 1024) {
            large.remove(key)
            val isNew = small[key] == null
            small[key] = entry
            if (isNew && foldersOpen > 0 && folderPosterCap > 0) keepFolderPostersWithinCap(key)
        } else {
            small.remove(key)
            large[key] = entry
        }
    }
    override fun remove(key: MemoryCache.Key): Boolean = synchronized(lock) {
        val removedSmall = small.remove(key)
        large.remove(key) || removedSmall
    }
    override fun trimToSize(size: Long) = synchronized(lock) {
        require(size >= 0)
        small.trimToSize(size - largeBudget(size))
        large.trimToSize(largeBudget(size))
    }
    override fun clear() = synchronized(lock) { small.clear(); large.clear(); folderAdded.clear() }

    fun folderOpened() = synchronized(lock) { foldersOpen++ }

    fun folderClosed() = synchronized(lock) {
        if (foldersOpen > 0) foldersOpen--
        if (foldersOpen == 0) {
            folderAdded.forEach { small.remove(it) }
            folderAdded.clear()
        }
    }

    internal val folderPosterCount: Int get() = synchronized(lock) { folderAdded.size }

    private fun keepFolderPostersWithinCap(added: MemoryCache.Key) {
        folderAdded += added
        if (folderAdded.size <= folderPosterCap) return
        // Keys the cache let go already go first; removing them again costs nothing.
        val oldest = folderAdded.iterator()
        while (folderAdded.size > folderPosterCap && oldest.hasNext()) {
            val key = oldest.next()
            oldest.remove()
            small.remove(key)
        }
    }

    companion object {
        /** Posters a folder may add: a few screens of its grid, well below the handle limits of small TVs. */
        const val FOLDER_POSTER_CAP = 120
        private const val STORED_AT = "nuvio#stored_at"
        // Retain one 1080p hero on smaller heaps without taking more than half
        // their budget. Larger heaps reserve three quarters for small artwork.
        private fun largeBudget(total: Long) = maxOf(total / 4, minOf(8L * 1024 * 1024, total / 2))
    }
}
