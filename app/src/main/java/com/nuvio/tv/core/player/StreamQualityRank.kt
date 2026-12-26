package com.nuvio.tv.core.player

import android.os.SystemClock
import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamVisualTag
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.player.SourceFailoverSelection

/**
 * Deterministic quality ranking for auto-select (TRaSH-aligned), using the
 * same fact extraction as the Direct Debrid list (DirectDebridStreamFilter) so
 * one preferences object drives the list and the auto-pick across all sources.
 *
 * Order: resolution -> quality -> preferred release group -> visual tags ->
 * audio tags -> channels -> encode -> size (desc) -> container. Ties keep
 * incoming order (stable sort).
 *
 * Streams matching an excluded preference are dropped first; if that empties
 * the pool, ranking falls back to the unfiltered candidates. Required/floor
 * filters and the user's list sort profile are not applied here.
 */
object StreamQualityRank {

    private val CONTAINER_MKV = Regex("\\.mkv\\b|\\bmkv\\b", RegexOption.IGNORE_CASE)
    private val DEFAULT_PREFERENCES = DebridStreamPreferences()

    /** Stable, deterministic best-first ordering of the given streams. */
    fun rank(
        streams: List<Stream>,
        preferences: DebridStreamPreferences? = null
    ): List<Stream> {
        if (streams.size <= 1) return streams
        val effective = preferences ?: DEFAULT_PREFERENCES
        // Times the three cost centres separately: fact extraction, the exclusion
        // filter, and the sort. Logging only.
        val rankT0 = SystemClock.elapsedRealtime()
        val facts = streams.map { DirectDebridStreamFilter.factsFor(it, effective) }
        val rankFactsMs = SystemClock.elapsedRealtime() - rankT0
        val pool = streams.indices.filter {
            DirectDebridStreamFilter.passesExclusionFilters(facts[it], effective)
        }.ifEmpty { streams.indices.toList() }
        val rankFilterMs = SystemClock.elapsedRealtime() - rankT0 - rankFactsMs
        val containers = IntArray(streams.size)
        pool.forEach { containers[it] = containerScore(streams[it]) }
        val sorted = pool.sortedWith(bestFirst({ facts[it] }, { containers[it] }))
        val order = preferInstantCopy(sorted, streams) { top, copy -> sameRelease(facts[top], facts[copy]) }
        val ranked = order.map(streams::get)
        val rankSortMs = SystemClock.elapsedRealtime() - rankT0 - rankFactsMs - rankFilterMs
        android.util.Log.i(
            "StreamQualityRank",
            "R1_SPLIT in=${streams.size} pool=${pool.size} " +
                "facts=${rankFactsMs}ms filter=${rankFilterMs}ms sort=${rankSortMs}ms " +
                "total=${SystemClock.elapsedRealtime() - rankT0}ms"
        )
        logPick(order, sorted.firstOrNull() != order.firstOrNull(), streams, facts, containers)
        return ranked
    }

    /**
     * Serves [rank] and [StreamListOrder.firstShown]: a built-in Usenet release on top gives way to a debrid or
     * add-on copy of the same release, because that copy starts at once while Usenet still has to fetch the NZB
     * and may find articles gone.
     */
    internal fun preferInstantCopy(
        order: List<Int>,
        streams: List<Stream>,
        sameRelease: (top: Int, copy: Int) -> Boolean
    ): List<Int> {
        val top = order.firstOrNull() ?: return order
        if (!streams[top].isUsenet()) return order
        val copy = order.firstOrNull { startsAtOnce(streams[it]) && sameRelease(top, it) } ?: return order
        return listOf(copy) + order.filter { it != copy }
    }

    private val LOW_QUALITY = setOf(
        DebridStreamQuality.CAM, DebridStreamQuality.TS, DebridStreamQuality.TC, DebridStreamQuality.SCR
    )

    /** The same release, by group and the facts that rank it. */
    fun sameRelease(a: Stream, b: Stream, preferences: DebridStreamPreferences? = null): Boolean {
        val effective = preferences ?: DEFAULT_PREFERENCES
        return sameRelease(DirectDebridStreamFilter.factsFor(a, effective), DirectDebridStreamFilter.factsFor(b, effective))
    }

    /** A copy that may replace [failed] on its own: not excluded by the preferences, and no CAM, TS, TC or SCR for a better release. */
    fun fallbackAcceptable(failed: Stream, copy: Stream, preferences: DebridStreamPreferences? = null): Boolean {
        val effective = preferences ?: DEFAULT_PREFERENCES
        val facts = DirectDebridStreamFilter.factsFor(copy, effective)
        if (!DirectDebridStreamFilter.passesExclusionFilters(facts, effective)) return false
        return facts.quality !in LOW_QUALITY || DirectDebridStreamFilter.factsFor(failed, effective).quality in LOW_QUALITY
    }

    /** Lower is better, by the preferences' resolution order. */
    fun resolutionRank(stream: Stream, preferences: DebridStreamPreferences? = null): Int =
        DirectDebridStreamFilter.factsFor(stream, preferences ?: DEFAULT_PREFERENCES).resolutionRank

    private val UNCACHED_MARK = Regex("""⬇|⏳|\bdownload\b|\buncached\b|not cached""",RegexOption.IGNORE_CASE)

    /** A cached debrid link, a direct http(s) link or a media server version; never a torrent or an uncached entry. */
    internal fun startsAtOnce(stream: Stream): Boolean =
        SourceFailoverSelection.isAutoFailoverPlayable(stream, null, null) &&
            stream.clientResolve?.isCached != false &&
            !UNCACHED_MARK.containsMatchIn(stream.name?.lineSequence()?.firstOrNull().orEmpty()) &&
            !StreamChoice.needsDownload(stream)

    /**
     * Group, resolution, quality, encode and Dolby Vision (or HDR when neither has it). Sources word the same release
     * differently ("DV|HDR10" against "DV HDR"), so the finer visual and audio tags are left out.
     */
    private fun sameRelease(a: DirectDebridStreamFilter.StreamFacts, b: DirectDebridStreamFilter.StreamFacts): Boolean {
        if (a.releaseGroup.isBlank() || !a.releaseGroup.equals(b.releaseGroup, ignoreCase = true)) return false
        if (a.resolutionRank != b.resolutionRank || a.qualityRank != b.qualityRank || a.encodeRank != b.encodeRank) return false
        val dv = DebridStreamVisualTag.DV
        if ((dv in a.visualTags) != (dv in b.visualTags)) return false
        val hdr = DebridStreamVisualTag.HDR
        return dv in a.visualTags || (hdr in a.visualTags) == (hdr in b.visualTags)
    }

    /** Why the pick won: against the best source of the other kind (Usenet or not) when there is one. */
    private fun logPick(
        order: List<Int>,
        instantCopy: Boolean,
        streams: List<Stream>,
        facts: List<DirectDebridStreamFilter.StreamFacts>,
        containers: IntArray
    ) {
        val winner = order.firstOrNull() ?: return
        val usenet = streams[winner].isUsenet()
        val other = order.drop(1).firstOrNull { streams[it].isUsenet() != usenet } ?: order.getOrNull(1) ?: return
        val reason = if (instantCopy) "instant-copy" else decidedBy(facts[winner], facts[other], containers[winner], containers[other])
        val won = describe(streams[winner], facts[winner])
        val runnerUp = describe(streams[other], facts[other])
        com.nuvio.tv.data.repository.ArcStreamPicks.note(reason, won, runnerUp)
        runCatching {
            android.util.Log.i("StreamQualityRank", "R1_PICK winner=$won runnerUp=$runnerUp decidedBy=$reason")
        }
    }

    internal fun decidedBy(
        a: DirectDebridStreamFilter.StreamFacts,
        b: DirectDebridStreamFilter.StreamFacts,
        containerA: Int,
        containerB: Int
    ): String = when {
        a.resolutionRank != b.resolutionRank -> "resolution(${a.resolutionRank}<${b.resolutionRank})"
        a.qualityRank != b.qualityRank -> "quality(${a.qualityRank}<${b.qualityRank})"
        a.groupRank != b.groupRank -> "group(${a.groupRank}<${b.groupRank})"
        a.visualRank != b.visualRank -> "visual(${a.visualRank}<${b.visualRank})"
        a.audioRank != b.audioRank -> "audio(${a.audioRank}<${b.audioRank})"
        a.channelRank != b.channelRank -> "channels(${a.channelRank}<${b.channelRank})"
        a.encodeRank != b.encodeRank -> "encode(${a.encodeRank}<${b.encodeRank})"
        (a.size ?: -1L) != (b.size ?: -1L) -> "size(${a.size ?: -1}>${b.size ?: -1})"
        containerA != containerB -> "container"
        else -> "order"
    }

    private fun describe(stream: Stream, facts: DirectDebridStreamFilter.StreamFacts): String {
        val kind = if (stream.isUsenet()) "usenet" else "addon"
        val label = (stream.title?.lineSequence()?.firstOrNull() ?: stream.name.orEmpty()).take(90)
        return "[$kind ${stream.addonName.take(30)} \"$label\" grp=${facts.releaseGroup} " +
            "res=${facts.resolutionRank} q=${facts.qualityRank} g=${facts.groupRank} v=${facts.visualRank} " +
            "a=${facts.audioRank} ch=${facts.channelRank} enc=${facts.encodeRank} size=${facts.size ?: -1}]"
    }

    /**
     * The same order for a whole list, as indices into [streams], with the streams the preferences exclude
     * reported apart instead of dropped.
     */
    fun order(
        streams: List<Stream>,
        preferences: DebridStreamPreferences? = null
    ): StreamOrder = ordered(streams, preferences) { facts ->
        val containers = streams.map(::containerScore)
        bestFirst({ facts[it] }, { containers[it] })
    }

    /**
     * The same shape as [order], but ranked by resolution first (highest first) and size second
     * (largest first). Streams with no known size sort after sized streams at the same resolution;
     * equal resolution and size keep the incoming order because [sortedWith] is stable.
     */
    fun orderByResolutionThenSize(
        streams: List<Stream>,
        preferences: DebridStreamPreferences? = null
    ): StreamOrder = ordered(streams, preferences) { facts ->
        compareBy<Int> { facts[it].resolutionRank }
            .thenByDescending { facts[it].size ?: -1L }
    }

    /**
     * Resolves the preferences, computes every fact once and reports the excluded indices; [comparator]
     * builds the ordering over those facts.
     */
    private fun ordered(
        streams: List<Stream>,
        preferences: DebridStreamPreferences?,
        comparator: (List<DirectDebridStreamFilter.StreamFacts>) -> Comparator<Int>
    ): StreamOrder {
        val effective = preferences ?: DEFAULT_PREFERENCES
        val facts = streams.map { DirectDebridStreamFilter.factsFor(it, effective) }
        val excluded = streams.indices.filterTo(HashSet()) {
            !DirectDebridStreamFilter.passesExclusionFilters(facts[it], effective)
        }
        return StreamOrder(streams.indices.sortedWith(comparator(facts)), excluded)
    }

    data class StreamOrder(val bestFirst: List<Int>, val excluded: Set<Int>)

    private fun <T> bestFirst(
        facts: (T) -> DirectDebridStreamFilter.StreamFacts,
        container: (T) -> Int
    ): Comparator<T> =
        compareBy<T> { facts(it).resolutionRank }
            .thenBy { facts(it).qualityRank }
            .thenBy { facts(it).groupRank }
            .thenBy { facts(it).visualRank }
            .thenBy { facts(it).audioRank }
            .thenBy { facts(it).channelRank }
            .thenBy { facts(it).encodeRank }
            .thenByDescending { facts(it).size ?: -1L }
            .thenByDescending { container(it) }

    internal fun containerScore(stream: Stream): Int {
        val text = listOfNotNull(
            stream.behaviorHints?.filename,
            stream.getStreamUrl(),
            stream.name,
            stream.title,
            stream.description
        ).joinToString(" ")
        return if (CONTAINER_MKV.containsMatchIn(text)) 1 else 0
    }
}
