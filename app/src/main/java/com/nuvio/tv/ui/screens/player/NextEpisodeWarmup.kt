package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Stream
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Warms the next episode's stream while the auto-play card counts down: its connection, its file head and the
 * index at its end, read by the same warm-up a fresh start uses. Network only: no player, decoder or audio
 * output is touched, so the episode still playing keeps both to itself.
 */
internal class NextEpisodeWarmup(
    private val start: (url: String, headers: Map<String, String>) -> Unit =
        { url, headers -> PlayerPlaybackNetworking.prewarmSelectedPlayback(url, headers) },
    private val stop: (url: String, headers: Map<String, String>) -> Unit =
        { url, headers -> PlayerPlaybackNetworking.cancelSelectedPlaybackPrewarm(url, headers) }
) {
    private var warming: Pair<String, Map<String, String>>? = null

    /** True when a warm-up started. */
    fun begin(stream: Stream, headers: Map<String, String>): Boolean {
        val url = targetUrl(stream) ?: return false
        if (warming?.first == url && warming?.second == headers) return true
        cancel()
        start(url, headers)
        warming = url to headers
        return true
    }

    /** The player is opening the warmed stream: keep what was read for it. */
    fun handOver() {
        warming = null
    }

    fun cancel() {
        val current = warming ?: return
        warming = null
        stop(current.first, current.second)
    }

    companion object {
        /** After a press the player opens the link within a second, so it is only warmed where the player joins in. */
        fun applies(pressed: Boolean, warmsOnPress: Boolean): Boolean = !pressed || warmsOnPress

        /** A plain web link only: engines on this box, media servers, Usenet, torrents and browser links open their own way. */
        fun targetUrl(stream: Stream): String? {
            if (stream.isUsenet() || stream.serverTarget != null || !stream.ytId.isNullOrBlank()) return null
            val url = stream.url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val parsed = url.toHttpUrlOrNull() ?: return null
            val host = parsed.host
            if (host == "127.0.0.1" || host == "::1" || host.equals("localhost", ignoreCase = true)) return null
            return url
        }
    }
}
