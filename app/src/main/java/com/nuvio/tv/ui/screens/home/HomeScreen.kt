package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tracking.providerId
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import android.util.Log
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.WatchedTitlesMode
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.ui.components.ErrorState
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.LocalDimWatchedPosters
import com.nuvio.tv.ui.components.LocalLandscapePosterMode
import com.nuvio.tv.ui.components.LocalStartupLoadingState
import com.nuvio.tv.ui.components.LocalStartupSplashEnabled
import com.nuvio.tv.ui.components.shouldShowHomeStartupLoader
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.components.rememberPosterCardStyle
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.support.SupporterThanksNote
import com.nuvio.tv.ui.components.posteroptions.PosterListPickerDialog
import com.nuvio.tv.ui.components.posteroptions.PosterOptionsDialog
import com.nuvio.tv.core.tracking.supportsMembershipFor
import com.nuvio.tv.data.local.StartupAuthNotice
import com.nuvio.tv.ui.components.posteroptions.TrackingRemovalConfirmationDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.SurfaceKind

private data class HomePosterOptionsTarget(
    val item: MetaPreview,
    val addonBaseUrl: String
)

private const val HOME_STABLE_GATE_TIMEOUT_MS = 5_000L
internal const val HOME_EMPTY_RETRY_MS = 20_000L

/** Home that is still loading with nothing to show, or has rows its Modern layout never drew, gets one fresh load. */
internal fun homeStillEmpty(loading: Boolean, hasContent: Boolean, hasError: Boolean, presentationReady: Boolean): Boolean =
    !hasError && ((loading && !hasContent) || (hasContent && !presentationReady))

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel(),
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingDetails: (ContinueWatchingItem) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit = onContinueWatchingDetails,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit = onContinueWatchingClick,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit = onContinueWatchingClick,
    onNavigateToCatalogSeeAll: (String, String, String) -> Unit = { _, _, _ -> },
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    onNavigateToAddons: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val textSizeNotice = remember { mutableStateOf(false) }
    TextSizeNoticeHost(homeReady = !uiState.isLoading && uiState.catalogRows.isNotEmpty(), open = textSizeNotice)
    HeavySetupNoticeHost(
        homeReady = !uiState.isLoading && uiState.catalogRows.isNotEmpty() && !textSizeNotice.value,
        onNavigateToAddons = onNavigateToAddons
    )
    LegacySiloNoticeHost(homeReady = !uiState.isLoading)

    // Home was the only major screen without a lifecycle observer, so nothing ever told it to
    // look at its catalogs again.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val (scheduleAfterFrame, cancelAfterFrame) = com.nuvio.tv.ui.util.AfterFrameLatest.onMainAfterNextFrame()
        val trailerPreviewActive = com.nuvio.tv.ui.util.AfterFrameLatest(
            schedule = scheduleAfterFrame,
            cancelScheduled = cancelAfterFrame,
            apply = viewModel::setTrailerPreviewActive
        )
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                trailerPreviewActive.post(true)
                viewModel.beginShuffleHomeVisit()
                viewModel.refreshHomeCatalogsIfStale()
                viewModel.refreshContinueWatchingIfReleased()
            } else if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                com.nuvio.tv.core.performance.DetailEntryTrace.mark("home_paused", once = true)
                // STOP can arrive after the destination has started its own search.
                if (event == Lifecycle.Event.ON_PAUSE) com.nuvio.tv.core.stream.StreamPrefetchCache.cancelPending()
                // With the display off no further frame comes, so STOP can't wait for one.
                if (event == Lifecycle.Event.ON_STOP) trailerPreviewActive.applyNow(false)
                else trailerPreviewActive.post(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            trailerPreviewActive.cancel()
            viewModel.setTrailerPreviewActive(false)
        }
    }
    DisposableEffect(viewModel) {
        viewModel.onHomeShown()
        onDispose { viewModel.onHomeLeft() }
    }
    val initialCwResolved by viewModel.initialCwResolved.collectAsStateWithLifecycle()
    val effectiveAutoplayEnabled by viewModel.effectiveAutoplayEnabled.collectAsStateWithLifecycle()
    val hasCatalogContent = uiState.catalogRows.any { it.items.isNotEmpty() }
    val hasCollectionContent = uiState.homeRows.any { it is HomeRow.CollectionRow }
    val hasHeroContent = uiState.heroItems.isNotEmpty()
    val modernPresentationReady = if (uiState.homeLayout != HomeLayout.MODERN) {
        true
    } else {
        val hasModernPresentationRows by viewModel.hasModernPresentationRows.collectAsStateWithLifecycle()
        hasModernPresentationRows ||
            (uiState.heroSectionEnabled && hasHeroContent && !hasCatalogContent && !hasCollectionContent)
    }
    var hasShownInitialHomeContent by rememberSaveable { mutableStateOf(false) }
    // Once we've shown stable home content, never go back to loading gate.
    var homeStableGateReleased by rememberSaveable { mutableStateOf(false) }
    // Track that catalog loading has started at least once (isLoading went true→false).
    var catalogLoadingStarted by rememberSaveable { mutableStateOf(false) }
    val homeRevealState = remember { MutableTransitionState(hasShownInitialHomeContent) }
    var posterOptionsTarget by remember { mutableStateOf<HomePosterOptionsTarget?>(null) }
    val mixMenu: HomeMixMenuViewModel = hiltViewModel()
    var mixMenuTarget by remember { mutableStateOf<HomeMixTarget?>(null) }
    val mixMenuScope = rememberCoroutineScope()
    val onFolderLongPress: (String, String) -> Unit = remember(mixMenu) {
        { collectionId, folderId -> mixMenuScope.launch { mixMenuTarget = mixMenu.target(collectionId, folderId) } }
    }

    LaunchedEffect(uiState.homeLayout) {
        if (uiState.homeLayout != HomeLayout.MODERN) {
            HeroBackdropState.update(null)
        }
    }

    // Notify ViewModel of locale changes after activity recreation
    LaunchedEffect(Unit) {
        viewModel.notifyLocaleChanged()
    }

    val movieWatchedStatus = uiState.movieWatchedStatus
    // Use a stable lambda whose identity NEVER changes. The lambda captures
    // movieWatchedStatus via rememberUpdatedState so it always reads the latest
    // value without forcing downstream recomposition from lambda identity change.
    val latestMovieWatchedStatus = androidx.compose.runtime.rememberUpdatedState(movieWatchedStatus)
    val isCatalogItemWatched: (MetaPreview) -> Boolean = remember {
        { item: MetaPreview -> latestMovieWatchedStatus.value[homeItemStatusKey(item.id, item.apiType)] == true }
    }
    val onCatalogItemLongPress: (MetaPreview, String) -> Unit = remember {
        { item, addonBaseUrl ->
            posterOptionsTarget = HomePosterOptionsTarget(item, addonBaseUrl)
            viewModel.refreshPosterLibraryStatus(item, addonBaseUrl)
        }
    }

    val trailerPool = com.nuvio.tv.core.player.LocalTrailerPlayerPool.current
    val homeAtmosphere = com.nuvio.tv.ui.v2.atmosphere.LocalAtmosphere.current?.active
    val noirOnHome = homeAtmosphere?.theme == com.nuvio.tv.domain.model.AtmosphereTheme.NOIR
    val noirDolly = com.nuvio.tv.ui.v2.atmosphere.LocalNoirDolly.current.takeIf { noirOnHome && homeAtmosphere?.moving == true }
    val onNavigateToDetailStable: (String, String, String) -> Unit = remember(onNavigateToDetail, viewModel, trailerPool, noirDolly) {
        { itemId, itemType, addonBaseUrl ->
            trailerPool?.offerCarry(
                itemId = itemId,
                videoUrl = viewModel.trailerPreviewUrlsState[itemId],
                audioUrl = viewModel.trailerPreviewAudioUrlsState[itemId]
            )
            if (noirDolly?.open { onNavigateToDetail(itemId, itemType, addonBaseUrl) } != true) {
                onNavigateToDetail(itemId, itemType, addonBaseUrl)
            }
        }
    }
    val latestContinueWatchingClickAction = androidx.compose.runtime.rememberUpdatedState(uiState.continueWatchingClickAction)
    val onContinueWatchingClickStable = remember(onContinueWatchingClick, onContinueWatchingDetails, viewModel, trailerPool, noirDolly) {
        { item: ContinueWatchingItem ->
            if (latestContinueWatchingClickAction.value.opensDetails(item)) {
                val itemId = item.contentId()
                trailerPool?.offerCarry(
                    itemId = itemId,
                    videoUrl = viewModel.trailerPreviewUrlsState[itemId],
                    audioUrl = viewModel.trailerPreviewAudioUrlsState[itemId]
                )
                HeroBackdropState.updateForCard(item, viewModel.openingOf(item))
                if (noirDolly?.open { onContinueWatchingDetails(item) } != true) onContinueWatchingDetails(item)
            } else {
                onContinueWatchingClick(item)
            }
        }
    }
    val onContinueWatchingDetailsFromMenu = remember(onContinueWatchingDetails, viewModel, trailerPool) {
        { item: ContinueWatchingItem ->
            val itemId = item.contentId()
            trailerPool?.offerCarry(
                itemId = itemId,
                videoUrl = viewModel.trailerPreviewUrlsState[itemId],
                audioUrl = viewModel.trailerPreviewAudioUrlsState[itemId]
            )
            HeroBackdropState.updateForCard(item, viewModel.openingOf(item))
            onContinueWatchingDetails(item)
        }
    }
    val onContinueWatchingStartFromBeginningStable = remember(onContinueWatchingStartFromBeginning) { onContinueWatchingStartFromBeginning }
    val onContinueWatchingPlayManuallyStable = remember(onContinueWatchingPlayManually) { onContinueWatchingPlayManually }
    val onNavigateToCatalogSeeAllStable = remember(onNavigateToCatalogSeeAll) { onNavigateToCatalogSeeAll }
    val onNavigateToFolderDetailStable = remember(onNavigateToFolderDetail) { onNavigateToFolderDetail }
    val onRemoveContinueWatchingStable = remember(viewModel) {
        { contentId: String, season: Int?, episode: Int?, isNextUp: Boolean ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        }
    }

    val effectiveCatalogLoadingStarted = catalogLoadingStarted || uiState.installedAddonsCount > 0
    val effectiveGateReleased = homeStableGateReleased || (
        effectiveCatalogLoadingStarted &&
            !uiState.isLoading &&
            initialCwResolved &&
            modernPresentationReady &&
            (hasCatalogContent || uiState.installedAddonsCount == 0)
        )
    SideEffect {
        if (effectiveCatalogLoadingStarted && !catalogLoadingStarted) {
            catalogLoadingStarted = true
        }
        if (effectiveGateReleased && !homeStableGateReleased) {
            Log.d("HomeGate", "RELEASE: catalogs=$hasCatalogContent cwResolved=$initialCwResolved cwItems=${uiState.continueWatchingItems.size} addons=${uiState.installedAddonsCount}")
            homeStableGateReleased = true
        }
    }

    LaunchedEffect(Unit) {
        // Safety timeout — if catalogs and CW haven't loaded within this
        // window, show whatever is available.  Covers edge cases like
        // clean cache (addons loading from remote sync) and users with
        // no addons at all.
        delay(HOME_STABLE_GATE_TIMEOUT_MS)
        if (!homeStableGateReleased) {
            Log.d("HomeGate", "RELEASE timeout: isLoading=${uiState.isLoading} cwResolved=$initialCwResolved catalogs=$hasCatalogContent cwItems=${uiState.continueWatchingItems.size}")
            homeStableGateReleased = true
        }
    }

    val posterCardStyle = rememberPosterCardStyle(uiState.posterCardWidthDp, uiState.posterCardCornerRadiusDp)

    val noAddonsError = stringResource(R.string.home_empty_no_sources_title)
    val noCatalogAddonsError = stringResource(R.string.home_error_no_catalog_addons)
    val hasAnyContent = uiState.catalogRows.isNotEmpty() ||
        (uiState.continueWatchingEnabled && uiState.continueWatchingItems.isNotEmpty()) ||
        uiState.heroItems.isNotEmpty() ||
        hasCollectionContent
    val viewModelOwner = androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner.current
    LaunchedEffect(viewModel) {
        Log.i("HOMEVM_LIFECYCLE", "SHOWN id=${viewModel.instanceId} owner=" +
            viewModelOwner?.let { it.javaClass.simpleName + "@" + Integer.toHexString(System.identityHashCode(it)) })
    }
    val stillEmpty = androidx.compose.runtime.rememberUpdatedState(
        homeStillEmpty(uiState.isLoading, hasAnyContent, uiState.error != null, modernPresentationReady)
    )
    LaunchedEffect(viewModel) {
        delay(HOME_EMPTY_RETRY_MS)
        if (stillEmpty.value) {
            Log.w("HomeGate", "RETRY: Home still empty after ${HOME_EMPTY_RETRY_MS} ms id=${viewModel.instanceId} " +
                "isLoading=${uiState.isLoading} rows=${uiState.catalogRows.size} presentation=$modernPresentationReady")
            viewModel.onEvent(HomeEvent.OnRetry)
        }
    }
    val showStartupLoader = when {
        !uiState.layoutPreferencesReady -> true
        uiState.isLoading && !hasAnyContent -> true
        uiState.error == noAddonsError && uiState.catalogRows.isEmpty() -> !effectiveGateReleased
        uiState.error == noCatalogAddonsError && uiState.catalogRows.isEmpty() && !hasCollectionContent && !hasHeroContent -> !effectiveGateReleased
        uiState.error != null && uiState.catalogRows.isEmpty() -> false
        !uiState.isLoading && !hasAnyContent -> !effectiveGateReleased
        else -> !effectiveGateReleased || !modernPresentationReady || !homeRevealState.targetState
    }

    // Reports the home screen as fully drawn once it leaves the loading state so startup timing is measurable and post-launch work can be deferred.
    val profileEntry = com.nuvio.tv.ui.v2.profile.LocalProfileEntryState.current
    LaunchedEffect(profileEntry?.pending, showStartupLoader) {
        if (profileEntry?.pending == true) {
            profileEntry.homeReady = false
            if (!showStartupLoader) {
                // Let the populated/error surface and its existing focus targets attach.
                repeat(2) { androidx.compose.runtime.withFrameNanos { } }
                kotlinx.coroutines.delay(700)
                profileEntry.homeReady = true
            }
        }
    }
    LaunchedEffect(profileEntry?.pending) { viewModel.setTrailerIntroHold(profileEntry?.pending == true) }
    ReportDrawnWhen { !showStartupLoader && profileEntry?.pending != true }
    com.nuvio.tv.ui.screens.calendar.CalendarHomeSignal(contentShown = !showStartupLoader)

    val startupLoadingState = LocalStartupLoadingState.current
    val showHomeLoader = shouldShowHomeStartupLoader(
        loading = showStartupLoader,
        sharedSplashEnabled = LocalStartupSplashEnabled.current,
        startupComplete = startupLoadingState?.complete != false
    )
    LaunchedEffect(Unit) { com.nuvio.tv.core.util.StartupLatencyTrace.coldOnce("home_composed") }
    LaunchedEffect(showStartupLoader, startupLoadingState) {
        if (!showStartupLoader) {
            com.nuvio.tv.core.util.StartupLatencyTrace.coldOnce("home_content")
            startupLoadingState?.complete = true
        }
    }

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        when {
            !uiState.layoutPreferencesReady -> {
                Unit
            }

            uiState.isLoading && !hasAnyContent -> {
                Unit
            }

            uiState.error == noAddonsError && uiState.catalogRows.isEmpty() -> {
                if (!effectiveGateReleased) {
                    Unit
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.home_no_addons),
                            style = MaterialTheme.typography.bodyLarge,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                }
            }

            uiState.error == noCatalogAddonsError && uiState.catalogRows.isEmpty() && !hasCollectionContent && !hasHeroContent -> {
                if (!effectiveGateReleased) {
                    Unit
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.home_no_catalog_addons),
                            style = MaterialTheme.typography.bodyLarge,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                }
            }

            uiState.error != null && uiState.catalogRows.isEmpty() -> {
                ErrorState(
                    message = uiState.error ?: stringResource(R.string.error_generic),
                    onRetry = { viewModel.onEvent(HomeEvent.OnRetry) }
                )
            }

            !uiState.isLoading && !hasAnyContent -> {
                // Don't show "no catalogs" until the stable gate has released —
                // addons may still be loading from remote after a cache clear.
                if (!effectiveGateReleased) {
                    Unit
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.web_no_catalogs),
                            style = MaterialTheme.typography.bodyLarge,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                }
            }

            else -> {
                // On first launch, wait for stable content before revealing home.
                // Once released, never go back to loading (homeStableGateReleased is rememberSaveable).
                if (!effectiveGateReleased) {
                    Unit
                } else if (!modernPresentationReady) {
                    Unit
                } else {
                    val useNoEnterTransition = remember { hasShownInitialHomeContent }
                    SideEffect {
                        if (!homeRevealState.targetState) {
                            homeRevealState.targetState = true
                        }
                        if (!hasShownInitialHomeContent) {
                            hasShownInitialHomeContent = true
                        }
                    }
                    AnimatedVisibility(
                        visibleState = homeRevealState,
                        enter = if (useNoEnterTransition) {
                            EnterTransition.None
                        } else {
                            fadeIn(animationSpec = tween(320)) +
                                slideInVertically(
                                    initialOffsetY = { it / 24 },
                                    animationSpec = tween(320)
                                )
                        }
                    ) {
                        CompositionLocalProvider(
                            LocalLandscapePosterMode provides
                                (LocalLandscapePosterMode.current || uiState.modernLandscapePostersEnabled),
                            LocalDimWatchedPosters provides
                                (uiState.watchedTitlesMode != WatchedTitlesMode.SHOW)
                        ) {
                        when (uiState.homeLayout) {
                            HomeLayout.CLASSIC -> ClassicHomeRoute(
                                viewModel = viewModel,
                                uiState = uiState,
                                posterCardStyle = posterCardStyle,
                                onNavigateToDetail = onNavigateToDetailStable,
                                onContinueWatchingClick = onContinueWatchingClickStable,
                                onContinueWatchingDetails = onContinueWatchingDetailsFromMenu,
                                onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAllStable,
                                onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                isCatalogItemWatched = isCatalogItemWatched,
                                onCatalogItemLongPress = onCatalogItemLongPress
                            )

                            HomeLayout.GRID -> GridHomeRoute(
                                viewModel = viewModel,
                                uiState = uiState,
                                posterCardStyle = posterCardStyle,
                                onNavigateToDetail = onNavigateToDetailStable,
                                onContinueWatchingClick = onContinueWatchingClickStable,
                                onContinueWatchingDetails = onContinueWatchingDetailsFromMenu,
                                onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAllStable,
                                onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                isCatalogItemWatched = isCatalogItemWatched,
                                onCatalogItemLongPress = onCatalogItemLongPress
                            )

                            HomeLayout.MODERN -> ModernHomeRoute(
                                viewModel = viewModel,
                                uiState = uiState,
                                onNavigateToDetail = onNavigateToDetailStable,
                                onContinueWatchingClick = onContinueWatchingClickStable,
                                onContinueWatchingDetails = onContinueWatchingDetailsFromMenu,
                                onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAllStable,
                                isCatalogItemWatched = isCatalogItemWatched,
                                onCatalogItemLongPress = onCatalogItemLongPress,
                                onFolderLongPress = onFolderLongPress
                            )
                        }
                        }
                    }
                }
            }
        }

        if (showHomeLoader) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                LoadingIndicator()
            }
        }

        val startupAuthNotice = uiState.startupAuthNotice
        if (startupAuthNotice != null) {
            com.nuvio.tv.ui.components.NuvioNoticePill(
                text = when (startupAuthNotice) {
                    StartupAuthNotice.NUVIO -> stringResource(R.string.auth_notice_nuvio_logged_out)
                    StartupAuthNotice.TRAKT -> stringResource(R.string.auth_notice_trakt_logged_out)
                    StartupAuthNotice.TRAKT_RESTORED -> stringResource(R.string.backup_trakt_sign_in_again)
                    StartupAuthNotice.TRAKT_APP_CHANGED -> stringResource(R.string.trakt_app_changed_sign_in_again)
                },
                maxLines = 2,
                textColor = NuvioTheme.colors.Warning,
                warning = true,
                solid = true,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = NuvioTheme.spacing.xl)
            )
        }

        SupporterThanksNote(enabled = !showHomeLoader, modifier = Modifier.align(Alignment.TopEnd))
    }

    mixMenuTarget?.let { target ->
        HomeMixMenu(
            target = target,
            onDismiss = { mixMenuTarget = null },
            onOpen = {
                mixMenuTarget = null
                onNavigateToFolderDetail(com.nuvio.tv.core.scout.ScoutMixCatalogProvider.COLLECTION_ID, target.folderId)
            },
            onRemove = {
                mixMenuTarget = null
                mixMenu.remove(it)
            },
            onHide = {
                mixMenuTarget = null
                mixMenu.hide(it)
            }
        )
    }

    val selectedPoster = posterOptionsTarget
    if (selectedPoster != null) {
        val item = selectedPoster.item
        val statusKey = homeItemStatusKey(item.id, item.apiType)
        val isSeries = isSeriesLikeType(item.apiType)
        PosterOptionsDialog(
            title = item.name,
            isInLibrary = uiState.posterLibraryMembership[statusKey] == true,
            isLibraryPending = statusKey in uiState.posterLibraryPending,
            isWatched = movieWatchedStatus[statusKey] == true,
            isWatchedPending = statusKey in uiState.movieWatchedPending,
            scoutTitle = com.nuvio.tv.domain.model.ScoutTitle(item.id, item.apiType, item.name, item.poster),
            scoutAddonBaseUrl = selectedPoster.addonBaseUrl,
            mixItem = item,
            onDismiss = { posterOptionsTarget = null },
            onDetails = {
                posterOpener(onNavigateToDetail)(item, selectedPoster.addonBaseUrl)
                posterOptionsTarget = null
            },
            onToggleLibrary = {
                viewModel.togglePosterLibrary(item, selectedPoster.addonBaseUrl)
                posterOptionsTarget = null
            },
            onManageLists = {
                viewModel.openPosterListPicker(item, selectedPoster.addonBaseUrl)
                posterOptionsTarget = null
            },
            onToggleWatched = {
                if (isSeries) {
                    viewModel.togglePosterSeriesWatched(item, selectedPoster.addonBaseUrl)
                } else {
                    viewModel.togglePosterMovieWatched(item)
                }
                posterOptionsTarget = null
            }
        )
    }

    if (uiState.showPosterListPicker) {
        val contentType = uiState.posterListPickerContentType.orEmpty()
        val destinationTabs = uiState.libraryListTabs.filter { tab ->
            tab.supportsMembershipFor(contentType)
        }
        PosterListPickerDialog(
            title = uiState.posterListPickerTitle ?: stringResource(R.string.detail_lists_fallback),
            tabs = destinationTabs,
            membership = uiState.posterListPickerMembership,
            isPending = uiState.posterListPickerPending,
            error = uiState.posterListPickerError,
            onToggle = { key -> viewModel.togglePosterListPickerMembership(key) },
            onSave = { viewModel.savePosterListPickerMembership() },
            onDismiss = { viewModel.dismissPosterListPicker() },
            preferredSourceId = uiState.librarySourceMode.providerId?.storageId
        )
    }

    if (uiState.posterListPickerRemovalConfirmations.isNotEmpty()) {
        TrackingRemovalConfirmationDialog(
            itemTitle = uiState.posterListPickerTitle.orEmpty(),
            confirmations = uiState.posterListPickerRemovalConfirmations,
            isPending = uiState.posterListPickerPending,
            onConfirm = viewModel::confirmPosterListPickerRemoval,
            onDismiss = viewModel::cancelPosterListPickerRemoval
        )
    }
}

@Composable
private fun ClassicHomeRoute(
    viewModel: HomeViewModel,
    uiState: HomeUiState,
    posterCardStyle: PosterCardStyle,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingDetails: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToCatalogSeeAll: (String, String, String) -> Unit,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String) -> Unit
) {
    val focusState by viewModel.focusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    ClassicHomeContent(
        uiState = uiState,
        posterCardStyle = posterCardStyle,
        focusState = focusState,
        scrollToTopTrigger = scrollToTopTrigger,
        trailerPreviewUrls = viewModel.trailerPreviewUrls,
        trailerPreviewAudioUrls = viewModel.trailerPreviewAudioUrls,
        onNavigateToDetail = onNavigateToDetail,
        onContinueWatchingClick = onContinueWatchingClick,
        onContinueWatchingDetails = onContinueWatchingDetails,
        onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
        onContinueWatchingPlayManually = onContinueWatchingPlayManually,
        showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
        onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAll,
        onNavigateToFolderDetail = onNavigateToFolderDetail,
        onMarkContinueWatchingWatched = remember(viewModel) {
            { item -> viewModel.onEvent(HomeEvent.OnMarkContinueWatchingWatched(item)) }
        },
        onRemoveContinueWatching = { contentId, season, episode, isNextUp ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        },
        isCatalogItemWatched = isCatalogItemWatched,
        onCatalogItemLongPress = onCatalogItemLongPress,
        onRequestTrailerPreview = { item ->
            viewModel.requestTrailerPreview(item)
        },
        onItemFocus = { item ->
            viewModel.onItemFocus(item)
        },
        onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
            viewModel.saveFocusState(vi, vo, rk, ikm, m, ma, ri, ii)
            // Authoritative: this is the row that actually held focus when Home went away.
            viewModel.setLiveFocusedRowKey(rk)
        },
        onFocusedRowKeyChanged = remember(viewModel) {
            { key: String? -> viewModel.setLiveFocusedRowKey(key) }
        },
        onRequestLazyCatalogLoad = remember(viewModel) {
            { catalogKey: String -> viewModel.requestLazyCatalogLoad(catalogKey) }
        },
        // Focus-dwell stream prefetch for CW cards.
        onContinueWatchingItemFocused = remember(viewModel) {
            { index: Int -> viewModel.onContinueWatchingItemFocused(index) }
        }
    )
}

@Composable
private fun GridHomeRoute(
    viewModel: HomeViewModel,
    uiState: HomeUiState,
    posterCardStyle: PosterCardStyle,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingDetails: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToCatalogSeeAll: (String, String, String) -> Unit,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String) -> Unit
) {
    val gridFocusState by viewModel.gridFocusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    GridHomeContent(
        onFocusedRowKeyChanged = remember(viewModel) {
            { key: String? -> viewModel.setLiveFocusedRowKey(key) }
        },
        uiState = uiState,
        posterCardStyle = posterCardStyle,
        gridFocusState = gridFocusState,
        scrollToTopTrigger = scrollToTopTrigger,
        onNavigateToDetail = onNavigateToDetail,
        onContinueWatchingClick = onContinueWatchingClick,
        onContinueWatchingDetails = onContinueWatchingDetails,
        onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
        onContinueWatchingPlayManually = onContinueWatchingPlayManually,
        showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
        onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAll,
        onNavigateToFolderDetail = onNavigateToFolderDetail,
        onMarkContinueWatchingWatched = remember(viewModel) {
            { item -> viewModel.onEvent(HomeEvent.OnMarkContinueWatchingWatched(item)) }
        },
        onRemoveContinueWatching = remember(viewModel) {
            { contentId, season, episode, isNextUp ->
                viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
            }
        },
        isCatalogItemWatched = isCatalogItemWatched,
        onCatalogItemLongPress = onCatalogItemLongPress,
        onItemFocus = remember(viewModel) {
            { item ->
                viewModel.onItemFocus(item)
            }
        },
        onSaveGridFocusState = remember(viewModel) {
            { vi, vo, key, slot ->
                viewModel.saveGridFocusState(
                    vi,
                    vo,
                    focusedItemIndex = slot?.index ?: 0,
                    focusedItemKey = key,
                    focusedRowKey = slot?.sectionKey
                )
            }
        },
        // Focus-dwell stream prefetch for CW cards.
        onContinueWatchingItemFocused = remember(viewModel) {
            { index: Int -> viewModel.onContinueWatchingItemFocused(index) }
        }
    )
}

@Composable
private fun ModernHomeRoute(
    viewModel: HomeViewModel,
    uiState: HomeUiState,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingDetails: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    onNavigateToCatalogSeeAll: (String, String, String) -> Unit = { _, _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String) -> Unit,
    onFolderLongPress: (String, String) -> Unit = { _, _ -> }
) {
    val focusState by viewModel.focusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    val modernPresentation by viewModel.modernHomePresentation.collectAsStateWithLifecycle()
    // Only the hero and the cards' ratings use these, so they are read there and not here.
    val enrichingItemId = viewModel.enrichingItemId.collectAsStateWithLifecycle()
    val enrichedPreviews = viewModel.enrichedPreviews.collectAsStateWithLifecycle()
    val heroSeriesFacts = viewModel.heroSeriesFacts.collectAsStateWithLifecycle()
    val failedEnrichmentIds = viewModel.failedEnrichmentIds.collectAsStateWithLifecycle()
    val requestTrailerPreview = remember(viewModel) {
        { itemId: String, title: String, releaseInfo: String?, apiType: String ->
            viewModel.requestTrailerPreview(itemId, title, releaseInfo, apiType)
        }
    }
    val loadMoreCatalog = remember(viewModel) {
        { catalogId: String, addonId: String, type: String ->
            viewModel.onEvent(HomeEvent.OnLoadMoreCatalog(catalogId, addonId, type))
        }
    }
    val removeContinueWatching = remember(viewModel) {
        { contentId: String, season: Int?, episode: Int?, isNextUp: Boolean ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        }
    }
    val saveModernFocusState = remember(viewModel) {
        { vi: Int, vo: Int, rk: String?, ikm: Map<String, String>, m: Map<String, Int>, ma: Map<String, String>, ri: Int, ii: Int ->
            viewModel.saveFocusState(vi, vo, rk, ikm, m, ma, ri, ii)
            // Authoritative: this is the row that actually held focus when Home went away.
            viewModel.setLiveFocusedRowKey(rk)
        }
    }
    val preloadAdjacentItem = remember(viewModel) {
        { item: MetaPreview ->
            viewModel.preloadAdjacentItem(item)
        }
    }
    val routeAtmosphere = com.nuvio.tv.ui.v2.atmosphere.LocalAtmosphere.current?.active
    val noirOnHome = routeAtmosphere?.theme == com.nuvio.tv.domain.model.AtmosphereTheme.NOIR
    val noirDolly = com.nuvio.tv.ui.v2.atmosphere.LocalNoirDolly.current.takeIf { noirOnHome && routeAtmosphere?.moving == true }
    androidx.compose.runtime.CompositionLocalProvider(
        com.nuvio.tv.ui.components.LocalNoirPosters provides noirOnHome,
        com.nuvio.tv.ui.v2.atmosphere.LocalNoirDolly provides noirDolly
    ) {
        ModernHomeContent(
            uiState = uiState,
            modernPresentation = modernPresentation,
            focusState = focusState,
            scrollToTopTrigger = scrollToTopTrigger,
            enrichingItemId = { enrichingItemId.value },
            enrichedPreviews = { enrichedPreviews.value },
            failedEnrichmentIds = { failedEnrichmentIds.value },
            heroSeriesFacts = { heroSeriesFacts.value },
            onSeriesHeroSettled = remember(viewModel) { { ref: HeroSeriesRef -> viewModel.onSeriesHeroSettled(ref) } },
            onHeroFocusMoved = remember(viewModel) { { viewModel.onHeroFocusMoved() } },
            trailerPreviewUrls = viewModel.trailerPreviewUrls,
            trailerPreviewAudioUrls = viewModel.trailerPreviewAudioUrls,
            onNavigateToDetail = onNavigateToDetail,
            onContinueWatchingClick = onContinueWatchingClick,
            onContinueWatchingDetails = onContinueWatchingDetails,
            onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
            onContinueWatchingPlayManually = onContinueWatchingPlayManually,
            showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
            onRequestTrailerPreview = requestTrailerPreview,
            onLoadMoreCatalog = loadMoreCatalog,
            onServerArtworkWindow = remember(viewModel) { { rows -> viewModel.requestServerArtwork(rows) } },
            onMarkContinueWatchingWatched = remember(viewModel) {
                { item -> viewModel.onEvent(HomeEvent.OnMarkContinueWatchingWatched(item)) }
            },
            onRemoveContinueWatching = removeContinueWatching,
            onHideFromComingUp = remember(viewModel) { { item: ContinueWatchingItem -> viewModel.hideFromComingUp(item) } },
            onRemoveFromComingUp = remember(viewModel) { { item: ContinueWatchingItem -> viewModel.removeFromComingUp(item) } },
            isCatalogItemWatched = isCatalogItemWatched,
            onCatalogItemLongPress = onCatalogItemLongPress,
            onFolderLongPress = onFolderLongPress,
            onNavigateToFolderDetail = onNavigateToFolderDetail,
            onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAll,
            onItemFocus = remember(viewModel) {
                { item -> viewModel.onItemFocus(item) }
            },
            onPreloadAdjacentItem = preloadAdjacentItem,
            onPreloadAdjacentRowItem = remember(viewModel) { { item: MetaPreview -> viewModel.preloadAdjacentRowItem(item) } },
            onSaveFocusState = saveModernFocusState,
            onSaveRowScrollOffsets = remember(viewModel) {
                { offsets: Map<String, Int> -> viewModel.saveCatalogRowScrollOffsets(offsets) }
            },
            onFocusedRowKeyChanged = remember(viewModel) {
                { key: String? -> viewModel.setLiveFocusedRowKey(key) }
            },
            onRequestLazyCatalogLoad = remember(viewModel) {
                { catalogKey: String -> viewModel.requestLazyCatalogLoad(catalogKey) }
            },
            // Focus-dwell stream prefetch for CW cards. Gated on the CW
            // row KEY, not the isCw flag -- ModernHomeRows sets that flag for the
            // Upcoming row too, whose cards are unaired and must not be scraped.
            onRowItemFocusedCallback = remember(viewModel) {
                { rowKey: String, index: Int, _: Boolean ->
                    if (rowKey == MODERN_CONTINUE_WATCHING_ROW_KEY) {
                        viewModel.onContinueWatchingItemFocused(index)
                    }
                }
            }
        )
    }
}
