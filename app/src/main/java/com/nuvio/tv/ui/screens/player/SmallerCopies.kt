package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.debrid.DirectDebridPlayableResult
import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.share.HomeNetwork
import com.nuvio.tv.core.share.ShareCapacity
import com.nuvio.tv.core.share.ShareConnection
import com.nuvio.tv.core.share.ShareSource
import com.nuvio.tv.core.share.ShareTracks
import com.nuvio.tv.core.share.ShareVerdict
import com.nuvio.tv.core.streamrules.Readiness
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.StreamFlag
import com.nuvio.tv.core.streamrules.StreamReader
import com.nuvio.tv.core.streamrules.StreamTraits
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.stream.SourceCard
import kotlinx.coroutines.withTimeoutOrNull

/** A smaller copy of the film that plays on the TV, for the other device. */
internal class SmallerCopy(val stream: Stream, val card: SourceCard?, val sizeBytes: Long) {
    val key: String get() = stream.stableKey()
}

/** Picks a few smaller copies out of the sources the player has found, without asking any service. */
internal object SmallerCopies {
    const val MOST = 5
    private const val SMALLEST_BYTES = 200_000_000L
    /** Of the TV's file. A little smaller is no help. */
    private const val CLEARLY_SMALLER = 0.8
    /** From one copy to the next, so that the list isn't five times the same. */
    private const val STEP = 1.6
    private const val HD = 720
    private val BAD = setOf(SourceType.CAM, SourceType.TELESYNC, SourceType.SCREENER)
    private val UNFIT = setOf(StreamFlag.SAMPLE, StreamFlag.THREE_D, StreamFlag.DISC_IMAGE)
    private val NOT_A_LANGUAGE = setOf("multi", "unknown")

    /** Smallest first. [soundLanguage] is the one heard on the TV: a copy that names only others is left out. */
    fun among(streams: List<Stream>, tvBytes: Long?, soundLanguage: String?): List<SmallerCopy> {
        if (tvBytes == null || tvBytes <= 0) return emptyList()
        val most = (tvBytes * CLEARLY_SMALLER).toLong()
        val language = ShareTracks.language(soundLanguage)
        val fit = streams.filter(::canGoOut).mapNotNull { stream ->
            val traits = StreamReader.read(stream)
            val size = traits.sizeBytes?.takeIf { it in SMALLEST_BYTES..most } ?: return@mapNotNull null
            if (traits.readiness == Readiness.NEEDS_DOWNLOAD || traits.source in BAD || traits.flags.any { it in UNFIT } || !speaks(traits, language)) return@mapNotNull null
            Found(stream, traits, size)
        }.sortedBy { it.size }
        val sharp = fit.filter { (it.traits.resolution ?: HD) >= HD }.ifEmpty { fit }
        val spread = ArrayList<Found>()
        sharp.forEach { next ->
            val last = spread.lastOrNull()
            when {
                last == null || next.size >= last.size * STEP -> spread += next
                !last.ready && next.ready -> spread[spread.lastIndex] = next
            }
        }
        return spread.take(MOST).map { SmallerCopy(it.stream, SourceCard.of(it.stream, it.traits), it.size) }
    }

    /** The best copy the connection carries next to the TV's film, else the smallest. */
    fun firstChoice(copies: List<SmallerCopy>, tvBytes: Long?, durationMillis: Long, connection: ShareConnection): Int {
        val tv = ShareCapacity.bitrate(tvBytes, durationMillis) ?: 0
        return copies.indexOfLast { copy ->
            ShareCapacity.bitrate(copy.sizeBytes, durationMillis)?.let { ShareCapacity.verdict(it, tv, connection) == ShareVerdict.FINE } == true
        }.coerceAtLeast(0)
    }

    private class Found(val stream: Stream, val traits: StreamTraits, val size: Long) {
        val ready = traits.readiness == Readiness.READY
    }

    private fun speaks(traits: StreamTraits, language: String?): Boolean {
        val named = (traits.languages + traits.flagLanguages - NOT_A_LANGUAGE).mapNotNull(ShareTracks::language)
        return language == null || named.isEmpty() || language in named
    }

    /** One plain file from the network, or a debrid copy. A media server's versions, Usenet and plain torrents stay on the TV. */
    private fun canGoOut(stream: Stream): Boolean {
        if (stream.serverTarget != null || stream.isUsenet() || stream.isExternal() || stream.isYouTube() || !stream.behaviorHints?.clearKeys.isNullOrBlank()) return false
        val url = stream.getStreamUrl() ?: return SourceCard.knownReady(stream)
        return filmCanBeShared(url, null, encrypted = false, inParts = false) && !HomeNetwork.isInsideBox(url)
    }

    /**
     * The address of [stream]; a debrid copy is asked for here, like one picked to play. Needs no player, since a copy is
     * renewed long after it has closed. Null when it can't be had.
     */
    suspend fun open(stream: Stream, season: Int?, episode: Int?, resolver: DirectDebridResolver, again: Boolean = false): ShareSource? {
        val ready = if (!stream.getStreamUrl().isNullOrBlank()) stream else withTimeoutOrNull(OPENING_MILLIS) {
            (resolver.resolveToPlayableStream(stream, season, episode, forceRefresh = again) as? DirectDebridPlayableResult.Success)?.stream
        }
        val url = ready?.getStreamUrl()?.takeIf { filmCanBeShared(it, null, encrypted = false, inParts = false) && !HomeNetwork.isInsideBox(it) } ?: return null
        return ShareSource(url, PlayerMediaSourceFactory.sanitizeHeaders(ready.behaviorHints?.proxyHeaders?.request))
    }

    private const val OPENING_MILLIS = 60_000L
}
