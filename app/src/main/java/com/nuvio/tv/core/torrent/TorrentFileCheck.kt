package com.nuvio.tv.core.torrent

import com.nuvio.engine.NuvioTorrentFile

internal const val TorrentNoVideoMessage = "No video file in this torrent"

internal fun torrentNoVideoMessage(path: String?): String =
    path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let { "$TorrentNoVideoMessage: $it" } ?: TorrentNoVideoMessage

internal fun isTorrentNoVideoMessage(message: String?): Boolean = message?.startsWith(TorrentNoVideoMessage) == true

internal fun torrentNoVideoFileName(message: String?): String? =
    message?.takeIf(::isTorrentNoVideoMessage)?.substringAfter(": ", missingDelimiterValue = "")?.takeIf { it.isNotBlank() }

internal sealed interface TorrentFileCheck {
    data object Keep : TorrentFileCheck
    data class Switch(val fileIndex: Int, val path: String) : TorrentFileCheck
    data class NoVideo(val path: String) : TorrentFileCheck
}

/**
 * Keeps the file the engine picked unless it is plainly not a video (an archive, a program, a text or picture
 * file). Then the hinted video file takes its place; for an episode the one file named for it, for a film the
 * largest video. With no video file to stand in, or several and none named for the episode, the start stops.
 */
internal fun checkTorrentFile(
    files: List<NuvioTorrentFile>,
    selectedIndex: Int,
    filenameHint: String?,
    season: Int? = null,
    episode: Int? = null
): TorrentFileCheck {
    val selected = files.firstOrNull { it.index == selectedIndex } ?: return TorrentFileCheck.Keep
    if (!isNonVideoTorrentPath(selected.path)) return TorrentFileCheck.Keep
    val videos = files.filter { isVideoTorrentPath(it.path) }
    val hint = filenameHint?.trim()?.replace('\\', '/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }
    val episodePattern = episodePattern(season, episode)
    val choice = hint?.let { name -> videos.firstOrNull { baseName(it.path).equals(name, ignoreCase = true) } }
        ?: if (episodePattern == null) {
            videos.maxByOrNull { it.size }
        } else {
            videos.filter { episodePattern.containsMatchIn(baseName(it.path)) }.singleOrNull()
                ?: videos.singleOrNull()
        }
        ?: return TorrentFileCheck.NoVideo(selected.path)
    return TorrentFileCheck.Switch(choice.index, choice.path)
}

internal fun isNonVideoTorrentPath(path: String): Boolean {
    val extension = extensionOf(path) ?: return false
    return extension in nonVideoExtensions || splitArchivePart.matches(extension)
}

internal fun isVideoTorrentPath(path: String): Boolean = extensionOf(path) in videoExtensions

private fun episodePattern(season: Int?, episode: Int?): Regex? {
    if (season == null || episode == null) return null
    return Regex(
        "(?<![a-z0-9])(?:s0*${season}\\.?e0*${episode}|0*${season}x0*${episode})(?![0-9])",
        RegexOption.IGNORE_CASE
    )
}

private fun baseName(path: String): String = path.replace('\\', '/').substringAfterLast('/')

private fun extensionOf(path: String): String? =
    baseName(path).substringAfterLast('.', missingDelimiterValue = "").lowercase().takeIf { it.isNotEmpty() }

private val splitArchivePart = Regex("r\\d{2}|\\d{3}")

private val nonVideoExtensions = setOf(
    "zip", "zipx", "rar", "7z", "tar", "gz", "bz2", "xz",
    "exe", "msi", "lnk", "scr", "bat", "cmd", "com", "apk",
    "nfo", "txt", "url", "htm", "html", "pdf", "sfv", "md5", "par2", "torrent",
    "jpg", "jpeg", "png", "gif", "bmp", "webp",
    "srt", "sub", "idx", "ass", "ssa", "vtt"
)

private val videoExtensions = setOf(
    "mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "mts", "wmv", "flv",
    "mpg", "mpeg", "vob", "ogv", "3gp", "divx", "rmvb"
)
