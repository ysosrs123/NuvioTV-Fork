package com.nuvio.tv.data.repository

import coil3.memory.MemoryCache
import java.lang.ref.WeakReference

/**
 * Cheap sizes of Arc's large in-memory holders, for crash and problem reports and the once-a-minute snapshot. Owners
 * keep their [Count] themselves; only weak references are held here, so nothing is kept alive for a report.
 */
object MemoryHolders {
    fun interface Count {
        fun value(): Int
    }

    @Volatile private var images: WeakReference<MemoryCache>? = null
    @Volatile private var homeRows: WeakReference<Count>? = null
    @Volatile private var homeItems: WeakReference<Count>? = null
    @Volatile private var sources: WeakReference<Count>? = null

    fun trackImages(cache: MemoryCache) {
        images = WeakReference(cache)
    }

    fun trackHome(rows: Count, items: Count) {
        homeRows = WeakReference(rows)
        homeItems = WeakReference(items)
    }

    fun trackSources(count: Count) {
        sources = WeakReference(count)
    }

    fun line(watched: Int?, progress: Int?): String? {
        val cache = images?.get()
        return format(
            imageBytes = cache?.let { runCatching { it.size }.getOrNull() },
            imageMaxBytes = cache?.let { runCatching { it.maxSize }.getOrNull() },
            homeRows = read(homeRows),
            homeItems = read(homeItems),
            sources = read(sources),
            watched = watched,
            progress = progress
        )
    }

    private fun read(ref: WeakReference<Count>?): Int? = ref?.get()?.let { runCatching { it.value() }.getOrNull() }

    internal fun format(
        imageBytes: Long?,
        imageMaxBytes: Long?,
        homeRows: Int?,
        homeItems: Int?,
        sources: Int?,
        watched: Int?,
        progress: Int?
    ): String? {
        val parts = buildList {
            if (imageBytes != null && imageBytes >= 0) {
                add("images ${imageBytes shr 20}" + (imageMaxBytes?.takeIf { it > 0 }?.let { " of ${it shr 20}" } ?: "") + " MB")
            }
            if (homeRows != null && homeRows >= 0) add("home rows $homeRows" + (homeItems?.takeIf { it >= 0 }?.let { " / $it items" } ?: ""))
            if (sources != null && sources >= 0) add("sources $sources")
            if (watched != null && watched >= 0) add("watched $watched")
            if (progress != null && progress >= 0) add("progress $progress")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
}
