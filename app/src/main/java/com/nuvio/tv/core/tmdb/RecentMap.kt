package com.nuvio.tv.core.tmdb

import com.nuvio.tv.domain.model.ContentType

/** Keeps the entries used last, up to [max] of them and [maxWeight] in all; the newest always stays. Any thread. */
internal class RecentMap<K : Any, V : Any>(
    private val max: Int,
    private val maxWeight: Int = Int.MAX_VALUE,
    private val weigh: (V) -> Int = { 0 }
) {
    private val entries = LinkedHashMap<K, V>(16, 0.75f, true)
    private var weight = 0

    @Synchronized operator fun get(key: K): V? = entries[key]

    @Synchronized operator fun set(key: K, value: V) {
        entries.put(key, value)?.let { weight -= weigh(it) }
        weight += weigh(value)
        val oldest = entries.entries.iterator()
        while (entries.size > 1 && (entries.size > max || weight > maxWeight)) {
            weight -= weigh(oldest.next().value)
            oldest.remove()
        }
    }

    @Synchronized fun firstOrNull(matches: (K) -> Boolean): V? = entries.entries.firstOrNull { matches(it.key) }?.value
}

/** Titles whose full TMDB details stay in memory, and the people in them: a long series lists hundreds. */
internal const val ENRICHMENTS_KEPT = 96
internal const val ENRICHMENT_PEOPLE_KEPT = 8_000

/** The type the details page asks TMDB with; null when the page takes it from the add-on's answer. */
internal fun tmdbDetailsType(apiType: String?): ContentType? = when (apiType?.trim()?.lowercase()) {
    "movie", "film" -> ContentType.MOVIE
    "series", "tv", "show", "tvshow", "anime" -> ContentType.SERIES
    else -> null
}
