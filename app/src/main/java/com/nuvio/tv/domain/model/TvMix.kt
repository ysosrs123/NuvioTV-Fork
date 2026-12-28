package com.nuvio.tv.domain.model

import java.net.URLEncoder
import kotlin.random.Random

enum class TvMixPlayMode(val label: String) {
    SHUFFLE_ALL("Shuffle (all episodes)"),
    SHUFFLE_UNWATCHED("Shuffle (unwatched only)"),
    IN_ORDER("In order")
}

/** A profile-owned collection. Episode metadata and streams are deliberately not persisted. */
data class TvMixShow(
    val id: String,
    val name: String,
    val poster: String? = null,
    val type: String = "series",
    val imdbId: String? = null,
    val addonBaseUrl: String? = null,
    val modeOverride: TvMixPlayMode? = null,
    val awaitingRestart: Boolean = false,
    val restartRequestedAt: Long? = null
) {
    fun sameShow(other: TvMixShow) = id == other.id ||
        (!imdbId.isNullOrBlank() && imdbId == other.imdbId) || id == other.imdbId || imdbId == other.id
}

data class TvMix(
    val id: String,
    val name: String,
    val shows: List<TvMixShow> = emptyList(),
    val unwatchedOnly: Boolean = false,
    private val defaultMode: TvMixPlayMode? = null
) {
    val effectiveDefault: TvMixPlayMode get() = defaultMode ?:
        if (unwatchedOnly) TvMixPlayMode.SHUFFLE_UNWATCHED else TvMixPlayMode.SHUFFLE_ALL

    /** Fingerprint the behavior shared by devices. Progress, translated labels and artwork are local. */
    fun queueDefinition(): String {
        val bytes = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(bytes).use { output ->
            fun field(value: String) {
                val encoded = value.toByteArray(Charsets.UTF_8)
                output.writeInt(encoded.size)
                output.write(encoded)
            }
            field(id)
            field(effectiveDefault.name)
            shows.sortedWith(compareBy({ it.type }, { it.id }, { it.imdbId })).forEach { show ->
                field(show.type)
                field(show.id)
                field(show.imdbId.orEmpty())
                field(modeFor(show).name)
            }
        }
        return java.security.MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun modeFor(show: TvMixShow): TvMixPlayMode = show.modeOverride ?: effectiveDefault
    fun withDefault(mode: TvMixPlayMode) = copy(defaultMode = mode, unwatchedOnly = mode == TvMixPlayMode.SHUFFLE_UNWATCHED)
    fun withOverride(show: TvMixShow, mode: TvMixPlayMode?) = copy(shows = shows.map {
        if (it.sameShow(show)) it.copy(modeOverride = mode) else it
    })
    fun adding(show: TvMixShow): TvMix = if (shows.any { it.sameShow(show) }) this else copy(shows = shows + show)
    fun preview(): MetaPreview {
        val art = "tvmix-art:" + shows.mapNotNull { it.poster?.takeUnless { poster -> poster.isBlank() || poster.isPlaceholder() } }.distinct()
            .joinToString("|") { URLEncoder.encode(it, "UTF-8") }
        return MetaPreview("tvmix:$id", ContentType.UNKNOWN, "tvmix", name, art, PosterShape.POSTER,
            null, null, null, null, null, emptyList())
    }
}

data class TvMixSelection(val meta: Meta, val video: Video, val orderedShowId: String? = null,
    val resume: Boolean = false, val finalEpisode: Boolean = false, val restarting: Boolean = false) {
    val key: Pair<String, String> get() = meta.id to video.id
}

/** A uniform permutation gives each eligible show equal probability, regardless of episode count.
 * Metadata is resolved serially, stopping as soon as a candidate is found. */
internal suspend fun selectTvMixEpisode(
    shows: List<TvMixShow>,
    previous: Pair<String, String>?,
    random: Random = Random.Default,
    lastPlayed: Pair<String, String>? = null,
    candidates: suspend (TvMixShow) -> Pair<Meta, List<Video>>?
): TvMixSelection? {
    var previewFallback: TvMixSelection? = null
    var playedFallback: TvMixSelection? = null
    for (show in shows.shuffled(random)) {
        val (meta, episodes) = candidates(show) ?: continue
        val alternatives = episodes.filterNot { meta.id to it.id == previous || meta.id to it.id == lastPlayed }
        // Use the same episode picker and availability/identity rules as episode shuffle.
        val video = RandomEpisodePicker(meta.id, alternatives, emptySet(), emptyMap(), random).pick(true)
        if (video != null) return TvMixSelection(meta, video)
        if (previewFallback == null) previous?.takeIf { it.first == meta.id && it != lastPlayed }?.let { key ->
            RandomEpisodePicker(meta.id, episodes, emptySet(), emptyMap(), random).find(key.second, true)?.let {
                previewFallback = TvMixSelection(meta, it)
            }
        }
        if (playedFallback == null) lastPlayed?.takeIf { it.first == meta.id }?.let { key ->
            RandomEpisodePicker(meta.id, episodes, emptySet(), emptyMap(), random).find(key.second, true)?.let {
                playedFallback = TvMixSelection(meta, it)
            }
        }
    }
    // A two-episode mix can have only the current preview left after excluding the
    // episode just played. Keep that preview rather than immediately replaying it.
    return previewFallback ?: playedFallback
}
