package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.util.parseEpisodeReleaseInstant
import com.nuvio.tv.core.util.parseRuntimeMinutes
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video
import java.time.Instant

object TitleKind {
    private val JAPANESE = setOf("ja", "jpn", "japanese")
    private val ANIME_ID_PREFIXES = listOf("kitsu:", "mal:", "anilist:", "anidb:")

    /** Anime when the type says so, a genre is Anime, or the id comes from an anime catalogue. */
    fun isAnime(type: String?, genres: Collection<String>?, id: String?): Boolean {
        if (type.equals("anime", ignoreCase = true)) return true
        if (genres?.any { it.trim().equals("anime", ignoreCase = true) } == true) return true
        val lower = id?.trim()?.lowercase() ?: return false
        return ANIME_ID_PREFIXES.any { lower.startsWith(it) }
    }

    fun isJapaneseAnimation(genres: Collection<String>?, language: String?): Boolean =
        language?.trim()?.lowercase()?.substringBefore('-') in JAPANESE &&
            genres?.any { it.trim().equals("animation", ignoreCase = true) } == true

    /** [season] when one of its episodes is still to come, so a pack of it can't be complete yet. */
    fun airingSeason(season: Int?, episodes: List<Video>?, now: Instant = Instant.now()): Int? {
        if (season == null || season <= 0 || episodes.isNullOrEmpty()) return null
        val upcoming = episodes.any { video ->
            video.season == season && parseEpisodeReleaseInstant(video.released)?.isAfter(now) == true
        }
        return season.takeIf { upcoming }
    }

    /** Length in minutes: an episode's own, never the show's; null when the title's details don't say. */
    fun lengthMinutes(meta: Meta?, season: Int?, episode: Int?): Int? {
        val minutes = if (season != null && episode != null) {
            meta?.videos?.firstOrNull { it.season == season && it.episode == episode }?.runtime
        } else parseRuntimeMinutes(meta?.runtime)
        return minutes?.takeIf { it > 0 }
    }

    /** The length to go by once [video] plays: its own, else the one so far, which is from the same show. */
    fun minutesFor(video: Video?, soFar: Int?): Int? = video?.runtime?.takeIf { it > 0 } ?: soFar

    fun lengthMs(minutes: Int?): Long? = minutes?.takeIf { it > 0 }?.let { it * 60_000L }
}
