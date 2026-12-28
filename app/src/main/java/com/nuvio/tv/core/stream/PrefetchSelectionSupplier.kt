package com.nuvio.tv.core.stream

import android.os.SystemClock
import com.nuvio.tv.core.player.AutoPlaySelection
import com.nuvio.tv.core.player.PrefetchedSelection
import com.nuvio.tv.core.player.SelectionSnapshot
import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.data.local.BingeGroupCacheDataStore
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.AddonRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Local ranking of already obtained source metadata; never resolves or opens media. */
@Singleton
class PrefetchSelectionSupplier @Inject constructor(
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val addonRepository: AddonRepository,
    private val bingeGroupCacheDataStore: BingeGroupCacheDataStore,
    private val debridSettingsDataStore: DebridSettingsDataStore,
    private val streamBadgePresentation: com.nuvio.tv.core.streams.StreamBadgePresentation,
    private val serverStreams: com.nuvio.tv.data.mediaserver.ServerStreams,
    private val rulesSource: com.nuvio.tv.core.streamrules.StreamRulesSource = com.nuvio.tv.core.streamrules.StreamRulesSource.TODAY
) {

    private val signalStore = SourcePrefetchSignalStore()

    /** Hero-target source line reports the locally ranked candidate, never link readiness. */
    val uiSignals: StateFlow<SourcePrefetchSignal?> = signalStore.signals

    /** Call before the page shows the line for [uiKey] again, so it opens on searching and not on the last visit's "nothing found". */
    fun searchStarting(uiKey: String) = signalStore.forgetEmpty(uiKey)

    /** Call once the search behind the line for [uiKey] has stopped because another took over. */
    fun searchDropped(uiKey: String) = signalStore.endUnanswered(uiKey)

    /** Asks what SeaDex lists for an anime title while its sources are searched, so the answer can be in when they are ranked. */
    suspend fun prepareFor(title: com.nuvio.tv.core.streamrules.TitleRef) {
        if (!title.anime || playerSettingsDataStore.playerSettings.first().streamAutoPlayMode == StreamAutoPlayMode.MANUAL) return
        rulesSource.nowFor(title)
    }

    /** Auto play never picks from a plugin, so its pick is final once the add-ons and servers have answered. */
    suspend fun leavesPluginsOut(): Boolean =
        playerSettingsDataStore.playerSettings.first().streamAutoPlaySource == StreamAutoPlaySource.INSTALLED_ADDONS_ONLY

    /** Cache the winner and its settings snapshot for validation at the Play press. */
    suspend fun rankForPrefetch(
        groups: List<AddonStreams>,
        contentId: String?,
        season: Int?,
        episode: Int?,
        runtimeMs: Long?,
        bingeOverride: String? = null,
        uiKey: String? = null,
        type: String? = null,
        videoId: String? = null,
        originalLanguage: String? = null,
        genres: List<String>? = null,
        episodes: List<com.nuvio.tv.domain.model.Video>? = null,
        keepLine: Boolean = false,
        name: String? = null
    ): PrefetchedSelection? {
        val generation = uiKey?.let { signalStore.begin(it, keepLine) }
        try {
            return rankAndPublish(groups, contentId, season, episode, runtimeMs, bingeOverride, uiKey, generation, type, videoId,
                originalLanguage, genres, episodes, name)
        } catch (e: Throwable) {
            signalStore.failed(generation)
            throw e
        }
    }

    private suspend fun rankAndPublish(
        groups: List<AddonStreams>,
        contentId: String?,
        season: Int?,
        episode: Int?,
        runtimeMs: Long?,
        bingeOverride: String?,
        uiKey: String?,
        generation: Long?,
        type: String?,
        videoId: String?,
        originalLanguage: String?,
        genres: List<String>?,
        episodes: List<com.nuvio.tv.domain.model.Video>?,
        name: String?
    ): PrefetchedSelection? {
        val rankT0 = SystemClock.elapsedRealtime()
        val preferredServerNames = if (type != null && videoId != null) {
            serverStreams.preferredSourceNames(type, videoId)
        } else {
            emptySet()
        }
        val serverFirstNames = if (type != null && videoId != null) {
            serverStreams.autoPlayFirstNames(type, videoId)
        } else {
            emptySet()
        }
        val anime = com.nuvio.tv.core.streamrules.TitleKind.isAnime(type, genres, contentId ?: videoId)
        val airingSeason = com.nuvio.tv.core.streamrules.TitleKind.airingSeason(season, episodes)
        val selection = rank(groups, contentId, runtimeMs, bingeOverride, preferredServerNames, serverFirstNames, originalLanguage, anime, airingSeason,
            com.nuvio.tv.core.streamrules.TitleRef.of(type, contentId, videoId, season, episode, genres, originalLanguage, name))
        // Local ranking excludes provider resolution and media I/O.
        val winnerLabel = if (selection == null) "none" else "yes"
        android.util.Log.i(
            TAG,
            "PREFETCH rank_only winner=$winnerLabel " +
                "ms=${SystemClock.elapsedRealtime() - rankT0}"
        )
        if (selection == null) {
            if (uiKey != null) {
                signalStore.publish(generation, SourcePrefetchSignal(uiKey, SourcePrefetchPhase.EMPTY, null))
            }
            return null
        }
        if (uiKey != null) {
            val facts = selection.snapshot.preferences?.let {
                com.nuvio.tv.core.debrid.DirectDebridStreamFilter.factsFor(selection.winner, it)
            }
            val badges = streamBadgePresentation.badgesFor(selection.winner)
            val (sizeBytes, decimalSize) = sourceLineFileSize(selection.winner)
            val rankedSignal = SourcePrefetchSignal(uiKey, SourcePrefetchPhase.RANKED, facts, badges,
                sizeBytes, decimalFileSize = decimalSize, bestMatch = selection.snapshot.rulesVersion != 0L)
            signalStore.publish(generation, rankedSignal)
        }
        // Ranking is local. Provider create/resolve/unrestrict and media URL access
        // require explicit playback selection, including addon-provided direct URLs.
        return selection
    }

    /**
     * Every input is read HERE and snapshotted; the stream screen compares its
     * own snapshot before consuming the winner, so a setting that moved in
     * between discards the cached pick rather than acting on a stale one.
     *
     * The ordering step is not optional: StreamQualityRank.rank is a stable
     * sort, so incoming order decides ties. Ranking the raw scrape output would
     * break ties differently from the presented list.
     */
    private suspend fun rank(
        groups: List<AddonStreams>,
        contentId: String?,
        runtimeMs: Long?,
        bingeOverride: String?,
        preferredServerNames: Set<String>,
        serverFirstNames: Set<String> = emptySet(),
        originalLanguage: String? = null,
        anime: Boolean = false,
        airingSeason: Int? = null,
        title: com.nuvio.tv.core.streamrules.TitleRef
    ): PrefetchedSelection? {
        val settings = playerSettingsDataStore.playerSettings.first()
        if (settings.streamAutoPlayMode == StreamAutoPlayMode.MANUAL) return null

        val installedAddonOrder = addonRepository.getInstalledAddons()
            .first()
            .enabledAddons()
            .map { it.displayName }

        // A caller that KNOWS the group the press will prefer supplies
        // it. The binge lookahead does -- it is running inside the playback
        // whose group the next-episode path will match against -- and
        // without it the two disagree whenever Prefer Binge Group is on and
        // Reuse Binge Group is off. The lookahead then pre-resolves a
        // different stream from the one the press selects, so the press
        // misses DirectDebridResolver's cache and the prewarm warms the
        // wrong node, costing seconds. The cache-backed derivation stays the
        // default for the three callers with no playback in progress.
        val preferredBingeGroup = bingeOverride ?: if (
            settings.streamAutoPlayPreferBingeGroupForNextEpisode &&
            settings.streamAutoPlayReuseBingeGroup
        ) {
            contentId?.let { bingeGroupCacheDataStore.get(it) }
        } else {
            null
        }

        val preferences = debridSettingsDataStore.settings.first().streamPreferences
        val rules = rulesSource.nowFor(title)

        val inputs = AutoPlaySelection.Inputs(
            mode = settings.streamAutoPlayMode,
            regexPattern = settings.streamAutoPlayRegex,
            source = settings.streamAutoPlaySource,
            installedAddonNames = installedAddonOrder.toSet(),
            selectedAddons = settings.streamAutoPlaySelectedAddons,
            selectedPlugins = settings.streamAutoPlaySelectedPlugins,
            preferredBingeGroup = preferredBingeGroup,
            listSort = settings.streamListSort
        )

        // Same server order as the stream screen, so a winner ranked here also holds there.
        val ordered = StreamAutoPlaySelector.orderAddonStreams(groups, installedAddonOrder, preferredServerNames)
        val allStreams = ordered.flatMap { it.streams }
        // A server set to go first wins here too, as on the stream screen, so no other link is readied for it.
        val winner = com.nuvio.tv.core.player.serverFirstPick(allStreams, serverFirstNames) { own ->
            AutoPlaySelection.select(streams = own, inputs = inputs.allowing(serverFirstNames), debridStreamPreferences = preferences, runtimeMs = runtimeMs, rules = rules,
                originalLanguage = originalLanguage, anime = anime, airingSeason = airingSeason)
        } ?: AutoPlaySelection.select(
            streams = allStreams,
            inputs = inputs,
            debridStreamPreferences = preferences,
            runtimeMs = runtimeMs,
            rules = rules,
            originalLanguage = originalLanguage,
            anime = anime,
            airingSeason = airingSeason
        ) ?: return null

        return PrefetchedSelection(
            snapshot = SelectionSnapshot(
                inputs = inputs,
                installedAddonOrder = installedAddonOrder,
                preferences = preferences,
                preferredServerNames = preferredServerNames,
                rulesVersion = AutoPlaySelection.rulesVersion(rules),
                runtimeMs = AutoPlaySelection.rankedLength(rules, runtimeMs)
            ),
            winner = winner,
            candidates = allStreams
        )
    }

    private companion object {
        // Logged under StreamPrefetch rather than a per-ViewModel tag: these are
        // prefetch-phase events and belong beside PREFETCH rank in the log.
        const val TAG = "StreamPrefetch"
    }
}
