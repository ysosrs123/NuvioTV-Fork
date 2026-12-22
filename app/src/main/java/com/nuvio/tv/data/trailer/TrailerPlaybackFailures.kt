package com.nuvio.tv.data.trailer

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Trailer links that failed in the player. Caches skip them and the screen that owns one looks it up again. */
object TrailerPlaybackFailures {
    private const val MAX_REMEMBERED = 200

    private const val REFUSED_TITLES_FOR_REST = 3

    private val lock = Any()
    private val titleByLink = boundedMap<String>()
    private val refusedTitles = boundedMap<Unit>()
    private val refusedInARow = mutableSetOf<String>()
    private var lastRefusalInRunMs: Long? = null

    private val failed: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val _events = MutableSharedFlow<String>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<String> = _events.asSharedFlow()

    /** [refused] is set when YouTube turned the video itself down, see [isYouTubeVideoRefusal]. */
    fun report(videoUrl: String, refused: Boolean = false, nowMs: Long = System.currentTimeMillis()) {
        if (videoUrl.isBlank()) return
        if (refused) noteRefusal(videoUrl, nowMs)
        if (failed.size >= MAX_REMEMBERED) failed.clear()
        failed.add(videoUrl)
        _events.tryEmit(videoUrl)
    }

    fun hasFailed(videoUrl: String): Boolean = videoUrl in failed

    /** Says which title a YouTube link was looked up for. A clip picked by hand has none. */
    internal fun noteYouTubeLink(videoUrl: String, titleId: String) = synchronized(lock) {
        titleByLink[videoUrl] = titleId
    }

    private fun noteRefusal(videoUrl: String, nowMs: Long) = synchronized(lock) {
        val titleId = titleByLink[videoUrl] ?: return@synchronized
        refusedTitles[titleId] = Unit
        if (refusedInARow.size < REFUSED_TITLES_FOR_REST) refusedInARow.add(titleId)
        if (refusedInARow.size >= REFUSED_TITLES_FOR_REST) lastRefusalInRunMs = nowMs
    }

    /** A trailer showed its first picture. One from YouTube means YouTube is handing out videos again. */
    fun reportPlayed(videoUrl: String) {
        if (!isYouTubeVideoLink(videoUrl)) return
        synchronized(lock) {
            titleByLink[videoUrl]?.let { refusedTitles.remove(it) }
            refusedInARow.clear()
            lastRefusalInRunMs = null
        }
    }

    internal fun wasRefused(videoUrl: String): Boolean = synchronized(lock) {
        videoUrl in failed && titleByLink[videoUrl]?.let { it in refusedTitles } == true
    }

    internal fun isTitleRefused(titleId: String): Boolean = synchronized(lock) { titleId in refusedTitles }

    /** True for [restMs] after YouTube refused the videos of several titles with none playing in between. */
    internal fun isRefusingEveryTitle(nowMs: Long, restMs: Long): Boolean = synchronized(lock) {
        lastRefusalInRunMs?.let { nowMs - it < restMs } == true
    }

    internal fun reset() = synchronized(lock) {
        titleByLink.clear()
        refusedTitles.clear()
        refusedInARow.clear()
        lastRefusalInRunMs = null
        failed.clear()
    }

    private fun <V> boundedMap(): MutableMap<String, V> = object : LinkedHashMap<String, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean = size > MAX_REMEMBERED
    }
}

private val CHUNK_START_REGEX = Regex("[?&]range=(\\d+)-")

internal fun isYouTubeVideoLink(url: String): Boolean =
    url.substringAfter("://").substringBefore('/').substringBefore(':').endsWith("googlevideo.com")

/** YouTube handed out the link and then refused its very first bytes. A link that stops working later is not this. */
@OptIn(UnstableApi::class)
internal fun isYouTubeVideoRefusal(error: Throwable): Boolean {
    val response = generateSequence(error) { it.cause }.take(8)
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull() ?: return false
    return isFirstChunkRefusal(response.responseCode, response.dataSpec.uri.toString(), response.dataSpec.position)
}

internal fun isFirstChunkRefusal(responseCode: Int, url: String, position: Long): Boolean {
    if (responseCode != 401 && responseCode != 403) return false
    if (!isYouTubeVideoLink(url)) return false
    return (CHUNK_START_REGEX.find(url)?.groupValues?.get(1)?.toLongOrNull() ?: position) == 0L
}
