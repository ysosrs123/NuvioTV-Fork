package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import java.net.URLDecoder

/**
 * How well a subtitle's file name fits the release being played. A subtitle made for the same group, source and
 * resolution usually starts in sync, so it is the better one to translate from. A different episode number rules it out.
 */
internal object SubtitleReleaseMatch {
    private const val GROUP = 4
    private const val SOURCE = 2
    private const val RESOLUTION = 1
    const val OTHER_EPISODE = -10

    private val EXTENSION = Regex("""\.(mkv|mp4|m4v|avi|ts|m2ts|webm|srt|vtt|ass|ssa|sub|zip|gz)$""", RegexOption.IGNORE_CASE)
    private val EPISODE = Regex("""s(\d{1,2})[ ._-]?e(\d{1,3})""", RegexOption.IGNORE_CASE)
    private val RESOLUTIONS = mapOf("2160p" to "2160", "4k" to "2160", "uhd" to "2160", "1080p" to "1080", "1080i" to "1080",
        "720p" to "720", "576p" to "576", "480p" to "480")
    private val SOURCE_WORDS = mapOf(
        "web" to "web", "webdl" to "web", "webrip" to "web", "amzn" to "web", "nf" to "web", "dsnp" to "web", "hmax" to "web",
        "atvp" to "web", "bluray" to "bluray", "bdrip" to "bluray", "brrip" to "bluray", "bdremux" to "bluray",
        "remux" to "bluray", "hdtv" to "hdtv", "dvdrip" to "dvd"
    )
    private val NOT_A_GROUP = SOURCE_WORDS.keys + RESOLUTIONS.keys + setOf("dl", "rip", "x264", "x265", "h264", "h265", "hevc", "en", "eng")

    private class Facts(val group: String?, val source: String?, val resolution: String?, val episode: String?)

    fun score(release: String?, subtitle: String?): Int {
        val a = facts(release ?: return 0)
        val b = facts(subtitle ?: return 0)
        if (a.episode != null && b.episode != null && a.episode != b.episode) return OTHER_EPISODE
        var score = 0
        if (a.group != null && a.group == b.group) score += GROUP
        if (a.source != null && a.source == b.source) score += SOURCE
        if (a.resolution != null && a.resolution == b.resolution) score += RESOLUTION
        return score
    }

    /** The subtitle's own release name: the add-on's label, else the file name in its address. */
    fun nameOf(subtitle: Subtitle): String? =
        subtitle.label?.takeIf { it.isNotBlank() }
            ?: runCatching { URLDecoder.decode(subtitle.url.substringBefore('?').substringAfterLast('/'), "UTF-8") }.getOrNull()
                ?.takeIf { it.isNotBlank() }

    private fun facts(raw: String): Facts {
        val name = raw.trim().replace(EXTENSION, "")
        val words = name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val joined = name.lowercase().replace("web-dl", "webdl").replace("web.dl", "webdl").replace("blu-ray", "bluray")
        val source = joined.split(Regex("[^a-z0-9]+")).firstNotNullOfOrNull { SOURCE_WORDS[it] }
        val resolution = words.firstNotNullOfOrNull { RESOLUTIONS[it] }
        val episode = EPISODE.find(name)?.let { "${it.groupValues[1].toInt()}x${it.groupValues[2].toInt()}" }
        val group = name.substringAfterLast('-', "").lowercase().trim()
            .takeIf { it.isNotEmpty() && it.length <= 20 && it.all(Char::isLetterOrDigit) && it !in NOT_A_GROUP }
        return Facts(group, source, resolution, episode)
    }
}
