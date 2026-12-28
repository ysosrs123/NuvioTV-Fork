package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.domain.repository.MetaRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Collects the names of a title from what is already in memory. It never asks and never waits. */
@Singleton
class TitleNamesSource @Inject constructor(
    private val metas: dagger.Lazy<MetaRepository>,
    private val tmdb: dagger.Lazy<TmdbMetadataService>,
    private val tmdbIds: dagger.Lazy<TmdbService>,
    private val limits: dagger.Lazy<RatingLimitGate>,
    private val profiles: dagger.Lazy<ProfileManager>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun of(title: TitleRef): TitleNames? {
        val type = title.type ?: return null
        val ids = listOfNotNull(title.contentId, title.videoId).map { it.trim() }
        val imdb = ids.firstNotNullOfOrNull { IMDB.find(it)?.groupValues?.get(1) }
        val tmdbId = ids.firstNotNullOfOrNull { TMDB.find(it)?.groupValues?.get(1) }
            ?: imdb?.let { tmdbIds.get().cachedTmdbId(it, type)?.toString() }
        val details = tmdbId?.let { tmdb.get().cachedTitles(it, type) }
        val meta = (title.contentId ?: imdb)?.let { metas.get().getCachedMeta(type, it)?.name }
        val names = (listOf(title.name, meta) + details?.names.orEmpty()).mapNotNullTo(LinkedHashSet()) { it?.trim()?.takeIf(String::isNotEmpty) }
        if (names.isEmpty()) return null
        return TitleNames(
            names = names,
            originalKnown = details?.originalKnown == true || title.originalLanguage?.lowercase()?.startsWith("en") == true,
            othersKnown = details?.othersKnown == true,
            anime = title.anime,
            limited = limited(),
            originalNamed = details?.originalKnown == true
        )
    }

    /** Until the limits are read, which happens off this thread, the profile counts as limited. */
    private fun limited(): Boolean {
        val gate = limits.get()
        val profile = profiles.get().activeProfileId.value
        if (gate.knownWithoutLimit(profile)) return false
        if (gate.limits.value[profile] == null) scope.launch { runCatching { gate.limitFor(profile) } }
        return true
    }

    private companion object {
        val IMDB = Regex("^(tt\\d+)")
        val TMDB = Regex("^tmdb:(?:(?:tv|movie|series):)?(\\d+)", RegexOption.IGNORE_CASE)
    }
}
