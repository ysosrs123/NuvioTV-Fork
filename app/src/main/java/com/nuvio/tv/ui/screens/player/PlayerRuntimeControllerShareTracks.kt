@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.extractor.text.CuesWithTiming
import com.nuvio.tv.core.share.ShareSubtitle
import com.nuvio.tv.core.share.ShareTracks
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.screens.player.audiosync.AudioSyncFallback
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncSubtitleCueParser
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val SUBTITLE_WAIT_MS = 20_000L

/** Where the file's chapters start, intros and recaps included, which the player's own list leaves out. */
internal fun PlayerRuntimeController.fileChapterStarts(): List<Long> =
    _exoPlayer?.currentTracks?.let { PlayerChapters.namedFileChapters(it) }.orEmpty().map { it.startMs }

/** The add-on's subtitle on the TV, if one is on that another device could load as well. */
internal fun PlayerRuntimeController.addonSubtitleToShare(): Subtitle? =
    _uiState.value.selectedAddonSubtitle?.takeIf { it.url.startsWith("http", ignoreCase = true) && !isSpeechSubtitle(it) }

/** The language of the film's own subtitle on the TV, null for an add-on's or none. */
internal fun PlayerRuntimeController.shownSubtitleLanguage(): String? = _uiState.value.let { state ->
    if (state.selectedAddonSubtitle != null) null else ShareTracks.language(state.subtitleTracks.getOrNull(state.selectedSubtitleTrackIndex)?.language)
}

/** What the TV plays right now. An add-on's subtitle comes with its lines when the player holds them already. */
internal suspend fun PlayerRuntimeController.tracksToShare(): ShareTracks {
    val state = _uiState.value
    val addon = addonSubtitleToShare()
    val subtitle = when {
        addon != null -> {
            val lines = sidecarTimedCues.takeIf { activeSidecarSubtitleKey == addon.url }.orEmpty()
            val delayMs = state.subtitleDelayMs
            if (lines.isEmpty()) ShareSubtitle.Unknown
            else withContext(Dispatchers.Default) { SharedSubtitleText.of(lines, delayMs) } ?: ShareSubtitle.Unknown
        }
        state.selectedAddonSubtitle != null || !hasScannedTextTracksOnce -> ShareSubtitle.Unknown
        else -> state.subtitleTracks.getOrNull(state.selectedSubtitleTrackIndex)?.let { ShareSubtitle.Track(it.index, it.language) } ?: ShareSubtitle.Off
    }
    val languages = state.audioTracks.mapNotNull { ShareTracks.language(it.language) }.distinct()
    val heard = state.audioTracks.getOrNull(state.selectedAudioTrackIndex)?.language
    return ShareTracks(subtitle, heard.takeIf { languages.size > 1 })
}

/** Loads an add-on's subtitle the player shows straight from its file. Null when it can't be had. */
internal suspend fun PlayerRuntimeController.loadSubtitleToShare(subtitle: Subtitle): ShareSubtitle.Text? {
    val delayMs = _uiState.value.subtitleDelayMs
    return try {
        withTimeoutOrNull(SUBTITLE_WAIT_MS) {
            val body = downloadSubtitleBody(subtitle.url, subtitle.lang, subtitle.headers)
            withContext(Dispatchers.Default) { SharedSubtitleText.of(body, subtitle.url, delayMs) }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

/** A subtitle as a file for another player, with the TV's delay worked into its times. */
internal object SharedSubtitleText {
    fun of(lines: List<CuesWithTiming>, delayMs: Int): ShareSubtitle.Text? {
        val shift = delayMs * 1000L
        val moved = if (shift == 0L) lines else lines.mapNotNull { line ->
            if (line.startTimeUs == C.TIME_UNSET) return@mapNotNull null
            val end = when {
                line.durationUs != C.TIME_UNSET -> line.startTimeUs + line.durationUs
                line.endTimeUs != C.TIME_UNSET -> line.endTimeUs
                else -> line.startTimeUs + OPEN_ENDED_US
            } + shift
            if (end <= 0) return@mapNotNull null
            val start = (line.startTimeUs + shift).coerceAtLeast(0)
            CuesWithTiming(line.cues, start, end - start)
        }
        return AudioSyncFallback.toSrt(moved).takeIf { it.isNotBlank() }?.let { ShareSubtitle.Text(it, "srt") }
    }

    /** Untouched without a delay, so its styles stay. A delay turns it into plain lines. */
    fun of(body: String, url: String, delayMs: Int): ShareSubtitle.Text? {
        if (delayMs == 0) return format(body)?.let { ShareSubtitle.Text(body, it) } ?: plain(body, url, 0)
        return plain(body, url, delayMs)
    }

    private fun format(body: String): String? {
        val start = AutoSyncSubtitleCueParser.cleanText(body.take(LOOK)).trimStart()
        return when {
            start.startsWith("WEBVTT") -> "vtt"
            start.startsWith("[Script Info]", ignoreCase = true) -> "ass"
            SRT_START.containsMatchIn(start) -> "srt"
            else -> null
        }
    }

    private fun plain(body: String, url: String, delayMs: Int): ShareSubtitle.Text? {
        val lines = AutoSyncSubtitleCueParser.parse(body, url).filter { it.endTimeMs + delayMs > 0 && it.text.isNotBlank() }
        if (lines.isEmpty()) return null
        return ShareSubtitle.Text(buildString {
            lines.forEachIndexed { index, line ->
                append(index + 1).append('\n').append(time(line.startTimeMs + delayMs)).append(" --> ").append(time(line.endTimeMs + delayMs)).append('\n')
                append(line.text.trim()).append("\n\n")
            }
        }, "srt")
    }

    private fun time(millis: Long): String = millis.coerceAtLeast(0).let {
        String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", it / 3_600_000, it / 60_000 % 60, it / 1000 % 60, it % 1000)
    }

    private const val LOOK = 2048
    private const val OPEN_ENDED_US = 2_000_000L
    private val SRT_START = Regex("^\\d+\\s*\\n\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{1,3}\\s*-->")
}
