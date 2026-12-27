package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.ScoreSource
import coil3.imageLoader
import android.util.Log
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.poster.patternForScreen
import com.nuvio.tv.core.poster.withCustomPosterUrls
import com.nuvio.tv.core.tmdb.TmdbEnrichment
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.trailer.TrailerPlaybackFailures
import com.nuvio.tv.data.trailer.isTrailerPreviewLinkExpired
import com.nuvio.tv.data.trailer.isTrailerPreviewMissFresh
import com.nuvio.tv.data.trailer.lookupTrailerPreview
import com.nuvio.tv.data.trailer.retryTrailerPreviewAfterFailure
import com.nuvio.tv.data.trailer.trailerPreviewLookupSettleMs
import com.nuvio.tv.data.trailer.trailerPreviewMissTimestamp
import com.nuvio.tv.data.trailer.trailerPreviewYtIds
import com.nuvio.tv.domain.model.FocusedPosterTrailerPlaybackTarget
import com.nuvio.tv.domain.model.HomeImdbRatingsVisibility
import com.nuvio.tv.domain.model.DetailImdbRatingsVisibility
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.TmdbSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.nuvio.tv.data.repository.MetaCaller
import kotlinx.coroutines.withContext
import java.time.Instant

private const val TMDB_HERO_ENRICHMENT_CONCURRENCY = 4

private data class CoreLayoutPrefs(
    val layout: HomeLayout,
    val heroCatalogKeys: List<String>,
    val heroSectionEnabled: Boolean,
    val posterLabelsEnabled: Boolean,
    val modernPosterLabelsEnabled: Boolean,
    val catalogAddonNameEnabled: Boolean,
    val catalogTypeSuffixEnabled: Boolean,
    val classicFocusGradientEnabled: Boolean,
    val hideUnreleasedContent: Boolean,
    val showFullReleaseDate: Boolean
)

private data class FocusedBackdropPrefs(
    val expandEnabled: Boolean,
    val expandDelaySeconds: Int,
    val trailerEnabled: Boolean,
    val trailerMuted: Boolean,
    val trailerPlaybackTarget: FocusedPosterTrailerPlaybackTarget
)

private data class LayoutUiPrefs(
    val layout: HomeLayout,
    val heroCatalogKeys: List<String>,
    val heroSectionEnabled: Boolean,
    val posterLabelsEnabled: Boolean,
    val modernPosterLabelsEnabled: Boolean,
    val catalogAddonNameEnabled: Boolean,
    val catalogTypeSuffixEnabled: Boolean,
    val classicFocusGradientEnabled: Boolean,
    val hideUnreleasedContent: Boolean,
    val showFullReleaseDate: Boolean,
    val modernLandscapePostersEnabled: Boolean,
    val alwaysShowLandscapeClearlogo: Boolean = false,
    val addonLandscapeBackdropLogo: Boolean = false,
    val heroDescriptionAutoScrollEnabled: Boolean = false,
    val modernHeroFullScreenBackdropEnabled: Boolean,
    val homeImdbRatingsVisibility: HomeImdbRatingsVisibility,
    val detailImdbRatingsVisibility: DetailImdbRatingsVisibility = DetailImdbRatingsVisibility.SHOW_ALL,
    val focusedBackdropExpandEnabled: Boolean,
    val focusedBackdropExpandDelaySeconds: Int,
    val focusedBackdropTrailerEnabled: Boolean,
    val focusedBackdropTrailerMuted: Boolean,
    val focusedBackdropTrailerPlaybackTarget: FocusedPosterTrailerPlaybackTarget,
    val posterCardWidthDp: Int,
    val posterCardHeightDp: Int,
    val posterCardCornerRadiusDp: Int
)

private data class ModernLayoutPrefs(
    val landscapePosters: Boolean,
    val fullScreenBackdrop: Boolean,
    val homeImdbRatingsVisibility: HomeImdbRatingsVisibility,
    val alwaysShowLandscapeClearlogo: Boolean,
    val addonLandscapeBackdropLogo: Boolean,
    val detailImdbRatingsVisibility: DetailImdbRatingsVisibility = DetailImdbRatingsVisibility.SHOW_ALL,
)

@OptIn(FlowPreview::class)
internal fun HomeViewModel.observeLayoutPreferencesPipeline() {
    val coreLayoutPrefsFlow = combine(
        combine(
            layoutPreferenceDataStore.selectedLayout,
            layoutPreferenceDataStore.heroCatalogSelections,
            layoutPreferenceDataStore.heroSectionEnabled,
            combine(
                layoutPreferenceDataStore.posterLabelsEnabled,
                layoutPreferenceDataStore.modernPosterLabelsEnabled,
                ::Pair
            ),
            layoutPreferenceDataStore.catalogAddonNameEnabled
        ) { layout, heroCatalogKeys, heroSectionEnabled, (posterLabelsEnabled, modernPosterLabelsEnabled), catalogAddonNameEnabled ->
            CoreLayoutPrefs(
                layout = layout,
                heroCatalogKeys = heroCatalogKeys,
                heroSectionEnabled = heroSectionEnabled,
                posterLabelsEnabled = posterLabelsEnabled,
                modernPosterLabelsEnabled = modernPosterLabelsEnabled,
                catalogAddonNameEnabled = catalogAddonNameEnabled,
                catalogTypeSuffixEnabled = true,
                classicFocusGradientEnabled = false,
                hideUnreleasedContent = false,
                showFullReleaseDate = true
            )
        },
        layoutPreferenceDataStore.catalogTypeSuffixEnabled,
        layoutPreferenceDataStore.hideUnreleasedContent,
        layoutPreferenceDataStore.showFullReleaseDate,
        layoutPreferenceDataStore.classicFocusGradientEnabled
    ) { corePrefs, catalogTypeSuffixEnabled, hideUnreleasedContent, showFullReleaseDate, classicFocusGradientEnabled ->
        corePrefs.copy(
            catalogTypeSuffixEnabled = catalogTypeSuffixEnabled,
            classicFocusGradientEnabled = classicFocusGradientEnabled,
            hideUnreleasedContent = hideUnreleasedContent,
            showFullReleaseDate = showFullReleaseDate
        )
    }

    val focusedBackdropPrefsFlow = combine(
        layoutPreferenceDataStore.focusedPosterBackdropExpandEnabled,
        layoutPreferenceDataStore.focusedPosterBackdropExpandDelaySeconds,
        layoutPreferenceDataStore.focusedPosterBackdropTrailerEnabled,
        layoutPreferenceDataStore.focusedPosterBackdropTrailerMuted,
        layoutPreferenceDataStore.focusedPosterBackdropTrailerPlaybackTarget
    ) { expandEnabled, expandDelaySeconds, trailerEnabled, trailerMuted, trailerPlaybackTarget ->
        FocusedBackdropPrefs(
            expandEnabled = expandEnabled,
            expandDelaySeconds = expandDelaySeconds,
            trailerEnabled = trailerEnabled,
            trailerMuted = trailerMuted,
            trailerPlaybackTarget = trailerPlaybackTarget
        )
    }

    val modernLayoutPrefsFlow = combine(
        layoutPreferenceDataStore.modernLandscapePostersEnabled,
        layoutPreferenceDataStore.modernHeroFullScreenBackdropEnabled,
        layoutPreferenceDataStore.homeImdbRatingsVisibility,
        combine(
            layoutPreferenceDataStore.alwaysShowLandscapeClearlogo,
            layoutPreferenceDataStore.addonLandscapeBackdropLogo,
            ::Pair
        ),
        layoutPreferenceDataStore.detailImdbRatingsVisibility
    ) { landscapePosters, fullScreenBackdrop, homeImdbRatingsVisibility, (alwaysShowLandscapeClearlogo, addonLandscapeBackdropLogo), detailImdbRatingsVisibility ->
        ModernLayoutPrefs(
            landscapePosters = landscapePosters,
            fullScreenBackdrop = fullScreenBackdrop,
            homeImdbRatingsVisibility = homeImdbRatingsVisibility,
            alwaysShowLandscapeClearlogo = alwaysShowLandscapeClearlogo,
            addonLandscapeBackdropLogo = addonLandscapeBackdropLogo,
            detailImdbRatingsVisibility = detailImdbRatingsVisibility,
        )
    }

    val baseLayoutUiPrefsFlow = combine(
        coreLayoutPrefsFlow,
        focusedBackdropPrefsFlow,
        layoutPreferenceDataStore.posterCardWidthDp,
        layoutPreferenceDataStore.posterCardHeightDp,
        layoutPreferenceDataStore.posterCardCornerRadiusDp
    ) { corePrefs, focusedBackdropPrefs, posterCardWidthDp, posterCardHeightDp, posterCardCornerRadiusDp ->
        LayoutUiPrefs(
            layout = corePrefs.layout,
            heroCatalogKeys = corePrefs.heroCatalogKeys,
            heroSectionEnabled = corePrefs.heroSectionEnabled,
            posterLabelsEnabled = corePrefs.posterLabelsEnabled,
            modernPosterLabelsEnabled = corePrefs.modernPosterLabelsEnabled,
            catalogAddonNameEnabled = corePrefs.catalogAddonNameEnabled,
            catalogTypeSuffixEnabled = corePrefs.catalogTypeSuffixEnabled,
            classicFocusGradientEnabled = corePrefs.classicFocusGradientEnabled,
            hideUnreleasedContent = corePrefs.hideUnreleasedContent,
            showFullReleaseDate = corePrefs.showFullReleaseDate,
            modernLandscapePostersEnabled = false,
            modernHeroFullScreenBackdropEnabled = false,
            homeImdbRatingsVisibility = HomeImdbRatingsVisibility.SHOW_ALL,
            focusedBackdropExpandEnabled = focusedBackdropPrefs.expandEnabled,
            focusedBackdropExpandDelaySeconds = focusedBackdropPrefs.expandDelaySeconds,
            focusedBackdropTrailerEnabled = focusedBackdropPrefs.trailerEnabled &&
                AppFeaturePolicy.inAppTrailerPlaybackEnabled,
            focusedBackdropTrailerMuted = focusedBackdropPrefs.trailerMuted,
            focusedBackdropTrailerPlaybackTarget = focusedBackdropPrefs.trailerPlaybackTarget,
            posterCardWidthDp = posterCardWidthDp,
            posterCardHeightDp = posterCardHeightDp,
            posterCardCornerRadiusDp = posterCardCornerRadiusDp
        )
    }

    viewModelScope.launch {
        var emittedInitialLayoutPrefs = false
        combine(
            baseLayoutUiPrefsFlow,
            modernLayoutPrefsFlow,
            layoutPreferenceDataStore.heroDescriptionAutoScrollEnabled
        ) { basePrefs, modernPrefs, heroDescriptionAutoScrollEnabled ->
            basePrefs.copy(
                modernLandscapePostersEnabled = modernPrefs.landscapePosters,
                modernHeroFullScreenBackdropEnabled = modernPrefs.fullScreenBackdrop,
                homeImdbRatingsVisibility = modernPrefs.homeImdbRatingsVisibility,
                alwaysShowLandscapeClearlogo = modernPrefs.alwaysShowLandscapeClearlogo,
                addonLandscapeBackdropLogo = modernPrefs.addonLandscapeBackdropLogo,
                detailImdbRatingsVisibility = modernPrefs.detailImdbRatingsVisibility,
                heroDescriptionAutoScrollEnabled = heroDescriptionAutoScrollEnabled,
            )
        }
            .distinctUntilChanged()
            .debounce {
                if (!emittedInitialLayoutPrefs) {
                    emittedInitialLayoutPrefs = true
                    0L
                } else {
                    300L
                }
            }
            .collectLatest { prefs ->
                val effectivePosterLabelsEnabled = if (prefs.layout == HomeLayout.MODERN) {
                    prefs.modernPosterLabelsEnabled
                } else {
                    prefs.posterLabelsEnabled
                }
                val previousState = _uiState.value
                val heroKeysChanged = currentHeroCatalogKeys != prefs.heroCatalogKeys
                val shouldRefreshCatalogPresentation =
                    heroKeysChanged ||
                        previousState.heroSectionEnabled != prefs.heroSectionEnabled ||
                        previousState.homeLayout != prefs.layout ||
                        previousState.hideUnreleasedContent != prefs.hideUnreleasedContent ||
                        previousState.posterCardWidthDp != prefs.posterCardWidthDp ||
                        previousState.homeImdbRatingsVisibility != prefs.homeImdbRatingsVisibility
                currentHeroCatalogKeys = prefs.heroCatalogKeys
                // Reset focus state when layout changes so the outgoing
                // layout's onDispose doesn't poison the incoming layout
                // (e.g., Modern dispose saves hasSavedFocus=true right
                // before Classic composes, preventing hero initial focus).
                if (previousState.layoutPreferencesReady && previousState.homeLayout != prefs.layout) {
                    // Suppress the outgoing layout's onDispose from saving
                    // stale focus state before the incoming layout composes.
                    suppressFocusSave = true
                    clearFocusState()
                }
                _uiState.update {
                    it.copy(
                        layoutPreferencesReady = true,
                        homeLayout = prefs.layout,
                        heroCatalogKeys = prefs.heroCatalogKeys,
                        heroSectionEnabled = prefs.heroSectionEnabled,
                        posterLabelsEnabled = effectivePosterLabelsEnabled,
                        catalogAddonNameEnabled = prefs.catalogAddonNameEnabled,
                        catalogTypeSuffixEnabled = prefs.catalogTypeSuffixEnabled,
                        classicFocusGradientEnabled = prefs.classicFocusGradientEnabled && prefs.layout == HomeLayout.CLASSIC,
                        hideUnreleasedContent = prefs.hideUnreleasedContent,
                        showFullReleaseDate = prefs.showFullReleaseDate,
                        modernLandscapePostersEnabled = prefs.modernLandscapePostersEnabled,
                        alwaysShowLandscapeClearlogo = prefs.alwaysShowLandscapeClearlogo,
                        addonLandscapeBackdropLogo = prefs.addonLandscapeBackdropLogo,
                        heroDescriptionAutoScrollEnabled = prefs.heroDescriptionAutoScrollEnabled,
                        modernHeroFullScreenBackdropEnabled = prefs.modernHeroFullScreenBackdropEnabled,
                        homeImdbRatingsVisibility = prefs.homeImdbRatingsVisibility,
                        detailImdbRatingsVisibility = prefs.detailImdbRatingsVisibility,
                        focusedPosterBackdropExpandEnabled = prefs.focusedBackdropExpandEnabled,
                        focusedPosterBackdropExpandDelaySeconds = prefs.focusedBackdropExpandDelaySeconds,
                        focusedPosterBackdropTrailerEnabled = prefs.focusedBackdropTrailerEnabled,
                        focusedPosterBackdropTrailerMuted = prefs.focusedBackdropTrailerMuted,
                        focusedPosterBackdropTrailerPlaybackTarget = prefs.focusedBackdropTrailerPlaybackTarget,
                        posterCardWidthDp = prefs.posterCardWidthDp,
                        posterCardHeightDp = prefs.posterCardHeightDp,
                        posterCardCornerRadiusDp = prefs.posterCardCornerRadiusDp
                    )
                }
                if (shouldRefreshCatalogPresentation) {
                    // When switching to GRID layout, load all pending lazy catalogs
                    // since grid doesn't support placeholder shimmer rows.
                    if (prefs.layout == HomeLayout.GRID) {
                        loadAllPendingLazyCatalogs()
                    }
                    // When hero catalog keys change, load any hero catalogs
                    // not yet in catalogsMap (e.g., after startup race or
                    // when user changes hero selection in settings).
                    if (heroKeysChanged && prefs.heroCatalogKeys.isNotEmpty()) {
                        loadHeroCatalogsPipeline()
                    } else {
                        scheduleUpdateCatalogRows()
                    }
                }
            }
    }
}

private data class ContinueWatchingPosterInput(
    val enabled: Boolean,
    val pattern: String,
    val screens: Set<CustomPosterScreen>,
    val continueWatchingItems: List<ContinueWatchingItem>,
    val upcomingItems: List<ContinueWatchingItem>,
    val episodesLeft: Boolean = false,
    val episodeLists: Map<String, Set<Pair<Int, Int>>> = emptyMap(),
)

private data class ContinueWatchingPosterOverlay(
    val continueWatchingItems: List<ContinueWatchingItem>,
    val upcomingItems: List<ContinueWatchingItem>,
)

@OptIn(FlowPreview::class)
internal fun HomeViewModel.observeModernHomePresentationPipeline() {
    viewModelScope.launch {
        // Poster URLs are resolved only when the list or the pattern changes.
        // uiState also emits on focus and catalog updates; resolving there
        // reran placeholder replacement for every row on each scroll step.
        val posterOverlay = uiState
            .map { state ->
                ContinueWatchingPosterInput(
                    enabled = state.continueWatchingEnabled,
                    pattern = state.customPosterUrlPattern,
                    screens = state.customPosterEnabledScreens,
                    continueWatchingItems = state.continueWatchingItems,
                    upcomingItems = state.shownUpcomingItems,
                )
            }
            .combine(layoutPreferenceDataStore.cwEpisodesLeftEnabled) { input, episodesLeft ->
                input.copy(episodesLeft = episodesLeft)
            }
            .combine(cwEpisodeLists) { input, lists ->
                if (input.episodesLeft) input.copy(episodeLists = lists) else input
            }
            .distinctUntilChanged()
            .map { input ->
                if (!input.enabled) {
                    ContinueWatchingPosterOverlay(emptyList(), emptyList())
                } else {
                    val pattern = patternForScreen(
                        input.pattern,
                        CustomPosterScreen.CONTINUE_WATCHING,
                        input.screens,
                    )
                    val main = input.continueWatchingItems.withCustomPosterUrls(pattern)
                    ContinueWatchingPosterOverlay(
                        continueWatchingItems = if (input.episodesLeft) main.withEpisodesLeft(input.episodeLists) else main,
                        upcomingItems = input.upcomingItems.withCustomPosterUrls(pattern),
                    )
                }
            }
            .distinctUntilChanged()

        combine(uiState, _currentLocaleTag, posterOverlay) { state, localeTag, overlay ->
                ModernHomePresentationInput(
                    homeRows = state.homeRows,
                    catalogRows = state.catalogRows,
                    continueWatchingItems = overlay.continueWatchingItems,
                    upcomingItems = overlay.upcomingItems,
                    comingUpItems = state.comingUpItems,
                    useLandscapePosters = state.modernLandscapePostersEnabled,
                    showCatalogTypeSuffix = state.catalogTypeSuffixEnabled,
                    showFullReleaseDate = state.showFullReleaseDate,
                    showImdbRatings = state.homeImdbRatingsVisibility.showRatings,
                    detailImdbRatingsVisibility = state.detailImdbRatingsVisibility,
                    localeTag = localeTag
                )
            }
            // Compare by row structure only (keys + item counts), not by
            // item content.  TMDB/meta enrichment changes item fields but
            // not the row structure — the hero section reads enriched data
            // via lastEnrichedPreview instead.
            .distinctUntilChanged { old, new ->
                old.homeRows === new.homeRows
                    && old.continueWatchingItems == new.continueWatchingItems
                    && old.upcomingItems == new.upcomingItems
                    && old.comingUpItems == new.comingUpItems
                    && old.useLandscapePosters == new.useLandscapePosters
                    && old.showCatalogTypeSuffix == new.showCatalogTypeSuffix
                    && old.showFullReleaseDate == new.showFullReleaseDate
                    && old.showImdbRatings == new.showImdbRatings
                    && old.localeTag == new.localeTag
                    && old.catalogRows.size == new.catalogRows.size
            }
            .debounce { input ->
                // Use a longer debounce while catalogs are still loading to
                // avoid repeated expensive presentation builds during the
                // initial burst of catalog arrivals. The first rows publish at once.
                if (!hasPublishedInitialModernPresentation && input.catalogRows.any { it.items.isNotEmpty() }) 0L
                else if (catalogsLoadInProgress) 300L else 80L
            }
            .collectLatest { input ->
                val shouldWarmStart = _modernHomePresentation.value.rows.list.isEmpty() &&
                    pendingCatalogLoads > 0
                val visibleCatalogRowCount = input.catalogRows.count { it.items.isNotEmpty() }
                val warmStartCatalogRowCount = if (input.continueWatchingItems.isNotEmpty()) 2 else 3

                if (shouldWarmStart && visibleCatalogRowCount > warmStartCatalogRowCount) {
                    val currentPresentation = _modernHomePresentation.value
                    val warmStartPresentation = withContext(Dispatchers.Default) {
                        val built = buildModernHomePresentation(
                            input = input,
                            cache = modernCarouselRowBuildCache,
                            context = appContext,
                            maxCatalogRows = warmStartCatalogRowCount
                        )
                        if (built != currentPresentation) built else null
                    }
                    if (warmStartPresentation != null) {
                        _modernHomePresentation.value = warmStartPresentation
                    }
                }

                val currentPresentation = _modernHomePresentation.value
                val presentation = withContext(Dispatchers.Default) {
                    val built = buildModernHomePresentation(
                        input = input,
                        cache = modernCarouselRowBuildCache,
                        context = appContext
                    )
                    if (built != currentPresentation) built else null
                }
                if (presentation != null) {
                    _modernHomePresentation.value = presentation
                }
                if (visibleCatalogRowCount > 0 && _modernHomePresentation.value.rows.list.isNotEmpty()) {
                    hasPublishedInitialModernPresentation = true
                }
            }
    }
}

internal fun HomeViewModel.observeExternalMetaPrefetchPreferencePipeline() {
    viewModelScope.launch {
        layoutPreferenceDataStore.preferExternalMetaAddonDetail
            .collectLatest { enabled ->
                externalMetaPrefetchEnabled = enabled
                if (!enabled) {
                    externalMetaPrefetchJob?.cancel()
                    pendingExternalMetaPrefetchItemId = null
                    externalMetaPrefetchInFlightIds.clear()
                }
            }
    }
}

/**
 * Fork: the per-item trailer-preview caches (resolved URL/audio maps, negative
 * cache) are keyed by itemId only, so a trailer source switch must clear them, or a
 * hero trailer resolved under IMDb keeps playing after switching to YouTube (and a
 * YouTube miss stays negative after switching to IMDb). TrailerService's own cache
 * is already source-keyed; this clears the
 * layer above it and re-requests the currently focused item.
 */
internal fun HomeViewModel.observeTrailerSourceChangesPipeline() {
    viewModelScope.launch {
        trailerSettingsDataStore.settings
            .map { it.source }
            .distinctUntilChanged()
            .drop(1) // initial value: nothing cached yet
            .collectLatest {
                trailerPreviewJob?.cancel()
                trailerPreviewLoadingIds.clear()
                trailerPreviewNegativeCache.clear()
                trailerPreviewUrlsState.clear()
                trailerPreviewAudioUrlsState.clear()
                trailerPreviewValidUntil.clear()
                val refocusId = activeTrailerPreviewItemId
                activeTrailerPreviewItemId = null
                refocusId?.let { id -> findCatalogItemById(id)?.let { requestTrailerPreviewPipeline(it) } }
            }
    }
}

/** A link that fails in the player is dropped and looked up once more; a second failure leaves the backdrop. */
internal fun HomeViewModel.observeTrailerPlaybackFailuresPipeline() {
    viewModelScope.launch {
        TrailerPlaybackFailures.events.collect { failedUrl ->
            val itemId = trailerPreviewUrlsState.entries.firstOrNull { it.value == failedUrl }?.key
                ?: return@collect
            trailerPreviewUrlsState.remove(itemId)
            trailerPreviewAudioUrlsState.remove(itemId)
            val now = System.currentTimeMillis()
            if (!retryTrailerPreviewAfterFailure(trailerPreviewErrorRetryAt, itemId, failedUrl, now)) {
                trailerPreviewNegativeCache[itemId] = now
                return@collect
            }
            if (activeTrailerPreviewItemId == itemId) {
                findCatalogItemById(itemId)?.let { requestTrailerPreviewPipeline(it) }
            }
        }
    }
}

internal fun HomeViewModel.requestTrailerPreviewPipeline(item: MetaPreview) {
    requestTrailerPreviewPipeline(
        itemId = item.id,
        title = item.name,
        releaseInfo = item.releaseInfo,
        apiType = item.apiType,
        fallbackYtId = item.trailerYtIds.firstOrNull(),
        fallbackImdbId = item.imdbId,
        fallbackUrl = item.trailerUrls.firstOrNull()
    )
}

internal fun HomeViewModel.requestTrailerPreviewPipeline(
    itemId: String,
    title: String,
    releaseInfo: String?,
    apiType: String,
    fallbackYtId: String? = null,
    fallbackImdbId: String? = null,
    fallbackUrl: String? = null
) {
    if (!AppFeaturePolicy.inAppTrailerPlaybackEnabled) return
    activeTrailerPreviewItemId = itemId
    if (!trailerPreviewActive) return
    if (startupGracePeriodActive || trailerIntroHold) {
        deferredTrailerPreviewRequest = {
            requestTrailerPreviewPipeline(itemId, title, releaseInfo, apiType, fallbackYtId, fallbackImdbId, fallbackUrl)
        }
        return
    }
    if (ServerItemRef.isServerId(itemId)) {
        trailerPreviewJob?.cancel()
        return
    }

    // Repeated composition/focus notifications for the same pending title must not
    // invalidate its debounce. Switching to a cached title still cancels old work.
    if (trailerPreviewJob?.isActive == true && itemId in trailerPreviewLoadingIds) return
    trailerPreviewJob?.cancel()
    trailerPreviewLoadingIds.clear()
    trailerPreviewRequestVersion++
    val requestVersion = trailerPreviewRequestVersion

    trailerPreviewNegativeCache[itemId]?.let { missedAt ->
        if (isTrailerPreviewMissFresh(missedAt, System.currentTimeMillis())) return
        trailerPreviewNegativeCache.remove(itemId)
    }
    trailerPreviewUrlsState[itemId]?.let { url ->
        if (System.currentTimeMillis() < (trailerPreviewValidUntil[itemId] ?: Long.MAX_VALUE) &&
            !isTrailerPreviewLinkExpired(url, trailerPreviewAudioUrlsState[itemId], Instant.now())) return
        trailerPreviewUrlsState.remove(itemId)
        trailerPreviewAudioUrlsState.remove(itemId)
    }
    if (!trailerPreviewLoadingIds.add(itemId)) return

    // Keep bookkeeping on Main; repositories/extractors own their IO dispatchers.
    trailerPreviewJob = viewModelScope.launch {
        try {
            // Wait for focus to settle before hitting network, as long as the trailer's own
            // start delay allows.
            delay(trailerPreviewLookupSettleMs(_uiState.value.focusedPosterBackdropExpandDelaySeconds * 1000L))

            // Only the LATEST request proceeds — all earlier ones are stale
            if (trailerPreviewRequestVersion != requestVersion) {
                return@launch
            }

            // The indexed item carries ids merged in by enrichment, the caller's copy may not.
            val catalogItem = findCatalogItemById(itemId)
            val lookup = lookupTrailerPreview(
                trailerService = trailerService,
                tmdbService = tmdbService,
                itemId = itemId,
                apiType = apiType,
                title = title,
                year = extractYear(releaseInfo),
                imdbId = catalogItem?.imdbId ?: fallbackImdbId,
                ytIds = trailerPreviewYtIds(catalogItem?.trailerYtIds.orEmpty() + listOfNotNull(fallbackYtId)),
                directUrls = (catalogItem?.trailerUrls.orEmpty() + listOfNotNull(fallbackUrl)).distinct()
            )
            val trailerSource = lookup.source

            withContext(Dispatchers.Main) {
                if (trailerSource == null) {
                    // A miss during a YouTube rate-limit pause is not remembered, so the trailer
                    // comes back on a later focus once the pause is over.
                    if (!trailerService.isRateLimited()) {
                        trailerPreviewNegativeCache[itemId] =
                            trailerPreviewMissTimestamp(lookup.rememberMiss, System.currentTimeMillis())
                    }
                    trailerPreviewUrlsState.remove(itemId)
                    trailerPreviewAudioUrlsState.remove(itemId)
                } else {
                    trailerPreviewValidUntil[itemId] = minOf(
                        System.currentTimeMillis() + 30 * 60_000L,
                        com.nuvio.tv.data.trailer.TrailerSourceExpiry.expiresAtMs(trailerSource)
                    )
                    val videoUrl = trailerSource.videoUrl
                    if (trailerPreviewUrlsState[itemId] != videoUrl) {
                        trailerPreviewUrlsState[itemId] = videoUrl
                    }
                    val audioUrl = trailerSource.audioUrl
                    if (audioUrl.isNullOrBlank()) {
                        trailerPreviewAudioUrlsState.remove(itemId)
                    } else if (trailerPreviewAudioUrlsState[itemId] != audioUrl) {
                        trailerPreviewAudioUrlsState[itemId] = audioUrl
                    }
                }
            }
            trailerSource?.let { trailerService.preload(it) }
        } finally {
            if (trailerPreviewRequestVersion == requestVersion) trailerPreviewLoadingIds.remove(itemId)
        }
    }
}

/**
 * What an external meta prefetch produced. A failed fetch must be distinguishable from an addon
 * that answered with nothing to add: the first is retried on the next focus, the second is not.
 * Both used to collapse to null, so one unreachable addon suppressed enrichment for the session.
 *
 * Callers own the in-flight id: they claim it before launching and release it on completion.
 */
private sealed interface ExternalMetaOutcome {
    data class Resolved(val meta: Meta) : ExternalMetaOutcome
    /**
     * The addons answered and there is nothing more to fetch: either the catalog item is already
     * sufficient, or no addon carries this item. Both are final, so neither is retried.
     */
    object Final : ExternalMetaOutcome
    object Failed : ExternalMetaOutcome
}

/**
 * Whether an external meta fetch is still outstanding. A TMDB success must not stand in for one
 * that has not resolved, and both gates ask this rather than keeping their own copy of the rule.
 */
private fun HomeViewModel.externalEnrichmentOutstanding(itemId: String): Boolean =
    externalMetaPrefetchEnabled && itemId !in prefetchedExternalMetaIds

/** The id to ask addons for, or null when none would know it and TMDB already fills the hero. */
internal suspend fun addonLookupId(
    item: MetaPreview,
    claimedByAddon: suspend (String) -> Boolean,
    cachedImdbId: (Int, String) -> String?
): String? {
    if (!item.id.startsWith("tmdb:")) return item.id
    item.imdbId?.takeIf(String::isNotBlank)?.let { return it }
    if (claimedByAddon(item.id)) return item.id
    return item.id.substringAfter(':').substringBefore(':').toIntOrNull()?.let { cachedImdbId(it, item.apiType) }
}

private suspend fun HomeViewModel.addonLookupId(item: MetaPreview): String? =
    addonLookupId(item, metaRepository::addonClaimsMeta, tmdbService::cachedImdbId)

private suspend fun HomeViewModel.fetchExternalMetaOutcome(item: MetaPreview): ExternalMetaOutcome =
    try {
        val lookupId = addonLookupId(item) ?: return ExternalMetaOutcome.Final
        val result = withContext(MetaCaller("home-enrich")) {
            metaRepository.getMetaFromAllAddons(item.apiType, lookupId, item.sourceAddonBaseUrl)
                .first { it is NetworkResult.Success || it is NetworkResult.Error }
        }
        when {
            result is NetworkResult.Success -> ExternalMetaOutcome.Resolved(result.data)
            result is NetworkResult.Error &&
                (result.code == NetworkResult.SOURCE_SUFFICIENT_CODE ||
                    result.code == NetworkResult.META_NOT_FOUND_CODE) ->
                ExternalMetaOutcome.Final
            else -> ExternalMetaOutcome.Failed
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The repository reports request failures as NetworkResult.Error, so this is the path it
        // does not promise: anything thrown outside its own per-addon handling. It used to leave
        // the launched enrichment coroutine to fail with it, which loses the focus pipeline for
        // that item. Treating it as Failed keeps the outcome exhaustive and lets the next focus
        // retry, which is what any other failure does.
        Log.w(HomeViewModel.TAG, "External meta fetch threw for ${item.id}: ${e.message}")
        ExternalMetaOutcome.Failed
    }

internal fun HomeViewModel.onItemFocusPipeline(item: MetaPreview) {
    if (startupGracePeriodActive) {
        deferredEnrichItem = item
        return
    }
    detailsAhead.onPosterSettled(DetailsAhead.Title(item.apiType, item.id))
    val stepWaitMs = focusStepPace.onFocus(System.nanoTime() / 1_000_000L)
    val focusSettledAtMs = android.os.SystemClock.elapsedRealtime()
    if (pendingTmdbEnrichItemId != item.id) {
        tmdbEnrichFocusJob?.cancel()
        pendingTmdbEnrichItemId = null
        setEnrichingItemId(null)
    }
    if (item.id in prefetchedTmdbIds || item.id in prefetchedExternalMetaIds) {
        // Only external enrichment re-opens this gate, so a cached external result still shuts out
        // an unresolved TMDB fetch. That is unchanged from before and deliberate: TMDB is never
        // marked prefetched when an item has no TMDB match, so gating on it too would re-enter on
        // every focus and call ensureTmdbId each time. Fixing it needs a terminal marker for TMDB
        // first. The fetches below are gated per source, so re-entering issues only the external
        // request.
        if (!externalEnrichmentOutstanding(item.id)) {
            // Ensure enrichedPreviews contains this item so the UI can display
            // hero data immediately (e.g. when adjacent prefetch resolved it
            // before the user focused on it).
            if (item.id !in _enrichedPreviews.value) {
                var enriched = findCatalogItemById(item.id) ?: item
                // Preserve MDBList ratings from batch prefetch if the catalog
                // snapshot lost them (e.g. row rebuild between batch and focus).
                if (enriched.mdbListRatings == null) {
                    val existing = _enrichedPreviews.value[item.id]
                    if (existing?.mdbListRatings != null) {
                        enriched = enriched.copy(
                            mdbListRatings = existing.mdbListRatings,
                            mdbListRatingOrder = existing.mdbListRatingOrder,
                            imdbRating = existing.mdbListRatings.imdb?.toFloat() ?: enriched.imdbRating,
                            scoreSource = if (existing.mdbListRatings.imdb != null) ScoreSource.IMDB else enriched.scoreSource
                        )
                    }
                }
                addEnrichedPreview(item.id, enriched)
            }
            if (_enrichingItemId.value == item.id) setEnrichingItemId(null)
            if (pendingTmdbEnrichItemId != item.id || tmdbEnrichFocusJob?.isActive != true) {
                pendingTmdbEnrichItemId = item.id
                tmdbEnrichFocusJob = viewModelScope.launch(Dispatchers.IO) {
                    delay(HomeViewModel.EXTERNAL_META_PREFETCH_FOCUS_DEBOUNCE_MS)
                    prefetchFocusedDetails(item, focusSettledAtMs)
                }
            }
            return
        }
    }
    if (pendingTmdbEnrichItemId == item.id) return

    // Clear enriching for previous item immediately when focus moves away
    if (_enrichingItemId.value != null && _enrichingItemId.value != item.id) {
        setEnrichingItemId(null)
    }

    val tmdbEnabledForCurrentLayout = currentTmdbSettings.enabled &&
        (_uiState.value.homeLayout != HomeLayout.MODERN || currentTmdbSettings.modernHomeEnabled)
    val willEnrich = tmdbEnabledForCurrentLayout || externalMetaPrefetchEnabled

    pendingTmdbEnrichItemId = item.id
    tmdbEnrichFocusJob?.cancel()
    tmdbEnrichFocusJob = viewModelScope.launch(Dispatchers.IO) {
        if (_uiState.value.homeLayout != HomeLayout.MODERN)
                    delay(HomeViewModel.EXTERNAL_META_PREFETCH_FOCUS_DEBOUNCE_MS)
        else if (stepWaitMs > 0) delay(stepWaitMs)
        if (pendingTmdbEnrichItemId != item.id) {
            if (_enrichingItemId.value == item.id) setEnrichingItemId(null)
            return@launch
        }
        // Don't hide the hero if we already have enriched data for this item.
        // The enrichment can proceed in the background without visual disruption.
        val alreadyEnriched = item.id in _enrichedPreviews.value
        if (willEnrich && !alreadyEnriched) setEnrichingItemId(item.id)
        if (item.id in prefetchedTmdbIds || item.id in prefetchedExternalMetaIds) {
            if (!externalEnrichmentOutstanding(item.id)) {
                if (_enrichingItemId.value == item.id) setEnrichingItemId(null)
                // Still prefetch full meta in background for instant detail screen.
                prefetchFocusedDetails(item, focusSettledAtMs)
                return@launch
            }
        }

        try {
            // Launch TMDB and external meta addon fetch in parallel.
            // Which sources are used depends on settings:
            // - tmdbEnabledForCurrentLayout: controls TMDB enrichment
            // - externalMetaPrefetchEnabled: controls external meta addon fetch
            val earlyTmdb = java.util.concurrent.atomic.AtomicReference<TmdbEnrichment?>(null)
            val tmdbDeferred = if (tmdbEnabledForCurrentLayout && item.id !in prefetchedTmdbIds) {
                async {
                    val tmdbId = runCatching { tmdbService.ensureTmdbId(item.id, item.apiType) }.getOrNull()
                        ?: return@async null
                    runCatching {
                        fetchFocusedHeroMetadata(
                            tmdbId = tmdbId,
                            contentType = item.type,
                            language = currentTmdbSettings.language
                        )
                    }.getOrNull()?.also { core ->
                        // Publish the preferred provider as soon as its core is ready, even if
                        // an external addon is still pending. Final merge below keeps precedence.
                        if (_uiState.value.homeLayout == HomeLayout.MODERN) {
                            HeroSceneTrace.event("tmdb-core-ready", item.id)
                            earlyTmdb.set(core)
                            updateCatalogItemWithTmdb(item.id, core)
                            if (_enrichingItemId.value == item.id) setEnrichingItemId(null)
                        }
                    }
                }
            } else null


            val externalMetaDeferred = if (externalMetaPrefetchEnabled &&
                item.id !in prefetchedExternalMetaIds &&
                externalMetaPrefetchInFlightIds.add(item.id)
            ) {
                // The id is claimed here, in the enclosing coroutine, but released when the
                // deferred completes rather than inside its body. A focus that moves on during
                // the debounce cancels this job before the body runs, and a body that never runs
                // never reaches its own finally, which would strand the id in the in-flight set
                // and block every later fetch for that item.
                async {
                    fetchExternalMetaOutcome(item).also { outcome ->
                        if (_uiState.value.homeLayout == HomeLayout.MODERN && outcome is ExternalMetaOutcome.Resolved) {
                            HeroSceneTrace.event("external-core-ready", item.id)
                            updateCatalogItemWithMeta(item.id, outcome.meta)
                            earlyTmdb.get()?.let { updateCatalogItemWithTmdb(item.id, it) }
                            if (tmdbDeferred == null && _enrichingItemId.value == item.id) setEnrichingItemId(null)
                        }
                    }
                }
                    .also { d -> d.invokeOnCompletion { externalMetaPrefetchInFlightIds.remove(item.id) } }
            } else null

            // Await both results
            val tmdbEnrichment = tmdbDeferred?.await()
            val externalOutcome = externalMetaDeferred?.await()
            val externalMeta = (externalOutcome as? ExternalMetaOutcome.Resolved)?.meta

            // Mark as prefetched
            if (tmdbEnrichment != null) prefetchedTmdbIds.add(item.id)
            if (externalOutcome != null && externalOutcome != ExternalMetaOutcome.Failed) {
                prefetchedExternalMetaIds.add(item.id)
            }

            // Merge results: apply external meta first (base layer), then TMDB on top
            // respecting which TMDB settings are enabled.
            if (externalMeta != null) {
                updateCatalogItemWithMeta(item.id, externalMeta)
            }
            if (tmdbEnrichment != null) {
                updateCatalogItemWithTmdb(item.id, tmdbEnrichment)
            }

            // If neither source produced anything, mark enrichment in previews
            // so UI doesn't keep showing spinner. Skip titles a merge already reached: a row
            // loaded after that merge carries raw data, and publishing it would downgrade them.
            if (tmdbEnrichment == null && externalMeta == null && item.id !in enrichmentMergedIds) {
                var preview = findCatalogItemById(item.id) ?: item
                // Preserve MDBList ratings from batch prefetch.
                if (preview.mdbListRatings == null) {
                    val existing = _enrichedPreviews.value[item.id]
                    if (existing?.mdbListRatings != null) {
                        preview = preview.copy(
                            mdbListRatings = existing.mdbListRatings,
                            mdbListRatingOrder = existing.mdbListRatingOrder,
                            imdbRating = existing.mdbListRatings.imdb?.toFloat() ?: preview.imdbRating,
                            scoreSource = if (existing.mdbListRatings.imdb != null) ScoreSource.IMDB else preview.scoreSource
                        )
                    }
                }
                if (_enrichedPreviews.value[item.id] != preview) addEnrichedPreview(item.id, preview)
            }

            // Always prefetch full meta in background for instant detail screen loading.
            prefetchFocusedDetails(item, focusSettledAtMs)

            // Warm up watch progress pipeline so detail screen reads are fast.
            viewModelScope.launch {
                watchProgressRepository.getAllEpisodeProgress(item.id.substringBefore(":")).first()
            }

        } finally {
            // Release the claim only if it is still ours: a later focus may have claimed another item.
            if (pendingTmdbEnrichItemId == item.id) pendingTmdbEnrichItemId = null
            if (_enrichingItemId.value == item.id) {
                setEnrichingItemId(null)
                // If enrichment completed but no enriched data exists for this item,
                // mark it as failed so the UI can show addon data immediately.
                if (item.id !in _enrichedPreviews.value &&
                    item.id !in prefetchedExternalMetaIds &&
                    item.id !in prefetchedTmdbIds) {
                    markEnrichmentFailed(item.id)
                }
            }
        }
    }
}

/**
 * Shares the fetch with the focused path but deliberately not its gate: an item whose TMDB fetch
 * succeeded is skipped here even when external metadata is outstanding. Adjacent prefetch is
 * opportunistic and the focused path retries anyway, so aligning the two would only add requests.
 */
internal fun HomeViewModel.preloadAdjacentItemPipeline(
    item: MetaPreview,
    jobs: AdjacentPrefetchJobs = adjacentItemPrefetchJobs,
    warmDecode: Boolean = true
) {
    if (startupGracePeriodActive) return
    if (pendingTmdbEnrichItemId == item.id) return
    val launchedAtMs = android.os.SystemClock.elapsedRealtime()
    jobs.launch(viewModelScope, item.id, Dispatchers.IO) {
        val tmdbEnabledForCurrentLayout = currentTmdbSettings.enabled &&
            (_uiState.value.homeLayout != HomeLayout.MODERN || currentTmdbSettings.modernHomeEnabled)
        delay(HomeViewModel.EXTERNAL_META_PREFETCH_ADJACENT_DEBOUNCE_MS + focusStepPace.extraWaitNowMs)

        val initialPreview = _enrichedPreviews.value[item.id] ?: item
        val artworkWarmup = async { prefetchHeroArtwork(initialPreview, warmDecode) }
        if (item.id in prefetchedTmdbIds || item.id in prefetchedExternalMetaIds) {
            artworkWarmup.await()
            return@launch
        }

        // Launch TMDB and external meta addon fetch in parallel (same as focused pipeline).
        val tmdbDeferred = if (tmdbEnabledForCurrentLayout) {
            async {
                val tmdbId = runCatching { tmdbService.ensureTmdbId(item.id, item.apiType) }.getOrNull()
                    ?: return@async null
                runCatching {
                    fetchFocusedHeroMetadata(
                        tmdbId = tmdbId,
                        contentType = item.type,
                        language = currentTmdbSettings.language
                    )
                }.getOrNull()
            }
        } else null

        val externalMetaDeferred = if (externalMetaPrefetchEnabled &&
            item.id !in prefetchedExternalMetaIds &&
            externalMetaPrefetchInFlightIds.add(item.id)
        ) {
            // The id is claimed here, in the enclosing coroutine, but released when the
            // deferred completes rather than inside its body. A focus that moves on during
            // the debounce cancels this job before the body runs, and a body that never runs
            // never reaches its own finally, which would strand the id in the in-flight set
            // and block every later fetch for that item.
            async { fetchExternalMetaOutcome(item) }
                .also { d -> d.invokeOnCompletion { externalMetaPrefetchInFlightIds.remove(item.id) } }
        } else null

        val tmdbEnrichment = tmdbDeferred?.await()
        val externalOutcome = externalMetaDeferred?.await()
        val externalMeta = (externalOutcome as? ExternalMetaOutcome.Resolved)?.meta

        if (tmdbEnrichment != null) prefetchedTmdbIds.add(item.id)
        if (externalOutcome != null && externalOutcome != ExternalMetaOutcome.Failed) {
            prefetchedExternalMetaIds.add(item.id)
        }

        if (externalMeta != null) {
            updateCatalogItemWithMeta(item.id, externalMeta)
        }
        if (tmdbEnrichment != null) {
            updateCatalogItemWithTmdb(item.id, tmdbEnrichment)
        }

        if (tmdbEnrichment == null && externalMeta == null) {
            addEnrichedPreview(item.id, item)
        }

        val preview = _enrichedPreviews.value[item.id] ?: findCatalogItemById(item.id) ?: item
        artworkWarmup.await()
        if (preview.backdropUrl != initialPreview.backdropUrl || preview.logo != initialPreview.logo) prefetchHeroArtwork(preview, warmDecode)

        // Background prefetch for detail screen cache.
        delay(DetailsPrefetchRest.remainingMs(launchedAtMs, android.os.SystemClock.elapsedRealtime()))
        prefetchDetailsMeta(item)

    }
}

/** Warm the same source order Details uses. Repository TTL and shared requests own
 * reuse; a session-long attempted-id marker must not suppress retries or expired data.
 * Runs in the caller's bounded focus/neighbour job, not a detached ViewModel job.
 */
private suspend fun HomeViewModel.prefetchFocusedDetails(item: MetaPreview, settledAtMs: Long) {
    try {
    if (_uiState.value.homeLayout == HomeLayout.MODERN && currentTmdbSettings.enabled &&
        currentTmdbSettings.modernHomeEnabled && currentTmdbSettings.useDetails &&
        (_enrichedPreviews.value[item.id] ?: item).ageRating.isNullOrBlank()) {
        val id = tmdbService.ensureTmdbId(item.id, item.apiType)
        if (id != null) {
            val rating = tmdbMetadataService.fetchHomeAgeRating(id, item.type, currentTmdbSettings.language)
            if (rating != null) {
                updateIndexedCatalogItem(item.id) { it.copy(ageRating = rating) }
                val preview = findCatalogItemById(item.id) ?: _enrichedPreviews.value[item.id]
                preview?.let { addEnrichedPreview(item.id, it.copy(ageRating = rating)) }
            }
        }
    }
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) { Log.w(HomeViewModel.TAG, "Optional Home age rating unavailable: ${e.javaClass.simpleName}") }
    // The hero's age rating above keeps its timing; only the details page's own fetch waits for the rest.
    delay(DetailsPrefetchRest.remainingMs(settledAtMs, android.os.SystemClock.elapsedRealtime()))
    val title = DetailsAhead.Title(item.apiType, item.id)
    coroutineScope {
        if (detailsAhead.restsOn(title)) launch { fetchTmdbDetailsAhead(title) }
        prefetchDetailsMeta(item)
    }
}

internal suspend fun HomeViewModel.prefetchDetailsMeta(item: MetaPreview): Unit = withContext(MetaCaller(com.nuvio.tv.data.repository.HOME_DETAILS_META_CALLER)) {
    val lookupId = addonLookupId(item) ?: return@withContext
    val source = item.sourceAddonBaseUrl?.takeIf(String::isNotBlank)
    val preferred = if (!externalMetaPrefetchEnabled && source != null) {
        metaRepository.getMeta(source, item.apiType, lookupId).first { it !is NetworkResult.Loading }
    } else null
    val result = if (preferred is NetworkResult.Success) preferred else {
        metaRepository.getMetaFromAllAddons(item.apiType, lookupId).first { it !is NetworkResult.Loading }
    }
    if (result is NetworkResult.Success) backgroundMetaPrefetchedIds.add(item.id)
}

private suspend fun HomeViewModel.fetchFocusedHeroMetadata(
    tmdbId: String, contentType: com.nuvio.tv.domain.model.ContentType, language: String
): TmdbEnrichment? = if (_uiState.value.homeLayout == HomeLayout.MODERN) {
    tmdbMetadataService.fetchHomeHero(tmdbId, contentType, language)
} else tmdbMetadataService.fetchEnrichment(tmdbId, contentType, language)

private suspend fun HomeViewModel.prefetchHeroArtwork(preview: MetaPreview, warmDecode: Boolean = true) {
    val candidates = landscapeHeroArtwork(preview.id, preview.poster, preview.background, preview.landscapePoster,
        widePoster = preview.poster.takeIf { preview.posterShape == com.nuvio.tv.domain.model.PosterShape.LANDSCAPE })
    val url = candidates.urls.firstOrNull() ?: return
    val width = HeroImageRequests.width
    val height = HeroImageRequests.height
    if (width <= 0 || height <= 0) return
    val manager = appContext.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val info = android.app.ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    val cache = appContext.imageLoader.memoryCache
    val decode = warmDecode && !info.lowMemory && canWarmDecodedHero(manager.isLowRamDevice, info.totalMem, cache?.maxSize ?: 0, width, height)
    val request = HeroImageRequests.backdrop(appContext, url, width, height)
    if (!decode) request.memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
        .decoderFactory(coil3.decode.BlackholeDecoder.Factory())
    appContext.imageLoader.execute(request.build())
    preview.logo?.takeIf(String::isNotBlank)?.let { logo ->
        val logoRequest = HeroImageRequests.logo(appContext, logo)
        if (!decode) logoRequest.memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
            .decoderFactory(coil3.decode.BlackholeDecoder.Factory())
        appContext.imageLoader.execute(logoRequest.build())
    }
}

/**
 * Applies enrichment to the collections consumed by the non-modern layouts.
 *
 * [transform] must be pure and idempotent: _uiState.update can retry, and the item is merged in
 * each collection independently.
 */
private fun HomeViewModel.applyEnrichmentToDisplayedRows(
    itemId: String,
    transform: (MetaPreview) -> MetaPreview
) {
    _uiState.update { state ->
        if (state.homeLayout == HomeLayout.MODERN) return@update state
        var changed = false

        fun patch(row: com.nuvio.tv.domain.model.CatalogRow): com.nuvio.tv.domain.model.CatalogRow {
            val index = row.items.indexOfFirst { it.id == itemId }
            if (index < 0) return row
            val merged = transform(row.items[index])
            if (merged == row.items[index]) return row
            changed = true
            return row.copy(items = row.items.toMutableList().apply { set(index, merged) })
        }

        val updatedCatalogRows = state.catalogRows.map(::patch)
        val updatedHomeRows = state.homeRows.map { homeRow ->
            if (homeRow is HomeRow.Catalog) {
                val patched = patch(homeRow.row)
                if (patched === homeRow.row) homeRow else HomeRow.Catalog(patched)
            } else {
                homeRow
            }
        }
        val updatedGridItems = state.gridItems.map { gridItem ->
            if (gridItem is GridItem.Content && gridItem.item.id == itemId) {
                val merged = transform(gridItem.item)
                if (merged == gridItem.item) {
                    gridItem
                } else {
                    changed = true
                    gridItem.copy(item = merged)
                }
            } else {
                gridItem
            }
        }

        if (changed) {
            state.copy(
                catalogRows = updatedCatalogRows,
                homeRows = updatedHomeRows,
                gridItems = updatedGridItems
            )
        } else {
            state
        }
    }
}

private fun HomeViewModel.updateCatalogItemWithTmdb(itemId: String, enrichment: TmdbEnrichment) {
    enrichmentMergedIds.add(itemId)
    val isModernLayout = _uiState.value.homeLayout == HomeLayout.MODERN
    fun mergeItem(currentItem: MetaPreview): MetaPreview {
        var merged = currentItem
        if (currentTmdbSettings.useBasicInfo) {
            merged = merged.copy(
                name = if (isModernLayout) enrichment.localizedTitle ?: merged.name else merged.name,
                description = enrichment.description ?: merged.description,
                genres = if (enrichment.genres.isNotEmpty()) enrichment.genres else merged.genres
            )
        }
        if (currentTmdbSettings.useArtwork) {
            merged = merged.copy(
                background = enrichment.backdrop ?: merged.background,
                logo = enrichment.logo ?: merged.logo
            )
        }
        if (currentTmdbSettings.useDetails) {
            merged = merged.copy(
                runtime = enrichment.runtimeMinutes?.toString() ?: merged.runtime,
                ageRating = enrichment.ageRating ?: merged.ageRating,
                status = enrichment.status ?: merged.status
            )
        }
        return merged
    }

    updateIndexedCatalogItem(itemId, ::mergeItem)
    clearEnrichmentFailure(itemId)

    applyEnrichmentToDisplayedRows(itemId, ::mergeItem)

    findCatalogItemById(itemId)?.let { enriched ->
        _lastEnrichedPreview.value = enriched
        addEnrichedPreview(itemId, enriched)
    }
}

internal fun HomeViewModel.updateCatalogItemsMdbListRatings(
    ratingsById: Map<String, com.nuvio.tv.domain.model.MDBListRatings>
) {
    if (ratingsById.isEmpty()) return
    val order = currentMdbListSettings.ratingOrder
    fun mergeItem(currentItem: MetaPreview): MetaPreview {
        val ratings = ratingsById[currentItem.id] ?: return currentItem
        return currentItem.copy(
            mdbListRatings = ratings,
            mdbListRatingOrder = order,
            imdbRating = ratings.imdb?.toFloat() ?: currentItem.imdbRating,
            scoreSource = if (ratings.imdb != null) ScoreSource.IMDB else currentItem.scoreSource
        )
    }

    ratingsById.keys.forEach { itemId -> updateIndexedCatalogItem(itemId, ::mergeItem) }
    // Apply to _uiState.catalogRows for ALL layouts including MODERN.
    // applyEnrichmentToDisplayedRows skips MODERN, but MDB ratings must
    // reach catalogRows so the carousel presentation rebuild picks them up.
    _uiState.update { state ->
        var changed = false
        val updatedRows = state.catalogRows.map { row ->
            var items: MutableList<MetaPreview>? = null
            row.items.forEachIndexed { idx, item ->
                if (item.id in ratingsById) {
                    val merged = mergeItem(item)
                    if (merged != item) {
                        if (items == null) items = row.items.toMutableList()
                        items!![idx] = merged
                    }
                }
            }
            val updatedItems = items
            if (updatedItems == null) row
            else {
                changed = true
                row.copy(items = updatedItems)
            }
        }
        if (changed) state.copy(catalogRows = updatedRows) else state
    }

    ratingsById.keys.forEach { itemId ->
        val existing = _enrichedPreviews.value[itemId] ?: return@forEach
        val enriched = findCatalogItemById(itemId)
        if (enriched != null && enriched != existing) {
            _lastEnrichedPreview.value = enriched
            addEnrichedPreview(itemId, enriched)
        }
    }
}

internal fun HomeViewModel.updateCatalogItemImdbRating(itemId: String, rating: Float) {
    updateIndexedCatalogItem(itemId) { currentItem ->
        currentItem.copy(imdbRating = rating, scoreSource = ScoreSource.IMDB)
    }
    _uiState.update { state ->
        var changed = false
        val updatedRows = state.catalogRows.map { row ->
            val idx = row.items.indexOfFirst { it.id == itemId }
            if (idx < 0) row
            else {
                val updated = row.items[idx].copy(imdbRating = rating, scoreSource = ScoreSource.IMDB)
                if (updated == row.items[idx]) row
                else {
                    changed = true
                    val mutableItems = row.items.toMutableList()
                    mutableItems[idx] = updated
                    row.copy(items = mutableItems)
                }
            }
        }
        if (changed) state.copy(catalogRows = updatedRows) else state
    }
}

internal fun MetaPreview.enrichedBackground(meta: Meta): String? =
    meta.background ?: meta.landscapePoster ?: background

private fun HomeViewModel.updateCatalogItemWithMeta(itemId: String, meta: Meta) {
    enrichmentMergedIds.add(itemId)
    val incomingTrailerYtIds = meta.trailerYtIds
    val incomingTrailerUrls = meta.trailerUrls
    val seasonCount = meta.videos
        .asSequence()
        .mapNotNull { it.season }
        .filter { it > 0 }
        .distinct()
        .count()
        .takeIf { it > 0 }

    fun mergeItem(currentItem: MetaPreview): MetaPreview = currentItem.copy(
        background = currentItem.enrichedBackground(meta),
        logo = meta.logo ?: currentItem.logo,
        description = meta.description ?: currentItem.description,
        imdbRating = meta.imdbRating ?: currentItem.imdbRating,
        scoreSource = if (meta.imdbRating != null) meta.scoreSource else currentItem.scoreSource,
        genres = if (meta.genres.isNotEmpty()) meta.genres else currentItem.genres,
        runtime = meta.runtime ?: currentItem.runtime,
        status = meta.status ?: currentItem.status,
        ageRating = meta.ageRating ?: currentItem.ageRating,
        language = meta.language ?: currentItem.language,
        country = meta.country ?: currentItem.country,
        seasonCount = seasonCount ?: currentItem.seasonCount,
        trailerYtIds = if (incomingTrailerYtIds.isNotEmpty()) incomingTrailerYtIds else currentItem.trailerYtIds,
        trailerUrls = if (incomingTrailerUrls.isNotEmpty()) incomingTrailerUrls else currentItem.trailerUrls,
        imdbId = currentItem.imdbId ?: meta.imdbId
    )
    val gainsImdbId = findCatalogItemById(itemId)?.let { it.imdbId == null && meta.imdbId != null } == true

    updateIndexedCatalogItem(itemId, ::mergeItem)
    clearEnrichmentFailure(itemId)

    applyEnrichmentToDisplayedRows(itemId, ::mergeItem)
    findCatalogItemById(itemId)?.let { enriched ->
        _lastEnrichedPreview.value = enriched
        addEnrichedPreview(itemId, enriched)
    }

    // If external meta brought new trailerYtIds and the item has no trailer resolved yet, retry.
    // Only retry if this item is currently focused — avoid prefetching trailers for adjacent items.
    // Callers run on IO; the trailer bookkeeping is only touched on the main thread.
    viewModelScope.launch(Dispatchers.Main.immediate) {
        if ((incomingTrailerYtIds.isNotEmpty() || incomingTrailerUrls.isNotEmpty() || gainsImdbId) &&
            !trailerPreviewUrlsState.containsKey(itemId) && activeTrailerPreviewItemId == itemId) {
            trailerPreviewNegativeCache.remove(itemId)
            trailerPreviewLoadingIds.remove(itemId)
            // Bump version so any in-flight pipeline for this item treats itself as stale
            // and won't overwrite the retry result with a negative cache entry.
            trailerPreviewRequestVersion++
            val currentItem = findCatalogItemById(itemId) ?: return@launch
            requestTrailerPreviewPipeline(currentItem)
        }
    }
}

private fun HomeViewModel.updateCatalogItemArtworkOnly(itemId: String, meta: Meta) {
    fun mergeItem(currentItem: MetaPreview): MetaPreview = currentItem.copy(
        background = currentItem.enrichedBackground(meta),
        logo = meta.logo ?: currentItem.logo
    )

    updateIndexedCatalogItem(itemId, ::mergeItem)

    _uiState.update { state ->
        var changed = false
        val updatedRows = state.catalogRows.map { row ->
            val itemIndex = row.items.indexOfFirst { it.id == itemId }
            if (itemIndex < 0) {
                row
            } else {
                val mergedItem = mergeItem(row.items[itemIndex])
                if (mergedItem == row.items[itemIndex]) {
                    row
                } else {
                    changed = true
                    val mutableItems = row.items.toMutableList()
                    mutableItems[itemIndex] = mergedItem
                    row.copy(items = mutableItems)
                }
            }
        }
        if (changed) state.copy(catalogRows = updatedRows) else state
    }
    findCatalogItemById(itemId)?.let { enriched ->
        _lastEnrichedPreview.value = enriched
        addEnrichedPreview(itemId, enriched)
    }
}

internal suspend fun HomeViewModel.enrichHeroItemsPipeline(
    items: List<MetaPreview>,
    settings: TmdbSettings
): List<MetaPreview> {
    if (items.isEmpty()) return items
    val mdbSettings = currentMdbListSettings
    val mdbEnabled = mdbListRepository.isAvailable(mdbSettings) && mdbSettings.showOnHero

    return coroutineScope {
        val semaphore = Semaphore(TMDB_HERO_ENRICHMENT_CONCURRENCY)

        items.map { item ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    try {
                        val tmdbDeferred = async {
                            val tmdbId = tmdbService.ensureTmdbId(item.id, item.apiType) ?: return@async null
                            tmdbId.toIntOrNull()?.let { numericId ->
                                runCatching { tmdbService.tmdbToImdb(numericId, item.apiType) }
                            }
                            tmdbMetadataService.fetchEnrichment(
                                tmdbId = tmdbId,
                                contentType = item.type,
                                language = settings.language
                            )
                        }
                        // MdbListRatingsLoader auto-batches concurrent calls within a 50ms window,
                        // so per-item getRatingsForMeta calls are efficiently grouped.
                        val mdbDeferred = if (mdbEnabled) async {
                            runCatching {
                                mdbListRepository.getRatingsForMeta(
                                    meta = com.nuvio.tv.domain.model.Meta(
                                        id = item.id, type = item.type, name = item.name,
                                        poster = item.poster, posterShape = item.posterShape,
                                        background = item.background, logo = item.logo,
                                        description = item.description, releaseInfo = item.releaseInfo,
                                        imdbRating = item.imdbRating, scoreSource = item.scoreSource, genres = item.genres,
                                        runtime = item.runtime, director = item.director,
                                        cast = emptyList(), videos = emptyList(),
                                        country = item.country, awards = null,
                                        language = item.language, links = item.links
                                    ),
                                    fallbackItemId = item.id,
                                    fallbackItemType = item.apiType
                                )
                            }.getOrNull()
                        } else null

                        val enrichment = tmdbDeferred.await()
                        val mdbResult = mdbDeferred?.await()

                        var enriched = item

                        // Attach full MDBList ratings (already filtered by user settings in repository).
                        if (mdbResult != null) {
                            enriched = enriched.copy(
                                mdbListRatings = mdbResult.ratings,
                                mdbListRatingOrder = mdbSettings.ratingOrder,
                                imdbRating = mdbResult.ratings.imdb?.toFloat() ?: enriched.imdbRating,
                                scoreSource = if (mdbResult.ratings.imdb != null) ScoreSource.IMDB else enriched.scoreSource
                            )
                        }

                        if (enrichment == null) return@withPermit enriched

                        if (settings.useArtwork) {
                            enriched = enriched.copy(
                                background = enrichment.backdrop ?: enriched.background,
                                logo = enrichment.logo ?: enriched.logo,
                                poster = enrichment.poster ?: enriched.poster
                            )
                        }

                        if (settings.useBasicInfo) {
                            enriched = enriched.copy(
                                name = enrichment.localizedTitle ?: enriched.name,
                                description = enrichment.description ?: enriched.description,
                                genres = if (enrichment.genres.isNotEmpty()) enrichment.genres else enriched.genres,
                                imdbRating = enriched.imdbRating
                            )
                        }

                        if (settings.useDetails) {
                            enriched = enriched.copy(
                                runtime = enrichment.runtimeMinutes?.toString() ?: enriched.runtime,
                                status = enrichment.status ?: enriched.status,
                                ageRating = enrichment.ageRating ?: enriched.ageRating,
                                country = enrichment.countries?.joinToString(", ") ?: enriched.country,
                                language = enrichment.language ?: enriched.language
                            )
                        }

                        enriched
                    } catch (e: Exception) {
                        Log.w(HomeViewModel.TAG, "Hero enrichment failed for ${item.id}: ${e.message}")
                        item
                    }
                }
            }
        }.awaitAll()
    }
}

internal fun HomeViewModel.replaceGridHeroItemsPipeline(
    gridItems: List<GridItem>,
    heroItems: List<MetaPreview>
): List<GridItem> {
    if (gridItems.isEmpty()) return gridItems
    return gridItems.map { item ->
        if (item is GridItem.Hero) {
            item.copy(items = heroItems)
        } else {
            item
        }
    }
}

internal fun HomeViewModel.heroEnrichmentSignaturePipeline(
    items: List<MetaPreview>,
    settings: TmdbSettings
): String {
    val itemSignature = items.joinToString(separator = "|") { item ->
        "${item.id}:${item.apiType}:${item.name}:${item.backdropUrl}:${item.logo}:${item.poster}"
    }
    return buildString {
        append(settings.enabled)
        append(':')
        append(settings.language)
        append(':')
        append(settings.useArtwork)
        append(':')
        append(settings.useBasicInfo)
        append(':')
        append(settings.useDetails)
        append("::")
        append(itemSignature)
    }
}
