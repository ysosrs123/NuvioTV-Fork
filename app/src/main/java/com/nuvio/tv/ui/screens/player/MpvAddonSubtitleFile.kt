package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.sweepOldMpvSubtitleFilesOnce
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** MPV opens add-on subtitles from a file. Cleaning and writing a large one stays off the screen thread. */
internal suspend fun writeMpvAddonSubtitleFile(
    cacheRoot: File,
    subtitleId: String,
    url: String,
    body: String,
    io: CoroutineDispatcher = Dispatchers.IO
): File = withContext(io) {
    val directory = File(cacheRoot, "subtitles").also { it.mkdirs() }
    sweepOldMpvSubtitleFilesOnce(directory)
    val extension = if (url.contains(".vtt", ignoreCase = true)) "vtt" else "srt"
    val file = File(directory, "mpv_${subtitleId.hashCode()}.$extension")
    file.writeText(SubtitleMojibakeSanitizer.sanitize(body).toString(), Charsets.UTF_8)
    file
}
