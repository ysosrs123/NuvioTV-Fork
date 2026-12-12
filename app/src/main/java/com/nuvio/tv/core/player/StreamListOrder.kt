package com.nuvio.tv.core.player

import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.Stream

/**
 * "Best quality first" / "Resolution, then size" for the stream list: the ranking worked out once for every link
 * that arrived, then applied to whichever view is shown (All, or one source). Links the Quality rules exclude
 * are left out; a view made only of excluded links shows them all, ranked, the way auto-play falls back.
 */
class StreamListOrder private constructor(
    val sort: StreamListSort,
    private val position: Map<String, Int>,
    private val excluded: Set<String>,
    private val keyOf: (Stream) -> String
) {
    fun apply(streams: List<Stream>): List<Stream> {
        val keyed = streams.map { it to keyOf(it) }
        val kept = keyed.filter { (_, key) -> key !in excluded }.ifEmpty { keyed }
        return kept.sortedBy { (_, key) -> position[key] ?: Int.MAX_VALUE }.map { it.first }
    }

    fun covers(streams: List<Stream>): Boolean = streams.all { keyOf(it) in position }

    companion object {
        fun of(
            streams: List<Stream>,
            preferences: DebridStreamPreferences?,
            sort: StreamListSort = StreamListSort.BEST_QUALITY_FIRST,
            keyOf: (Stream) -> String
        ): StreamListOrder {
            val order = ranking(streams, preferences, sort)
            val position = HashMap<String, Int>(streams.size * 2)
            order.bestFirst.forEachIndexed { rank, index -> position.putIfAbsent(keyOf(streams[index]), rank) }
            val excluded = order.excluded.mapTo(HashSet()) { keyOf(streams[it]) }
            return StreamListOrder(sort, position, excluded, keyOf)
        }

        /**
         * The stream auto-play picks first under [sort]: the best-first stream the Quality rules keep, or the
         * best ranked one when they exclude every stream, as [apply] does, except that a Usenet top gives way
         * to an instant copy of the same release. Source order shows the incoming order, so nothing is ranked.
         */
        fun firstShown(
            streams: List<Stream>,
            preferences: DebridStreamPreferences?,
            sort: StreamListSort
        ): Stream? {
            if (sort == StreamListSort.SOURCE_ORDER) return streams.firstOrNull()
            if (streams.isEmpty()) return null
            val order = ranking(streams, preferences, sort)
            val pool = order.bestFirst.filter { it !in order.excluded }.ifEmpty { order.bestFirst }
            val picked = StreamQualityRank.preferInstantCopy(pool, streams) { top, copy ->
                StreamQualityRank.sameRelease(streams[top], streams[copy], preferences)
            }
            return picked.firstOrNull()?.let(streams::get)
        }

        private fun ranking(
            streams: List<Stream>,
            preferences: DebridStreamPreferences?,
            sort: StreamListSort
        ): StreamQualityRank.StreamOrder = if (sort == StreamListSort.RESOLUTION_THEN_SIZE) {
            StreamQualityRank.orderByResolutionThenSize(streams, preferences)
        } else {
            StreamQualityRank.order(streams, preferences)
        }
    }
}
