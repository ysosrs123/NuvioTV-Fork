@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.content.Context
import androidx.media3.common.Format
import com.nuvio.tv.core.player.FrameRateUtils
import com.nuvio.tv.core.player.VideoInterlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The frame rate of the last episode played, for the next one: same show and season, same release (picture size,
 * source and group in the file name). It is only a start: the film's own header confirms or corrects it.
 */
internal object LastEpisodeRate {
    /** Off unless `setprop debug.arc.afr.show 1`; it also needs a film that is opened before the TV is asked. */
    const val PROPERTY = "debug.arc.afr.show"
    private const val STORE = "arc_last_episode_rate"
    private const val RIGHT = "right"
    private const val WRONG = "wrong"

    private val EXTENSION = Regex("""\.(mkv|mp4|m4v|webm|ts|m2ts|avi|mov)$""", RegexOption.IGNORE_CASE)
    private val SEPARATORS = Regex("""[._\s]+""")
    private val PICTURE_SIZE = Regex("""\b(2160p|1080p|1080i|720p|576p|480p)\b""")
    private val GROUP = Regex("""-([\p{L}\p{N}]{2,})(?:\s*\[[^\]]*])?$""")
    private val NO_GROUP = setOf("dl", "rip", "ray", "hd", "ma")

    /** Null when the name doesn't tell the release: then nothing is kept and nothing is assumed. */
    fun key(contentId: String?, season: Int?, episode: Int?, filename: String?): String? {
        if (contentId.isNullOrBlank() || season == null || episode == null || filename.isNullOrBlank()) return null
        val name = filename.substringAfterLast('/').replace(EXTENSION, "").replace(SEPARATORS, " ").trim().lowercase()
        val size = PICTURE_SIZE.findAll(name).lastOrNull() ?: return null
        val group = GROUP.find(name)?.groupValues?.get(1) ?: return null
        if (group in NO_GROUP) return null
        return "show|$contentId|s$season|${name.substring(size.range.first)}"
    }

    fun rate(key: String): FrameRateUtils.FrameRateDetection? =
        FrameRateUtils.getCachedFrameRate(url = "", headers = emptyMap(), filename = key)

    fun keep(key: String, detection: FrameRateUtils.FrameRateDetection) =
        FrameRateUtils.cacheFrameRate(url = "", headers = emptyMap(), detection = detection, filename = key)

    /** Counts how often the last episode's rate held; numbers only, for the playback log of a report. Reads a file. */
    fun count(context: Context, right: Boolean): String {
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val name = if (right) RIGHT else WRONG
        store.edit().putInt(name, store.getInt(name, 0) + 1).apply()
        return "AFR_LAST_EPISODE: right=${store.getInt(RIGHT, 0)} wrong=${store.getInt(WRONG, 0)}"
    }
}

/** Where a rate known before the film was opened comes from. */
internal enum class KnownFrom { SAVED, HEAD, SERVER, LAST_EPISODE }

private fun usesLastEpisodeRate(): Boolean = FilmHeaderRate.enabled(am9SystemProperty(LastEpisodeRate.PROPERTY))

private fun PlayerRuntimeController.lastEpisodeKey(): String? =
    LastEpisodeRate.key(contentId, currentSeason, currentEpisode, currentFilename)

internal fun PlayerRuntimeController.lastEpisodeRate(): FrameRateUtils.FrameRateDetection? {
    if (!usesLastEpisodeRate()) return null
    return lastEpisodeKey()?.let(LastEpisodeRate::rate)
}

internal fun PlayerRuntimeController.countLastEpisodeRate(right: Boolean) {
    scope.launch {
        val line = withContext(Dispatchers.IO) { LastEpisodeRate.count(context, right) }
        noteEarlyRate(line)
    }
}

/** The tracks are out and say what the film really runs at. */
internal fun PlayerRuntimeController.keepRateForNextEpisode(rawFps: Float, format: Format) {
    if (rateKeptForNextEpisode || !FrameRateUtils.isNearStandardRate(rawFps)) return
    rateKeptForNextEpisode = true
    if (!usesLastEpisodeRate()) return
    val key = lastEpisodeKey() ?: return
    LastEpisodeRate.keep(
        key,
        FrameRateUtils.FrameRateDetection(
            raw = rawFps,
            snapped = FrameRateUtils.snapToStandardRate(rawFps),
            videoWidth = format.width.takeIf { it > 0 },
            videoHeight = format.height.takeIf { it > 0 },
            interlaced = VideoInterlace.isInterlaced(format),
            dynamicRange = filmDynamicRange(format)
        )
    )
}
