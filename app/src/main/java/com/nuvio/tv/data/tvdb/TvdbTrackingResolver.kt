package com.nuvio.tv.data.tvdb

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tracking.*
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.repository.MetaRepositoryImpl
import com.nuvio.tv.data.repository.TraktAuthService
import com.nuvio.tv.domain.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Destination translation only; existing providers perform all writes and sync. */
@Singleton
class TvdbTrackingResolver @Inject constructor(
    private val store: TvdbOrderStore,
    private val overlay: dagger.Lazy<TvdbEpisodeResolver>,
    private val source: MetaRepositoryImpl,
    private val profiles: ProfileManager,
    private val trakt: TraktApi,
    private val traktAuth: TraktAuthService,
    private val tmdb: TmdbApi,
    private val tmdbService: TmdbService,
    private val local: com.nuvio.tv.data.local.WatchProgressPreferences? = null,
    private val traktProgress: dagger.Lazy<com.nuvio.tv.data.repository.TraktProgressService>? = null,
    private val simkl: dagger.Lazy<com.nuvio.tv.data.simkl.SimklSyncRepository>? = null,
    private val mdbList: dagger.Lazy<com.nuvio.tv.data.mdblist.MdbListSyncRepository>? = null
) {
    suspend fun isSelected(profileId: Int, contentId: String) = store.selected(profileId, listOf(contentId)) != null

    /** A tracker pause is measured on the native episode's timeline. Only CW consumes this view. */
    internal suspend fun continueWatchingResume(profileId: Int, pause: WatchProgress, revoked: Map<String, Long> = emptyMap(),
        projectedHistory: (suspend () -> Collection<WatchProgress>)? = null): WatchProgress? {
        if (pause.isBelowCwMinimum()) return null
        val meta = effectiveMetadata(profileId, pause.contentId, pause.contentType) ?: return null
        val ids = when (pause.source) {
            WatchProgress.SOURCE_TRAKT_PLAYBACK -> traktTargets(profileId, meta).singleOrNull {
                it.matchesParent(pause) && pause.traktEpisodeId != null && it.episode.traktId == pause.traktEpisodeId
            }?.contentIds?.toList()
            else -> nativePauseIds(pause, meta) ?: otherPauseTargets(meta, pause).verifiedPauseIds(pause)
        } ?: return null
        val parts = projectTrackerParts(pause, ids, meta.videos)
        // A longer playable episode needs completion evidence for its other native segments.
        val projected = if (parts.any { !ids.containsAll(it.tvdbContentIds) }) {
            val identities = parts.mapNotNull { it.tvdbContext?.episodeId }.toSet()
            val history = withTimeoutOrNull(8_000) {
                if (projectedHistory != null) projectedHistory()
                else {
                    val records = canonicalTraktRecords(profileId, pause.contentId)?.first().orEmpty()
                    projectProgress(profileId, pause.contentId, emptyMap(), records + pause).values
                }
            }.orEmpty()
            history.filter { it.tvdbContext?.episodeId in identities }
        } else parts
        val unwatched = projected.filter { part -> part.tvdbContentIds.any { id ->
            (revoked[com.nuvio.tv.data.cw.tvdbRemovalKey(pause.contentId, id)] ?: Long.MIN_VALUE) >= pause.lastWatched
        } }
        if (unwatched.isNotEmpty()) return unwatched.minWithOrNull(compareBy({ it.tvdbContext?.season }, { it.tvdbContext?.episode }))
            ?.copy(position = 0, duration = 0, progressPercent = 0f, tvdbCompletedEpisodeIds = emptyList())
        val partial = projected.filter { !it.isCompleted() && it.progressPercentage > 0 }
        if (partial.isNotEmpty()) return partial.singleOrNull()
        val completed = projected.filter { it.isCompleted() }.mapNotNull { it.tvdbContext?.episodeId }.toSet()
        if (completed.isEmpty()) return projected.singleOrNull()
        val ordered = meta.watchableEpisodes().sortedWith(episodeSequenceComparator)
        val last = ordered.indexOfLast { it.episodeIdentity?.tvdbEpisodeId in completed }
        val next = ordered.getOrNull(last + 1)?.takeIf { last >= 0 } ?: return null
        val context = next.tvdbPlaybackContext() ?: return null
        return pause.copy(videoId = next.id, season = next.season, episode = next.episode, episodeTitle = next.title,
            position = 0, duration = 0, progressPercent = 0f, tvdbContext = context,
            tvdbEpisodeId = context.episodeIds.first(), tvdbEpisodeIds = context.episodeIds, tvdbCompletedEpisodeIds = emptyList())
    }

    /** Positive catalogue/history evidence, using the same projection as Details. */
    internal suspend fun isFullyWatched(profileId: Int, contentId: String, progress: Collection<WatchProgress>): Boolean {
        val meta = effectiveMetadata(profileId, contentId, "series") ?: return false
        if (meta.episodeOrder?.effectiveType == null) return false
        val episodes = meta.watchableEpisodes().filter { (it.displaySeason ?: it.season ?: 0) > 0 }
        val projected = reconcileTvdbProgress(meta, emptyMap(), progress.toList()).values
            .associateBy { it.tvdbContext?.episodeId }
        return episodes.isNotEmpty() && episodes.all { video ->
            projected[video.episodeIdentity?.tvdbEpisodeId]?.isCompleted() == true
        }
    }

    fun observeSelection(profileId: Int, contentId: String) = store.observeSelection(profileId, contentId)
    fun observeSelectedSeries(profileId: Int) = store.observeSelectedSeries(profileId)

    private suspend fun effectiveMetadata(profileId: Int, contentId: String, type: String, context: TvdbPlaybackContext? = null): Meta? {
        if (profileId != profiles.activeProfileId.value) return null
        val meta = source.getCachedMeta(type, contentId) ?: withTimeoutOrNull(8_000L) {
            (source.getMetaFromAllAddons(type, contentId).first { it !is NetworkResult.Loading } as? NetworkResult.Success)?.data
        } ?: return null
        if (context != null && store.knownSeries(profileId, listOf(contentId)) != context.seriesId) return null
        val effective = if (context == null) overlay.get().apply(profileId, meta)
            else overlay.get().forOrder(profileId, meta, TvdbOrderPreference(context.seriesId, context.orderType))
        return effective.takeIf { profiles.activeProfileId.value == profileId && it.episodeOrder?.effectiveType != null }
    }

    /** Shared by the stream screen and both player resume paths through the existing repository. */
    suspend fun projectProgress(profileId: Int, contentId: String, progress: Map<Pair<Int, Int>, WatchProgress>,
        localRecords: List<WatchProgress> = emptyList(), context: TvdbPlaybackContext? = null): Map<Pair<Int, Int>, WatchProgress> = withContext(Dispatchers.Default) {
        projectProgressOnWorker(profileId, contentId, progress, localRecords, context)
    }

    private suspend fun projectProgressOnWorker(profileId: Int, contentId: String, progress: Map<Pair<Int, Int>, WatchProgress>,
        localRecords: List<WatchProgress> = emptyList(), context: TvdbPlaybackContext? = null): Map<Pair<Int, Int>, WatchProgress> {
        if (context == null && !isSelected(profileId, contentId)) return progress
        return try {
            val meta = effectiveMetadata(profileId, contentId, "series", context) ?: return emptyMap()
            val entries = (progress.values + localRecords).map { row ->
                if (row.nativePause != null) row else row.originalEpisodePause()?.let { row.copy(nativePause = it) } ?: row
            }
            val traktEntries = entries.filter { it.trackingProviderId == "trakt" || it.source.startsWith("trakt_") }.toHashSet()
            val targets = if (traktEntries.isNotEmpty()) traktTargets(profileId, meta) else emptyList()
            fun needsCatalogue(entry: WatchProgress) = entry.contentId != contentId ||
                entry.isNativeTrackerPause() && nativePauseIds(entry, meta) == null
            val otherTargets = if (entries.any { it.trackingProviderId == "simkl" && needsCatalogue(it) })
                simklTargets(meta) else emptyList()
            val mdbHistory = entries.filter { it.contentId == contentId && it.trackingProviderId == "mdblist" &&
                it.source == WatchProgress.SOURCE_REMOTE_HISTORY && it.isCompleted() && (it.season ?: 0) > 0 && it.episode != null }
            val missingAnchors = setOfNotNull(mdbHistory.maxByOrNull { it.lastWatched },
                mdbHistory.maxWithOrNull(compareBy({ it.season }, { it.episode }))).filterTo(mutableSetOf()) {
                val ids = it.tvdbContentIds
                it.tvdbContext == null && (ids.isEmpty() || meta.episodeOrder?.content.orEmpty().none { row -> row.tvdbId in ids }) &&
                    resolveTvdbProgressVideo(meta.videos, it) == null
            }
            val mdbRows = entries.filter { it.trackingProviderId == "mdblist" && it.season != null &&
                it.episode != null && (needsCatalogue(it) || it in missingAnchors) }
            val mdbTargets = if (mdbRows.isEmpty()) emptyList() else mdbProgressTargets(meta, contentId, mdbRows)
            val projected = mutableListOf<WatchProgress>()
            val identified = entries.mapNotNull { entry ->
                if (entry in traktEntries) {
                    val target = targets.filter { it.matchesParent(entry) }.singleOrNull {
                        (entry.traktEpisodeId != null && entry.traktEpisodeId == it.episode.traktId) ||
                            (entry.traktEpisodeId == null && entry.season == it.episode.season && entry.episode == it.episode.number)
                    }
                    if (target != null && entry.source == WatchProgress.SOURCE_TRAKT_PLAYBACK && entry.tvdbContext == null) {
                        projected += projectTrackerParts(entry.copy(contentId = contentId), target.contentIds.toList(), meta.videos)
                        return@mapNotNull null
                    }
                    if (target == null) entry.copy(tvdbEpisodeId = null, tvdbEpisodeIds = emptyList())
                    else entry.copy(contentId = contentId, traktEpisodeId = target.episode.traktId,
                        tvdbEpisodeId = target.contentIds.first(), tvdbEpisodeIds = target.contentIds.toList())
                } else if (entry.isNativeTrackerPause()) {
                    val candidates = if (entry.trackingProviderId == "simkl") otherTargets else mdbTargets
                    val ids = if (entry.contentId == contentId) nativePauseIds(entry, meta) ?: candidates.verifiedPauseIds(entry)
                        else candidates.verifiedPauseIds(entry)
                    if (ids != null) {
                        projected += projectTrackerParts(entry.copy(contentId = contentId), ids, meta.videos)
                        null
                    } else entry.takeIf { it.contentId == contentId }
                } else if (entry.contentId != contentId || entry in missingAnchors) {
                    val selectedTargets = when (entry.trackingProviderId) { "simkl" -> otherTargets; "mdblist" -> mdbTargets; else -> emptyList() }
                    val target = selectedTargets.filter { it.matchesParent(entry) }.singleOrNull {
                        it.episode.season == entry.season && it.episode.number == entry.episode
                    } ?: return@mapNotNull null
                    entry.copy(contentId = contentId, tvdbEpisodeId = target.contentIds.first(), tvdbEpisodeIds = target.contentIds.toList())
                } else identifyProgress(profileId, entry)
            }
            reconcileTvdbProgress(meta, emptyMap(), identified, projected)

        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
    }

    suspend fun identifyProgress(profileId: Int, progress: WatchProgress): WatchProgress {
        if (progress.providerDefaultPlayback) return progress
        progress.tvdbContext?.let { return progress.copy(tvdbEpisodeIds = it.episodeIds, tvdbEpisodeId = it.episodeIds.firstOrNull()) }
        if (progress.tvdbEpisodeIds != null || progress.tvdbEpisodeId != null || progress.season == null || progress.episode == null) return progress
        if (progress.source != WatchProgress.SOURCE_LOCAL || progress.trackingProviderId != null) return progress
        val selected = store.selected(profileId, listOf(progress.contentId)) ?: return progress
        val known = store.sources(profileId, selected.seriesId).values
        val ref = known.filter {
            it.videoId == progress.videoId && it.coordinates.season == progress.season && it.coordinates.episode == progress.episode &&
                !it.titleKey.isNullOrBlank() && progress.episodeTitle?.let { title ->
                    normalizeEpisodeName(title) == it.titleKey ||
                        tvdbEpisodeMatchTitle(title) == it.titleKey ||
                        tvdbEpisodeMatchTitle(title).replace(" part ", " ") == it.titleKey ||
                        (it.canonicalEpisodeId != null && tvdbEpisodeBaseTitle(title) == tvdbEpisodeBaseTitle(it.titleKey))
                } == true
        }.distinctBy { it.trackingEpisodeId }.singleOrNull()
        if (ref != null) return progress.copy(tvdbEpisodeId = ref.trackingEpisodeId, tvdbEpisodeIds = ref.trackingEpisodeIds)
        if (known.any { it.videoId == progress.videoId && it.coordinates.season == progress.season && it.coordinates.episode == progress.episode }) return progress
        val metadata = try { effectiveMetadata(profileId, progress.contentId, progress.contentType) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { return progress }
        val references = metadata?.videos.orEmpty()
            .flatMap { it.episodeIdentity?.providerSources.orEmpty() }.filter { source ->
                source.videoId == progress.videoId && source.coordinates.season == progress.season && source.coordinates.episode == progress.episode &&
                    progress.episodeTitle?.let { tvdbEpisodeMatchTitle(it) == tvdbEpisodeMatchTitle(source.title) } == true
            }.map { it.episodeIds.toSet() }.distinct().singleOrNull() ?: return progress
        return progress.copy(tvdbEpisodeId = references.first(), tvdbEpisodeIds = references.toList())
    }

    suspend fun nativeCompletedEpisodes(profileId: Int, progress: WatchProgress): List<Pair<EpisodeCoordinates, List<Long>>> {
        val context = progress.tvdbContext ?: return emptyList()
        val meta = effectiveMetadata(profileId, progress.contentId, "series", context) ?: return emptyList()
        val complete = local?.getAllRawEntries(profileId)?.values.orEmpty().filter { it.contentId == progress.contentId }
            .flatMap { it.tvdbWatchedIds }.toSet() + progress.tvdbWatchedIds
        return meta.videos.flatMap { it.episodeIdentity?.providerSources.orEmpty() }.filter { ref ->
            ref.episodeIds.any(progress.tvdbContentIds::contains) && complete.containsAll(ref.episodeIds)
        }.distinctBy { it.coordinates }.map { it.coordinates to it.episodeIds }
    }

    suspend fun selectionContext(profileId: Int, reference: TrackingMediaReference): TvdbPlaybackContext? {
        val catalog = reference.catalog ?: return null
        val episode = reference.episode ?: return null
        val meta = effectiveMetadata(profileId, catalog.contentId, catalog.contentType) ?: return null
        return meta.videos.singleOrNull { video -> video.sourceSeason == episode.season && video.sourceEpisode == episode.number &&
            (catalog.videoId == null || video.id == catalog.videoId) }?.tvdbPlaybackContext()
    }

    suspend fun nativeEpisodes(profileId: Int, contentId: String, context: TvdbPlaybackContext): List<EpisodeCoordinates> =
        effectiveMetadata(profileId, contentId, "series", context)?.videos.orEmpty()
            .flatMap { it.episodeIdentity?.providerSources.orEmpty() }.filter { it.episodeIds.any(context.episodeIds::contains) }
            .map { it.coordinates }.distinct()

    suspend fun resolve(profileId: Int, provider: TrackingProviderId, reference: TrackingMediaReference): TrackingMediaReference? {
        return resolveAll(profileId, provider, reference)?.singleOrNull()
    }

    /** Reuse native snapshots for each independently verified parent. A list preserves
     * original/revival S1E1 simultaneously instead of collapsing their numeric keys. */
    fun canonicalTraktRecords(profileId: Int, contentId: String, context: TvdbPlaybackContext? = null): kotlinx.coroutines.flow.Flow<List<WatchProgress>>? {
        val native = traktProgress?.get() ?: return null
        return kotlinx.coroutines.flow.flow {
            val meta = effectiveMetadata(profileId, contentId, "series", context)
            val parents = meta?.let { traktTargets(profileId, it).mapNotNull { row ->
                row.parentIds?.imdb ?: row.parentIds?.trakt?.let { id -> "trakt:$id" }
            } }.orEmpty()
            val flows = (listOf(contentId) + parents).distinct().map(native::observeCanonicalWatchRecords)
            emitAll(kotlinx.coroutines.flow.combine(flows) { records -> records.flatMap { it } })
        }
    }

    private val traktCatalogue = TvdbTraktCatalogue(trakt, traktAuth)
    private suspend fun traktTargets(profileId: Int, meta: Meta, ids: Set<Long>? = null) = traktCatalogue.targets(profileId, meta, ids)

    private fun nativePauseIds(pause: WatchProgress, meta: Meta): List<Long>? =
        pause.tvdbEpisodeId?.let { id -> meta.episodeOrder?.content?.singleOrNull { it.tvdbId == id }?.episodeIds }

    private fun List<TvdbTrackingTarget>.verifiedPauseIds(pause: WatchProgress): List<Long>? = singleOrNull {
        it.matchesParent(pause) && it.episode.season == (pause.nativePause?.season ?: pause.season) &&
            it.episode.number == (pause.nativePause?.episode ?: pause.episode) &&
            (pause.tvdbEpisodeId == null || pause.tvdbEpisodeId == it.episode.tvdbId)
    }?.contentIds?.toList()

    private suspend fun otherPauseTargets(meta: Meta, pause: WatchProgress) = when (pause.trackingProviderId) {
        "simkl" -> simklTargets(meta)
        "mdblist" -> mdbListTargets(meta, emptySet())
        else -> emptyList()
    }

    private suspend fun simklTargets(meta: Meta): List<TvdbTrackingTarget> {
        val repository = simkl?.get() ?: return emptyList()
        repository.ensureLoaded()
        val status = meta.episodeOrder ?: return emptyList()
        val records = status.content.groupBy { it.tvdbId }
        return repository.state.value.snapshot.entries.flatMap { entry ->
            val external = entry.media?.ids.orEmpty()
            fun value(key: String) = external[key]?.jsonPrimitive?.contentOrNull
            val native = value("tvdb") == status.seriesId.toString() || value("imdb") == (meta.imdbId ?: meta.id)
            val parent = TrackingExternalIds(imdb = value("imdb") ?: (meta.imdbId ?: meta.id.takeIf { it.startsWith("tt") }).takeIf { native },
                tmdb = value("tmdb")?.toLongOrNull(), tvdb = value("tvdb"), simkl = value("simkl")?.toLongOrNull())
            entry.seasons.flatMap { season -> season.episodes.mapNotNull { episode ->
                val record = records[episode.ids?.tvdbId]?.singleOrNull() ?: return@mapNotNull null
                val s = season.number ?: return@mapNotNull null
                val e = episode.number ?: return@mapNotNull null
                if (s == 0 && record.officialCoordinates?.season?.let { it > 0 } == true) return@mapNotNull null
                if (!native && (parent.simkl == null && parent.imdb == null ||
                    episode.tvdb?.let { it.season to it.episode } != record.officialCoordinates?.let { it.season to it.episode })) return@mapNotNull null
                TvdbTrackingTarget(TrackingEpisode(s, e, record.title, record.tvdbId, numberingProvider = "simkl"), record.episodeIds.toSet(), parent, entry.media?.title, entry.media?.year)
            } }
        }
    }

    private suspend fun mdbProgressTargets(meta: Meta, contentId: String, rows: List<WatchProgress>): List<TvdbTrackingTarget> {
        val catalogue = meta.episodeOrder?.content.orEmpty()
        val byId = catalogue.associateBy { it.tvdbId }
        val relevant = rows.filter { it.tvdbEpisodeId == null || it.tvdbEpisodeId in byId ||
            (it.contentId == contentId && it.source == WatchProgress.SOURCE_REMOTE_HISTORY) }
        if (relevant.isEmpty()) return emptyList()
        val known = mdbListTargets(meta, emptySet())
        val byTitle by lazy { catalogue.groupBy { trackerEpisodeTitleKey(it.title) } }
        val candidates = mutableSetOf<Long>()
        val unresolved = mutableListOf<WatchProgress>()
        for (row in relevant) {
            if ((row.contentId == contentId && row.isNativeTrackerPause()) || known.any { it.matchesParent(row) &&
                    it.episode.season == row.season && it.episode.number == row.episode }) continue
            val id = row.tvdbEpisodeId?.takeIf(byId::containsKey)
            val title = row.episodeTitle
            when {
                id != null -> byId[id]?.let { candidates.addAll(it.episodeIds) }
                !title.isNullOrBlank() && !byTitle[trackerEpisodeTitleKey(title)].isNullOrEmpty() ->
                    byTitle[trackerEpisodeTitleKey(title)].orEmpty().forEach { candidates.addAll(it.episodeIds) }
                else -> unresolved += row
            }
        }
        val slots = relevant.filter { it.contentId == contentId && it.season != null && it.season >= 0 &&
            it.episode != null && it.episode > 0 }.map { EpisodeCoordinates(it.season!!, it.episode!!) }.toSet()
        val targets = mdbCatalogueTargets(meta, known, candidates, slots)
        val remaining = mutableSetOf<Long>()
        for (row in unresolved) {
            if (targets.any { it.matchesParent(row) && it.episode.season == row.season && it.episode.number == row.episode }) continue
            try {
                val parent = tmdbService.ensureTmdbId(row.contentId, "series")?.toIntOrNull() ?: continue
                val external = tmdb.getTvEpisodeExternalIds(parent, row.season!!, row.episode!!, tmdbService.apiKey()).body()
                byId[external?.tvdbId?.toLong()]?.let { remaining.addAll(it.episodeIds) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
        }
        return mdbCatalogueTargets(meta, targets, remaining)
    }

    private suspend fun mdbListTargets(meta: Meta, sourceIds: Set<Long>): List<TvdbTrackingTarget> {
        val status = meta.episodeOrder ?: return emptyList()
        val content = TvdbTrackerContentIndex(meta)
        val catalogueIds = status.content.mapTo(hashSetOf()) { it.tvdbId }
        val standardTitles by lazy {
            meta.videos.mapNotNull { it.episodeIdentity }.filter { it.contentVerified }.flatMap { it.providerSources }
                .filter { it.providerTvdbEpisodeId != null }.groupBy { it.providerTvdbEpisodeId }
                .mapValues { (_, rows) -> rows.map { it.title }.distinct().singleOrNull() }
        }
        val known = mdbList?.get()?.let { repository ->
            repository.ensureLoaded()
            repository.state.value.snapshot?.watched.orEmpty().mapNotNull { row ->
                // An undated history row can only match a known TVDB record ID.
                // Do not build or scan the series index for unrelated library entries.
                if (row.episodeTvdbId !in catalogueIds) return@mapNotNull null
                val native = row.media.ids.tvdb == status.seriesId || row.media.ids.imdb == (meta.imdbId ?: meta.id)
                if (!native && (row.episodeTvdbId == null || row.episodeTmdbId == null || row.media.ids.tmdb == null)) return@mapNotNull null
                val title = row.episodeTitle ?: if (native &&
                    (row.media.ids.tvdb == null || row.media.ids.tvdb == status.seriesId)) standardTitles[row.episodeTvdbId] else null
                val coverage = content.match(row.episodeTvdbId, title, null) ?: return@mapNotNull null
                val s = row.season ?: return@mapNotNull null
                val e = row.episode ?: return@mapNotNull null
                TvdbTrackingTarget(TrackingEpisode(s, e, title, row.episodeTvdbId,
                    tmdbId = row.episodeTmdbId, numberingProvider = "mdblist"), coverage,
                    TrackingExternalIds(imdb = row.media.ids.imdb, tmdb = row.media.ids.tmdb, tvdb = row.media.ids.tvdb?.toString()))
            }
        }.orEmpty()
        return mdbCatalogueTargets(meta, known, sourceIds)
    }

    private suspend fun mdbCatalogueTargets(meta: Meta, known: List<TvdbTrackingTarget>, ids: Set<Long>,
        slots: Set<EpisodeCoordinates> = emptySet()): List<TvdbTrackingTarget> {
        fun missingSlots(targets: List<TvdbTrackingTarget>) = slots - targets.filter {
            it.parentIds?.tvdb == meta.episodeOrder?.seriesId?.toString() || it.parentIds?.imdb == meta.id
        }.mapNotNull { target -> target.episode.season?.let { EpisodeCoordinates(it, target.episode.number) } }.toSet()
        val missing = ids - known.flatMap { it.contentIds }.toSet()
        val unresolvedSlots = missingSlots(known)
        if (missing.isEmpty() && unresolvedSlots.isEmpty()) return known
        val native = try {
            mdbList?.get()?.episodeCatalogue?.targets(meta, missing, unresolvedSlots).orEmpty()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        val remaining = missing - native.flatMap { it.contentIds }.toSet()
        val translated = if (remaining.isEmpty()) emptyList() else try { tmdbEpisodeTargets(meta, remaining) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        return (known + native + translated).distinct()
    }

    /** Read-only episode translation shared by tracking and Seekr preview lookup. */
    internal suspend fun tmdbEpisodeTargets(meta: Meta, sourceIds: Set<Long>,
        content: TvdbTrackerContentIndex = TvdbTrackerContentIndex(meta)): List<TvdbTrackingTarget> {
        val status = meta.episodeOrder ?: return emptyList()
        // The HTTP client also supplies the active profile's key on builds without a bundled key.
        return status.content.filter { it.officialCoordinates != null && it.episodeIds.any(sourceIds::contains) }.mapNotNull { row ->
            val response = tmdb.findByExternalId(row.tvdbId.toString(), tmdbService.apiKey(), "tvdb_id")
            if (response.code() == 401) return emptyList()
            val result = response.body()?.tvEpisodeResults?.singleOrNull()
                ?: return@mapNotNull null
            val showId = result.showId ?: return@mapNotNull null
            val parent = tmdb.getTvExternalIds(showId, tmdbService.apiKey()).body() ?: return@mapNotNull null
            if (parent.tvdbId?.toLong() != status.seriesId) {
                if (!tvdbAiredDatesAgree(row.aired, result.airDate)) return@mapNotNull null
                val reverse = tmdb.getTvEpisodeExternalIds(showId, result.seasonNumber ?: return@mapNotNull null,
                    result.episodeNumber ?: return@mapNotNull null, tmdbService.apiKey()).body()
                if (reverse?.id != result.id || reverse.tvdbId?.toLong() != row.tvdbId) return@mapNotNull null
            }
            val coverage = content.match(row.tvdbId, result.name ?: result.title, result.airDate) ?: return@mapNotNull null
            val s = result.seasonNumber ?: return@mapNotNull null
            val e = result.episodeNumber ?: return@mapNotNull null
            TvdbTrackingTarget(TrackingEpisode(s, e, result.name ?: result.title,
                tvdbId = row.tvdbId.takeIf { row.episodeIds.toSet() == coverage },
                tmdbId = result.id.toLong(), numberingProvider = "mdblist"), coverage,
                TrackingExternalIds(imdb = parent.imdbId, tmdb = showId.toLong(), tvdb = parent.tvdbId?.toString()))
        }
    }

    /** No selection means the original provider path, including its fallbacks. */
    suspend fun resolveAll(profileId: Int, provider: TrackingProviderId, reference: TrackingMediaReference,
        completed: Boolean? = null, coverageChangesOnly: Boolean = false): List<TrackingMediaReference>? {
        if (reference.catalog?.tvdbCoverageVerified == false) return emptyList()
        if (reference.catalog?.providerDefault == true) return if (coverageChangesOnly) emptyList() else listOf(reference)
        val contentId = reference.catalog?.contentId ?: return listOf(reference)
        val context = reference.catalog.tvdbContext
        if (reference.episode == null || (context == null && !isSelected(profileId, contentId))) return if (coverageChangesOnly) emptyList() else listOf(reference)
        // Playback/scrobble callbacks run on Main. All destination catalogue work,
        // including large Simkl/MDBList snapshots, must stay off that dispatcher.
        return withContext(Dispatchers.Default) {
            resolveSelected(profileId, provider, reference, completed, coverageChangesOnly)
        }
    }

    /** An individual dated play may cover only half of a native episode. The
     * unwatch/mark-watched coverage gate must not discard its paused session. */
    suspend fun resolveWatchEventTargets(profileId: Int, provider: TrackingProviderId,
        reference: TrackingMediaReference, includeCoverage: Boolean = false): List<TrackingMediaReference>? {
        val catalog = reference.catalog ?: return listOf(reference)
        if (!catalog.tvdbCoverageVerified) return null
        if (catalog.providerDefault || reference.episode == null ||
            catalog.tvdbContext == null && !isSelected(profileId, catalog.contentId)) return listOf(reference)
        return withContext(Dispatchers.Default) {
            try {
                val resolved = selectedTargets(profileId, provider, reference) ?: return@withContext null
                resolved.targets.filter { target -> target.contentIds.any(resolved.context.episodeIds::contains) }
                    .map { target ->
                        val native = reference.forTarget(target, resolved.context.seriesId)
                        if (includeCoverage) native.copy(catalog = native.catalog!!.copy(tvdbEpisodeIds = target.contentIds.toList()))
                        else native
                    }.takeIf { it.isNotEmpty() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
    }

    private data class ResolvedTargets(val context: TvdbPlaybackContext, val targets: List<TvdbTrackingTarget>) {
        val weights = context.progressWeights(additionalIds = targets.flatMap { it.contentIds })
        fun supportsProgress(): Boolean = context.episodeIds.progressRanges(context.progressWeights()) ==
            context.episodeIds.progressRanges(weights)
    }

    private suspend fun selectedTargets(profileId: Int, provider: TrackingProviderId, reference: TrackingMediaReference,
        simklOfflineHistory: Boolean = false): ResolvedTargets? {
        val contentId = reference.catalog?.contentId ?: return null
        val episode = reference.episode ?: return null
        val context = reference.catalog.tvdbContext
        val meta = effectiveMetadata(profileId, contentId, reference.catalog.contentType, context) ?: return null
        if (meta.episodeOrder?.content.isNullOrEmpty()) return null
        val videos = meta.videos
        val source = videos.filter { it.hasResolvedSource && (context?.episodeId == null || it.episodeIdentity?.tvdbEpisodeId == context.episodeId) &&
            (reference.catalog.videoId == null || it.id == reference.catalog.videoId) &&
            it.sourceSeason == episode.season && it.sourceEpisode == episode.number }
            .distinctEpisodeSources().singleOrNull() ?: return null
        val sourceIds = source.episodeIdentity?.trackingEpisodeIds?.toSet() ?: return null
        val records = meta.episodeOrder.content.associateBy { it.tvdbId }
        val supplied = context?.episodeIds ?: reference.catalog.tvdbEpisodeIds
        val ids = supplied?.flatMap { records[it]?.episodeIds ?: listOf(it) }?.toSet() ?: sourceIds
        if (ids.isEmpty() || ids != sourceIds) return null
        val targets = when (provider) {
            TrackingProviderId.TRAKT -> traktTargets(profileId, meta, ids)
            TrackingProviderId.SIMKL -> simklTargets(meta).let { known ->
                if (simklOfflineHistory && reference.kind == TrackingMediaKind.SHOW) meta.episodeOrder.simklHistoryTargets(ids, known) else known
            }
            TrackingProviderId.MDBLIST -> mdbListTargets(meta, ids)
            TrackingProviderId.FLOPPY, TrackingProviderId.WETRAKR -> emptyList()
        }.filter { it.contentIds.any(ids::contains) }
        if (!targets.flatMap { it.contentIds }.containsAll(ids)) return null
        if (ids.any { id -> targets.count { id in it.contentIds } != 1 }) return null
        return ResolvedTargets(context?.copy(episodeIds = ids.toList()) ?: source.tvdbPlaybackContext() ?: return null, targets)
    }

    private fun TrackingMediaReference.forTarget(target: TvdbTrackingTarget, seriesId: Long): TrackingMediaReference {
        val parent = target.parentIds
        val nativeId = parent?.imdb ?: parent?.tmdb?.let { "tmdb:$it" } ?: parent?.trakt?.let { "trakt:$it" }
            ?: parent?.simkl?.let { "simkl:$it" } ?: parent?.tvdb?.let { "tvdb:$it" } ?: catalog!!.contentId
        return copy(title = target.parentTitle ?: title, year = target.parentYear ?: year,
            episode = target.episode, ids = parent ?: ids.copy(tvdb = seriesId.toString()),
            catalog = catalog!!.copy(contentId = nativeId, videoId = "$nativeId:${target.episode.season}:${target.episode.number}",
                tvdbContext = null, tvdbEpisodeIds = null, providerDefault = true))
    }

    internal suspend fun offlineHistoryTargets(profileId: Int, provider: TrackingProviderId,
        reference: TrackingMediaReference, watchedAt: Long): List<TrackingMediaReference>? {
        val catalog = reference.catalog ?: return listOf(reference)
        if (!catalog.tvdbCoverageVerified) return emptyList()
        if (catalog.providerDefault || reference.episode == null ||
            catalog.tvdbContext == null && !isSelected(profileId, catalog.contentId)) return listOf(reference)
        return withContext(Dispatchers.Default) {
            resolveSelected(profileId, provider, reference, completed = true, coverageChangesOnly = false,
                simklOfflineHistory = provider == TrackingProviderId.SIMKL, completedThrough = watchedAt)
        }
    }

    private suspend fun resolveSelected(profileId: Int, provider: TrackingProviderId, reference: TrackingMediaReference,
        completed: Boolean?, coverageChangesOnly: Boolean, simklOfflineHistory: Boolean = false, completedThrough: Long = Long.MAX_VALUE): List<TrackingMediaReference>? {
        return try {
            val resolved = selectedTargets(profileId, provider, reference, simklOfflineHistory) ?: return null
            // Supported scrobblers handle compound completion too. Automatic history
            // fallback must not write the same watch a second time.
            if (coverageChangesOnly && resolved.supportsProgress()) return emptyList()
            val ids = resolved.context.episodeIds.toSet()
            val prior = if (completed == true) local?.getAllRawEntries(profileId)?.values.orEmpty()
                .filter { it.contentId == reference.catalog!!.contentId && it.lastWatched <= completedThrough }
                .flatMap { it.tvdbWatchedIds }.toSet() else emptySet()
            eligibleTvdbTargets(ids, resolved.targets, completed, prior).map { target ->
                val native = reference.forTarget(target, resolved.context.seriesId)
                if (completedThrough == Long.MAX_VALUE) native else native.copy(
                    catalog = native.catalog?.copy(tvdbEpisodeIds = target.contentIds.toList()))
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }

    suspend fun scrobbleEvents(provider: TrackingProviderId, action: TrackingScrobbleAction, event: TrackingScrobbleEvent,
        progressOnly: Boolean = false): List<Pair<TrackingScrobbleAction, TrackingScrobbleEvent>>? {
        val reference = event.media
        if (!event.progressPercent.isFinite() || reference.catalog?.tvdbCoverageVerified == false) return emptyList()
        val profileId = profiles.activeProfileId.value
        if (reference.catalog?.providerDefault == true || reference.catalog == null || reference.episode == null ||
            reference.catalog.tvdbContext == null && !isSelected(profileId, reference.catalog.contentId)) return listOf(action to event)
        return withContext(Dispatchers.Default) {
            try {
                val resolved = selectedTargets(profileId, provider, reference) ?: return@withContext null
                if (!resolved.supportsProgress()) return@withContext emptyList()
                val context = resolved.context
                val ids = context.episodeIds.toSet()
                if (resolved.targets.size == 1 && resolved.targets.single().contentIds == ids) {
                    return@withContext listOf(action to event.copy(media = reference.forTarget(resolved.targets.single(), context.seriesId)))
                }
                if (!progressOnly && action != TrackingScrobbleAction.START && event.progressPercent >= WatchProgress.COMPLETED_THRESHOLD * 100) {
                    val prior = local?.getAllRawEntries(profileId)?.values.orEmpty()
                        .filter { it.contentId == reference.catalog.contentId }.flatMap { it.tvdbWatchedIds }.toSet()
                    val complete = eligibleTvdbTargets(ids, resolved.targets, true, prior)
                    if (complete.isNotEmpty()) return@withContext complete.map {
                        TrackingScrobbleAction.STOP to event.copy(media = reference.forTarget(it, context.seriesId), progressPercent = 100.0)
                    }
                }
                val activeId = context.activeProgressPart(event.progressPercent, resolved.weights) ?: return@withContext emptyList()
                val target = resolved.targets.singleOrNull { activeId in it.contentIds } ?: return@withContext emptyList()
                val missingPrefix = target.contentIds.takeWhile { it != activeId } - context.episodeIds.toSet()
                if (missingPrefix.isNotEmpty()) {
                    val prior = local?.getAllRawEntries(profileId)?.values.orEmpty()
                        .filter { it.contentId == reference.catalog.contentId }.flatMap { it.tvdbWatchedIds }.toSet()
                    if (!prior.containsAll(missingPrefix) && !(provider == TrackingProviderId.TRAKT &&
                        traktProgress?.get()?.hasWatchedNativeEpisode(profileId, target.parentIds?.trakt,
                            target.episode.season, target.episode.number) == true)) return@withContext emptyList()
                }
                val fraction = projectTvdbFraction(context.episodeIds, target.contentIds.toList(), resolved.weights,
                    (event.progressPercent / 100).coerceIn(0.0, 1.0)) ?: return@withContext emptyList()
                val mapped = event.copy(media = reference.forTarget(target, context.seriesId),
                    progressPercent = (fraction * 100).coerceIn(0.0, 79.0), allowCompletion = false)
                listOf((if (action == TrackingScrobbleAction.START) action else TrackingScrobbleAction.PAUSE) to mapped)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
    }

}

internal fun WatchProgress.isNativeTrackerPause(): Boolean = tvdbContext == null && !providerDefaultPlayback && when (source) {
    WatchProgress.SOURCE_TRAKT_PLAYBACK -> traktEpisodeId != null
    WatchProgress.SOURCE_SIMKL_PLAYBACK -> trackingProviderId == "simkl"
    WatchProgress.SOURCE_REMOTE_PLAYBACK -> trackingProviderId == "mdblist"
    else -> false
}
