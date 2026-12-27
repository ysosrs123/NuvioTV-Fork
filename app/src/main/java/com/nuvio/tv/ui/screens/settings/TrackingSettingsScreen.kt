@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.R
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.data.local.MoreLikeThisSourcePreference
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.simkl.SIMKL_WATCHED_THRESHOLD_MAX_PERCENT
import com.nuvio.tv.data.simkl.SIMKL_WATCHED_THRESHOLD_MIN_PERCENT
import com.nuvio.tv.data.simkl.SimklAnimeIdPreference
import com.nuvio.tv.data.simkl.SimklRewatchMode
import com.nuvio.tv.data.simkl.SimklConnectionMode
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

@Composable
fun TrackingSettingsScreen(
    traktViewModel: TraktViewModel = hiltViewModel(),
    simklViewModel: SimklSettingsViewModel = hiltViewModel(),
    mdbListViewModel: MdbListTrackerViewModel = hiltViewModel(),
    weTrakrViewModel: WeTrakrTrackerViewModel = hiltViewModel(),
    trackingViewModel: TrackingSettingsViewModel = hiltViewModel(),
    onBackPress: () -> Unit
) {
    TrackingSettingsContent(
        traktViewModel = traktViewModel,
        simklViewModel = simklViewModel,
        trackingViewModel = trackingViewModel,
        mdbListViewModel = mdbListViewModel,
        weTrakrViewModel = weTrakrViewModel,
        standalone = true,
        onBackPress = onBackPress
    )
}

/** Shared controls; the Settings pane owns focus and Back when embedded. */
@Composable
internal fun TrackingSettingsContent(
    traktViewModel: TraktViewModel = hiltViewModel(),
    simklViewModel: SimklSettingsViewModel = hiltViewModel(),
    trackingViewModel: TrackingSettingsViewModel = hiltViewModel(),
    mdbListViewModel: MdbListTrackerViewModel = hiltViewModel(),
    floppyViewModel: FloppyTrackerViewModel = hiltViewModel(),
    weTrakrViewModel: WeTrakrTrackerViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null,
    standalone: Boolean = false,
    after: (@Composable () -> Unit)? = null,
    startAtAfter: Boolean = false,
    onBackPress: (() -> Unit)? = null
) {
    val traktState by traktViewModel.uiState.collectAsStateWithLifecycle()
    val simklState by simklViewModel.uiState.collectAsStateWithLifecycle()
    val mdbListState by mdbListViewModel.uiState.collectAsStateWithLifecycle()
    val mdbListLibraryLists by mdbListViewModel.libraryLists.collectAsStateWithLifecycle()
    val floppyState by floppyViewModel.uiState.collectAsStateWithLifecycle()
    val weTrakrState by weTrakrViewModel.uiState.collectAsStateWithLifecycle()
    val weTrakrUpload by weTrakrViewModel.uploadState.collectAsStateWithLifecycle()
    val trackingState by trackingViewModel.uiState.collectAsStateWithLifecycle()
    val rewatchUpgradeRequested by trackingViewModel.rewatchUpgradeRequested.collectAsStateWithLifecycle()
    val defaultTraktFocusRequester = remember { FocusRequester() }
    val traktFocusRequester = initialFocusRequester ?: defaultTraktFocusRequester
    val simklFocusRequester = remember { FocusRequester() }
    val mdbListFocusRequester = remember { FocusRequester() }
    val floppyFocusRequester = remember { FocusRequester() }
    val weTrakrFocusRequester = remember { FocusRequester() }
    val libraryFocusRequester = remember { FocusRequester() }
    val watchProgressFocusRequester = remember { FocusRequester() }
    val continueWatchingFocusRequester = remember { FocusRequester() }
    val moreLikeThisFocusRequester = remember { FocusRequester() }
    val ratingsFocusRequester = remember { FocusRequester() }

    var activeProvider by remember { mutableStateOf<TrackingProviderId?>(null) }
    var dismissOnConnected by remember { mutableStateOf<TrackingProviderId?>(null) }
    var disconnectProvider by remember { mutableStateOf<TrackingProviderId?>(null) }
    var restoreFocusTarget by remember { mutableStateOf<TrackingFocusTarget?>(null) }
    var showLibrarySourceDialog by remember { mutableStateOf(false) }
    var showTransferFlow by remember { mutableStateOf(false) }
    var showWatchProgressDialog by remember { mutableStateOf(false) }
    var showDaysCapDialog by remember { mutableStateOf(false) }
    var showMoreLikeThisSourceDialog by remember { mutableStateOf(false) }
    var showRatingSourceDialog by remember { mutableStateOf(false) }
    var showAnimeIdDialog by remember { mutableStateOf(false) }
    var showRewatchModeDialog by remember { mutableStateOf(false) }
    var showMdbListLibraryListsDialog by remember { mutableStateOf(false) }
    var showWeTrakrDaysDialog by remember { mutableStateOf(false) }

    val hasOverlay = activeProvider != null ||
        disconnectProvider != null ||
        showLibrarySourceDialog ||
        showWatchProgressDialog ||
        showDaysCapDialog ||
        showMoreLikeThisSourceDialog ||
        showRatingSourceDialog ||
        showAnimeIdDialog ||
        showRewatchModeDialog ||
        rewatchUpgradeRequested ||
        showTransferFlow ||
        showMdbListLibraryListsDialog ||
        showWeTrakrDaysDialog ||
        weTrakrUpload != WeTrakrUploadUiState.Hidden

    BackHandler(enabled = onBackPress != null && !hasOverlay) {
        onBackPress?.invoke()
    }

    LaunchedEffect(standalone) {
        if (!standalone) return@LaunchedEffect
        delay(160L)
        runCatching { traktFocusRequester.requestFocus() }
    }

    LaunchedEffect(
        activeProvider,
        dismissOnConnected,
        traktState.isWorking,
        simklState.mode,
        mdbListState.isConnected,
        floppyState.isConnected,
        weTrakrState.isConnected
    ) {
        val connected = when (dismissOnConnected) {
            TrackingProviderId.TRAKT -> traktState.isWorking
            TrackingProviderId.SIMKL -> simklState.mode == SimklConnectionMode.CONNECTED
            TrackingProviderId.MDBLIST -> mdbListState.isConnected
            TrackingProviderId.FLOPPY -> floppyState.isConnected
            TrackingProviderId.WETRAKR -> weTrakrState.isConnected
            null -> false
        }
        if (activeProvider == dismissOnConnected && connected) {
            activeProvider = null
            dismissOnConnected = null
        }
    }

    LaunchedEffect(hasOverlay, restoreFocusTarget) {
        val target = restoreFocusTarget ?: return@LaunchedEffect
        if (hasOverlay) return@LaunchedEffect
        delay(120L)
        runCatching {
            when (target) {
                TrackingFocusTarget.TRAKT -> traktFocusRequester.requestFocus()
                TrackingFocusTarget.SIMKL -> simklFocusRequester.requestFocus()
                TrackingFocusTarget.MDBLIST -> mdbListFocusRequester.requestFocus()
                TrackingFocusTarget.FLOPPY -> floppyFocusRequester.requestFocus()
                TrackingFocusTarget.WETRAKR -> weTrakrFocusRequester.requestFocus()
                TrackingFocusTarget.LIBRARY -> libraryFocusRequester.requestFocus()
                TrackingFocusTarget.WATCH_PROGRESS -> watchProgressFocusRequester.requestFocus()
                TrackingFocusTarget.CONTINUE_WATCHING -> continueWatchingFocusRequester.requestFocus()
                TrackingFocusTarget.MORE_LIKE_THIS -> moreLikeThisFocusRequester.requestFocus()
                TrackingFocusTarget.RATINGS -> ratingsFocusRequester.requestFocus()
            }
        }
        restoreFocusTarget = null
    }

    val openProviderNow: (TrackingProviderId) -> Unit = { provider ->
        restoreFocusTarget = when (provider) {
            TrackingProviderId.TRAKT -> TrackingFocusTarget.TRAKT
            TrackingProviderId.SIMKL -> TrackingFocusTarget.SIMKL
            TrackingProviderId.MDBLIST -> TrackingFocusTarget.MDBLIST
            TrackingProviderId.FLOPPY -> TrackingFocusTarget.FLOPPY
            TrackingProviderId.WETRAKR -> TrackingFocusTarget.WETRAKR
        }
        activeProvider = provider
        disconnectProvider = null
        when (provider) {
            TrackingProviderId.TRAKT -> {
                if (traktState.mode == TraktConnectionMode.CONNECTED) {
                    dismissOnConnected = provider.takeIf { traktState.needsNewSignIn }
                } else {
                    dismissOnConnected = provider
                    if (traktState.mode == TraktConnectionMode.DISCONNECTED && !traktState.isLoading) {
                        traktViewModel.onConnectClick()
                    }
                }
            }
            TrackingProviderId.SIMKL -> {
                if (simklState.mode == SimklConnectionMode.CONNECTED) {
                    dismissOnConnected = null
                } else {
                    dismissOnConnected = provider
                    if (simklState.mode == SimklConnectionMode.DISCONNECTED && !simklState.isLoading) {
                        simklViewModel.onConnect()
                    }
                }
            }
            TrackingProviderId.MDBLIST -> {
                if (mdbListState.isConnected) {
                    dismissOnConnected = null
                    mdbListViewModel.onAccountOpened()
                } else {
                    dismissOnConnected = provider
                    mdbListViewModel.onConnect()
                }
            }
            TrackingProviderId.FLOPPY -> {
                dismissOnConnected = if (floppyState.isConnected) null else provider
                floppyState.session?.takeUnless { floppyState.isConnected }?.let { floppyViewModel.onConnect(it.serverUrl) }
            }
            TrackingProviderId.WETRAKR -> {
                if (weTrakrState.isConnected) {
                    dismissOnConnected = null
                    weTrakrViewModel.onAccountOpened()
                } else {
                    dismissOnConnected = provider
                    weTrakrViewModel.onConnect()
                }
            }
        }
    }
    // One stable handler for the account rows, so they can skip while the page's states change.
    val latestOpenProvider by rememberUpdatedState(openProviderNow)
    val openProvider: (TrackingProviderId) -> Unit = remember { { provider -> latestOpenProvider(provider) } }

    TrackingSettingsOverview(
        standalone = standalone,
        after = after,
        startAtAfter = startAtAfter,
        traktState = traktState,
        simklState = simklState,
        mdbListState = mdbListState,
        weTrakrState = weTrakrState,
        trackingState = trackingState,
        traktFocusRequester = traktFocusRequester,
        simklFocusRequester = simklFocusRequester,
        mdbListFocusRequester = mdbListFocusRequester,
        floppyState = floppyState,
        floppyFocusRequester = floppyFocusRequester,
        onFloppyClick = { openProvider(TrackingProviderId.FLOPPY) },
        weTrakrFocusRequester = weTrakrFocusRequester,
        libraryFocusRequester = libraryFocusRequester,
        watchProgressFocusRequester = watchProgressFocusRequester,
        continueWatchingFocusRequester = continueWatchingFocusRequester,
        moreLikeThisFocusRequester = moreLikeThisFocusRequester,
        onTraktClick = { openProvider(TrackingProviderId.TRAKT) },
        onSimklClick = { openProvider(TrackingProviderId.SIMKL) },
        onMdbListClick = { openProvider(TrackingProviderId.MDBLIST) },
        onWeTrakrClick = { openProvider(TrackingProviderId.WETRAKR) },
        onWeTrakrDaysClick = { showWeTrakrDaysDialog = true },
        onWeTrakrUploadClick = weTrakrViewModel::onUploadOpened,
        onLibrarySourceClick = {
            restoreFocusTarget = TrackingFocusTarget.LIBRARY
            showLibrarySourceDialog = true
        },
        onTransferClick = {
            restoreFocusTarget = TrackingFocusTarget.LIBRARY
            showTransferFlow = true
        },
        onWatchProgressClick = {
            restoreFocusTarget = TrackingFocusTarget.WATCH_PROGRESS
            showWatchProgressDialog = true
        },
        onContinueWatchingWindowClick = {
            restoreFocusTarget = TrackingFocusTarget.CONTINUE_WATCHING
            showDaysCapDialog = true
        },
        onCommentsChanged = traktViewModel::onShowMetaCommentsChanged,
        onMoreLikeThisClick = {
            restoreFocusTarget = TrackingFocusTarget.MORE_LIKE_THIS
            showMoreLikeThisSourceDialog = true
        },
        onAnimeIdClick = {
            showAnimeIdDialog = true
        },
        onWatchedThresholdChange = trackingViewModel::setSimklWatchedThresholdPercent,
        onMdbListWatchedThresholdChange = trackingViewModel::setMdbListWatchedThresholdPercent,
        onRewatchModeClick = {
            showRewatchModeDialog = true
        },
        mdbListLibraryLists = mdbListLibraryLists,
        onMdbListLibraryListsClick = {
            mdbListViewModel.onLibraryListsOpened()
            showMdbListLibraryListsDialog = true
        },
        ratingsFocusRequester = ratingsFocusRequester,
        onRatingsClick = {
            restoreFocusTarget = TrackingFocusTarget.RATINGS
            showRatingSourceDialog = true
        }
    )

    when (activeProvider) {
        TrackingProviderId.TRAKT -> {
            TraktAccountDialog(
                state = traktState,
                onStartConnection = traktViewModel::onConnectClick,
                onRetryPolling = traktViewModel::onRetryPolling,
                onSync = traktViewModel::onSyncNow,
                onDisconnect = {
                    activeProvider = null
                    dismissOnConnected = null
                    disconnectProvider = TrackingProviderId.TRAKT
                },
                onDismiss = {
                    if (traktState.mode != TraktConnectionMode.CONNECTED || (traktState.needsNewSignIn && traktState.isLoading)) {
                        traktViewModel.onCancelDeviceFlow()
                    }
                    activeProvider = null
                    dismissOnConnected = null
                }
            )
        }
        TrackingProviderId.SIMKL -> {
            SimklAccountDialog(
                state = simklState,
                onStartConnection = simklViewModel::onConnect,
                onRetryPolling = simklViewModel::onRetryPolling,
                onSync = simklViewModel::onSyncNow,
                onDisconnect = {
                    activeProvider = null
                    dismissOnConnected = null
                    disconnectProvider = TrackingProviderId.SIMKL
                },
                onDismiss = {
                    if (simklState.mode != SimklConnectionMode.CONNECTED) {
                        simklViewModel.onCancel()
                    }
                    activeProvider = null
                    dismissOnConnected = null
                }
            )
        }
        TrackingProviderId.MDBLIST -> {
            MdbListAccountDialog(
                state = mdbListState,
                onStartConnection = mdbListViewModel::onConnect,
                onRetryPolling = mdbListViewModel::onRetryPolling,
                onSync = mdbListViewModel::onSyncNow,
                onDisconnect = {
                    activeProvider = null
                    dismissOnConnected = null
                    disconnectProvider = TrackingProviderId.MDBLIST
                },
                onDismiss = {
                    if (!mdbListState.isConnected) mdbListViewModel.onCancel()
                    activeProvider = null
                    dismissOnConnected = null
                }
            )
        }
        TrackingProviderId.FLOPPY -> {
            FloppyAccountDialog(
                state = floppyState,
                onConnect = floppyViewModel::onConnect,
                onConnectWithToken = floppyViewModel::onConnectWithToken,
                onShowStep = floppyViewModel::onShowStep,
                onDisconnect = {
                    activeProvider = null
                    dismissOnConnected = null
                    disconnectProvider = TrackingProviderId.FLOPPY
                },
                onDismiss = {
                    if (!floppyState.isConnected) floppyViewModel.onCancel()
                    activeProvider = null
                    dismissOnConnected = null
                }
            )
        }
        TrackingProviderId.WETRAKR -> {
            WeTrakrAccountDialog(
                state = weTrakrState,
                formatTime = weTrakrViewModel::formatTime,
                onStartConnection = weTrakrViewModel::onConnect,
                onRetryPolling = weTrakrViewModel::onRetryPolling,
                onSync = weTrakrViewModel::onSyncNow,
                onDisconnect = {
                    activeProvider = null
                    dismissOnConnected = null
                    disconnectProvider = TrackingProviderId.WETRAKR
                },
                onDismiss = {
                    if (!weTrakrState.isConnected) weTrakrViewModel.onCancel()
                    activeProvider = null
                    dismissOnConnected = null
                }
            )
        }
        null -> Unit
    }

    disconnectProvider?.let { provider ->
        NuvioDialog(
            onDismiss = {
                disconnectProvider = null
                activeProvider = provider
            },
            title = stringResource(
                when (provider) {
                    TrackingProviderId.TRAKT -> R.string.trakt_disconnect_title
                    TrackingProviderId.SIMKL -> R.string.simkl_disconnect_title
                    TrackingProviderId.MDBLIST -> R.string.mdblist_disconnect_title
                    TrackingProviderId.FLOPPY -> R.string.floppy_disconnect_title
                    TrackingProviderId.WETRAKR -> R.string.wetrakr_disconnect_title
                }
            ),
            subtitle = stringResource(
                when (provider) {
                    TrackingProviderId.TRAKT -> R.string.trakt_disconnect_subtitle
                    TrackingProviderId.SIMKL -> R.string.simkl_disconnect_subtitle
                    TrackingProviderId.MDBLIST -> R.string.mdblist_disconnect_subtitle
                    TrackingProviderId.FLOPPY -> R.string.floppy_disconnect_subtitle
                    TrackingProviderId.WETRAKR -> R.string.wetrakr_disconnect_subtitle
                }
            ),
            width = 520.dp,
            suppressFirstKeyUp = false
        ) {
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = {
                        disconnectProvider = null
                        activeProvider = provider
                    }
                )
                SettingsDialogActionButton(
                    text = stringResource(R.string.trakt_disconnect),
                    onClick = {
                        disconnectProvider = null
                        when (provider) {
                            TrackingProviderId.TRAKT -> traktViewModel.onDisconnectClick()
                            TrackingProviderId.SIMKL -> simklViewModel.onDisconnect()
                            TrackingProviderId.MDBLIST -> mdbListViewModel.onDisconnect()
                            TrackingProviderId.FLOPPY -> floppyViewModel.onDisconnect()
                            TrackingProviderId.WETRAKR -> weTrakrViewModel.onDisconnect()
                        }
                    },
                    primary = true
                )
            }
        }
    }

    if (showTransferFlow) {
        LibraryTransferFlow(
            availableModes = trackingState.availableLibrarySourceModes,
            onDismiss = { showTransferFlow = false }
        )
    }

    if (showLibrarySourceDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.trakt_library_source_dialog_title),
            subtitle = stringResource(R.string.tracking_library_source_dialog_subtitle),
            options = trackingState.availableLibrarySourceModes.map { mode ->
                SettingsPickerOption(mode, librarySourceLabel(mode))
            },
            selectedValue = trackingState.librarySourceMode,
            onOptionSelected = { mode ->
                trackingViewModel.selectLibrarySourceMode(mode)
                showLibrarySourceDialog = false
            },
            onDismiss = { showLibrarySourceDialog = false },
            width = 620.dp,
            maxHeight = 340.dp
        )
    }

    if (showWatchProgressDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.trakt_watch_progress_dialog_title),
            subtitle = stringResource(R.string.tracking_watch_progress_dialog_subtitle),
            options = trackingState.availableWatchProgressSources.map { source ->
                SettingsPickerOption(source, watchProgressSourceLabel(source))
            },
            selectedValue = trackingState.watchProgressSource,
            onOptionSelected = { source ->
                trackingViewModel.selectWatchProgressSource(source)
                showWatchProgressDialog = false
            },
            onDismiss = { showWatchProgressDialog = false },
            width = 660.dp,
            maxHeight = 360.dp
        )
    }

    if (showDaysCapDialog) {
        val options = remember {
            listOf(
                14,
                30,
                60,
                90,
                180,
                365,
                TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL
            )
        }
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.trakt_cw_window_title),
            subtitle = stringResource(R.string.trakt_cw_window_subtitle),
            options = options.map { days ->
                SettingsPickerOption(days, continueWatchingWindowLabel(days))
            },
            selectedValue = traktState.continueWatchingDaysCap,
            onOptionSelected = { days ->
                traktViewModel.onContinueWatchingDaysCapSelected(days)
                showDaysCapDialog = false
            },
            onDismiss = { showDaysCapDialog = false },
            width = 620.dp,
            maxHeight = 420.dp
        )
    }

    if (showMoreLikeThisSourceDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.trakt_more_like_this_source_dialog_title),
            subtitle = stringResource(R.string.trakt_more_like_this_source_dialog_subtitle),
            options = listOf(
                SettingsPickerOption(
                    MoreLikeThisSourcePreference.TRAKT,
                    stringResource(R.string.trakt_more_like_this_source_trakt)
                ),
                SettingsPickerOption(
                    MoreLikeThisSourcePreference.TMDB,
                    stringResource(R.string.trakt_more_like_this_source_tmdb)
                ),
                SettingsPickerOption(
                    MoreLikeThisSourcePreference.SIMKL,
                    stringResource(R.string.trakt_more_like_this_source_simkl)
                ),
                SettingsPickerOption(
                    MoreLikeThisSourcePreference.WETRAKR,
                    stringResource(R.string.wetrakr_name)
                )
            ),
            selectedValue = traktState.moreLikeThisSource,
            onOptionSelected = { source ->
                traktViewModel.onMoreLikeThisSourceSelected(source)
                showMoreLikeThisSourceDialog = false
            },
            onDismiss = { showMoreLikeThisSourceDialog = false },
            width = 620.dp,
            maxHeight = 320.dp
        )
    }

    WeTrakrUploadDialog(
        state = weTrakrUpload,
        onConfirm = weTrakrViewModel::onUploadConfirmed,
        onDismiss = weTrakrViewModel::onUploadDismissed
    )

    if (showWeTrakrDaysDialog) {
        val options = remember { listOf(14, 30, 60, 90, 180, 365, TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL) }
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.trakt_cw_window_title),
            subtitle = stringResource(R.string.wetrakr_cw_window_subtitle),
            options = options.map { days -> SettingsPickerOption(days, continueWatchingWindowLabel(days)) },
            selectedValue = weTrakrState.continueWatchingDays.toCapValue(),
            onOptionSelected = { days ->
                weTrakrViewModel.onContinueWatchingDays(if (days == TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL) 0 else days)
                showWeTrakrDaysDialog = false
            },
            onDismiss = { showWeTrakrDaysDialog = false },
            width = 620.dp,
            maxHeight = 420.dp
        )
    }

    if (showRatingSourceDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.tracking_ratings_title),
            subtitle = stringResource(R.string.tracking_ratings_dialog_subtitle),
            options = listOf(
                SettingsPickerOption<TrackingProviderId?>(
                    null,
                    ratingSourceLabel(null),
                    description = stringResource(R.string.tracking_ratings_off_stars_description)
                )
            ) + trackingState.availableRatingSources.map { source ->
                SettingsPickerOption<TrackingProviderId?>(
                    source,
                    ratingSourceLabel(source),
                    description = ratingSourceDescription(source)
                )
            },
            selectedValue = trackingState.ratingSource,
            onOptionSelected = { source ->
                trackingViewModel.selectRatingSource(source)
                showRatingSourceDialog = false
            },
            onDismiss = { showRatingSourceDialog = false },
            width = 660.dp,
            maxHeight = 420.dp
        )
    }

    if (showMdbListLibraryListsDialog) {
        MdbListLibraryListsDialog(
            state = mdbListLibraryLists,
            onToggle = mdbListViewModel::onToggleLibraryList,
            onDismiss = { showMdbListLibraryListsDialog = false }
        )
    }

    if (showAnimeIdDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.tracking_simkl_anime_id_title),
            subtitle = stringResource(R.string.tracking_simkl_anime_id_subtitle),
            options = listOf(
                SettingsPickerOption(
                    SimklAnimeIdPreference.IMDB,
                    stringResource(R.string.tracking_simkl_anime_id_imdb)
                ),
                SettingsPickerOption(
                    SimklAnimeIdPreference.MAL,
                    stringResource(R.string.tracking_simkl_anime_id_mal)
                ),
                SettingsPickerOption(
                    SimklAnimeIdPreference.KITSU,
                    stringResource(R.string.tracking_simkl_anime_id_kitsu)
                ),
                SettingsPickerOption(
                    SimklAnimeIdPreference.TVDB,
                    stringResource(R.string.tracking_simkl_anime_id_tvdb)
                )
            ),
            selectedValue = trackingState.simklAnimeIdPreference,
            onOptionSelected = { preference ->
                trackingViewModel.selectSimklAnimeIdPreference(preference)
                showAnimeIdDialog = false
            },
            onDismiss = { showAnimeIdDialog = false },
            width = 620.dp,
            maxHeight = 360.dp
        )
    }

    if (showRewatchModeDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.settings_tracking_rewatch_dialog_title),
            subtitle = stringResource(R.string.settings_tracking_rewatch_dialog_subtitle),
            options = simklRewatchModeOptions(),
            selectedValue = trackingState.simklRewatchMode,
            onOptionSelected = { mode ->
                trackingViewModel.setSimklRewatchMode(mode)
                showRewatchModeDialog = false
            },
            onDismiss = { showRewatchModeDialog = false },
            width = 660.dp,
            maxHeight = 460.dp
        )
    }

    if (rewatchUpgradeRequested) {
        SimklRewatchUpgradeDialog(onDismiss = trackingViewModel::dismissRewatchUpgrade)
    }
}

@Composable
internal fun TrackingSettingsOverview(
    standalone: Boolean = true,
    after: (@Composable () -> Unit)? = null,
    /** The highlight returns to one of the rows in [after], so the list starts there. */
    startAtAfter: Boolean = false,
    traktState: TraktUiState,
    simklState: SimklSettingsUiState,
    mdbListState: MdbListTrackerUiState,
    weTrakrState: WeTrakrTrackerUiState = WeTrakrTrackerUiState(),
    trackingState: TrackingSettingsUiState,
    traktFocusRequester: FocusRequester,
    simklFocusRequester: FocusRequester,
    mdbListFocusRequester: FocusRequester,
    floppyState: FloppyTrackerUiState = FloppyTrackerUiState(),
    floppyFocusRequester: FocusRequester = remember { FocusRequester() },
    onFloppyClick: () -> Unit = {},
    weTrakrFocusRequester: FocusRequester = FocusRequester(),
    libraryFocusRequester: FocusRequester,
    watchProgressFocusRequester: FocusRequester,
    continueWatchingFocusRequester: FocusRequester,
    moreLikeThisFocusRequester: FocusRequester,
    onTraktClick: () -> Unit,
    onSimklClick: () -> Unit,
    onMdbListClick: () -> Unit,
    onWeTrakrClick: () -> Unit = {},
    onWeTrakrDaysClick: () -> Unit = {},
    onWeTrakrUploadClick: () -> Unit = {},
    onLibrarySourceClick: () -> Unit,
    onTransferClick: () -> Unit = {},
    onWatchProgressClick: () -> Unit,
    onContinueWatchingWindowClick: () -> Unit,
    onCommentsChanged: (Boolean) -> Unit,
    onMoreLikeThisClick: () -> Unit,
    onAnimeIdClick: () -> Unit,
    onWatchedThresholdChange: (Int) -> Unit = {},
    onMdbListWatchedThresholdChange: (Int) -> Unit = {},
    onRewatchModeClick: () -> Unit = {},
    mdbListLibraryLists: MdbListLibraryListsUiState = MdbListLibraryListsUiState(),
    onMdbListLibraryListsClick: () -> Unit = {},
    ratingsFocusRequester: FocusRequester? = null,
    onRatingsClick: () -> Unit = {}
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = if (startAtAfter) 2 else 0)
    // Back on the menu, the page is entered at its first row again.
    val returned = remember { startAtAfter }
    LaunchedEffect(startAtAfter) { if (returned && !startAtAfter) listState.scrollToItem(0) }
    val traktPresentation = traktConnectionPresentation(traktState)
    val simklPresentation = simklConnectionPresentation(simklState)
    val mdbListPresentation = mdbListConnectionPresentation(mdbListState)
    val floppyPresentation = floppyConnectionPresentation(floppyState)
    val weTrakrPresentation = weTrakrConnectionPresentation(weTrakrState)
    val traktConnected = traktState.mode == TraktConnectionMode.CONNECTED || traktState.needsNewSignIn
    val traktProgressActive = trackingState.watchProgressSource == WatchProgressSource.TRAKT

    val content: @Composable () -> Unit = {
        SettingsJumpScroll(listState, SettingsCategory.TRACKING)
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SettingsDetailHeader(
                title = stringResource(if (after != null) R.string.settings_menu_tracking else R.string.settings_tracking_title),
                subtitle = stringResource(if (after != null) R.string.settings_menu_tracking_sub else R.string.settings_tracking_description)
            )
            Box(modifier = Modifier.weight(1f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(TrackingSettingsTestTags.OVERVIEW_LIST),
                    contentPadding = PaddingValues(bottom = NuvioTheme.spacing.md),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "tracking_accounts") {
                        SettingsGroupCard(
                            title = stringResource(R.string.tracking_accounts_title),
                            subtitle = stringResource(R.string.tracking_accounts_subtitle)
                        ) {
                            SettingsActionRow(
                                title = stringResource(R.string.trakt_name),
                                subtitle = traktPresentation.subtitle,
                                value = traktPresentation.value,
                                valueColor = traktPresentation.color,
                                leadingRawIconRes = R.raw.trakt_tv_favicon,
                                leadingArtworkSize = 40.dp,
                                onClick = onTraktClick,
                                modifier = Modifier
                                    .focusRequester(traktFocusRequester)
                                    .testTag(TrackingSettingsTestTags.TRAKT_PROVIDER)
                            )
                            SettingsActionRow(
                                title = stringResource(R.string.simkl_name),
                                subtitle = simklPresentation.subtitle,
                                value = simklPresentation.value,
                                valueColor = simklPresentation.color,
                                leadingRawIconRes = R.raw.simkl_tv_glyph,
                                leadingArtworkSize = 40.dp,
                                onClick = onSimklClick,
                                modifier = Modifier
                                    .focusRequester(simklFocusRequester)
                                    .testTag(TrackingSettingsTestTags.SIMKL_PROVIDER)
                            )
                            SettingsActionRow(
                                title = stringResource(R.string.mdblist_name),
                                subtitle = mdbListPresentation.subtitle,
                                value = mdbListPresentation.value,
                                valueColor = mdbListPresentation.color,
                                leadingRawIconRes = R.raw.mdblist_logo,
                                leadingArtworkSize = 40.dp,
                                onClick = onMdbListClick,
                                modifier = Modifier
                                    .focusRequester(mdbListFocusRequester)
                                    .testTag(TrackingSettingsTestTags.MDBLIST_PROVIDER)
                            )
                            SettingsActionRow(
                                title = stringResource(R.string.floppy_name),
                                subtitle = floppyPresentation.subtitle,
                                value = floppyPresentation.value,
                                valueColor = floppyPresentation.color,
                                leadingRawIconRes = R.raw.floppy_logo,
                                leadingArtworkSize = 40.dp,
                                onClick = onFloppyClick,
                                modifier = Modifier
                                    .focusRequester(floppyFocusRequester)
                                    .testTag(TrackingSettingsTestTags.FLOPPY_PROVIDER)
                            )
                            SettingsActionRow(
                                title = stringResource(R.string.wetrakr_name),
                                subtitle = weTrakrPresentation.subtitle,
                                value = weTrakrPresentation.value,
                                valueColor = weTrakrPresentation.color,
                                leadingRawIconRes = R.raw.wetrakr_icon,
                                leadingArtworkSize = 40.dp,
                                onClick = onWeTrakrClick,
                                modifier = Modifier
                                    .focusRequester(weTrakrFocusRequester)
                                    .testTag(TrackingSettingsTestTags.WETRAKR_PROVIDER)
                            )
                        }
                    }
                    item(key = "tracking_sources") {
                        SettingsGroupCard(
                            title = stringResource(R.string.tracking_sources_title),
                            subtitle = stringResource(R.string.tracking_sources_subtitle)
                        ) {
                            SettingsActionRow(
                                title = stringResource(R.string.trakt_library_source_title),
                                subtitle = stringResource(R.string.trakt_library_source_subtitle),
                                value = librarySourceLabel(trackingState.librarySourceMode),
                                enabled = trackingState.isReady,
                                onClick = onLibrarySourceClick,
                                modifier = Modifier
                                    .focusRequester(libraryFocusRequester)
                                    .testTag(TrackingSettingsTestTags.LIBRARY_SOURCE)
                            )
                            SettingsActionRow(
                                title = stringResource(R.string.library_transfer_row_title),
                                subtitle = stringResource(R.string.library_transfer_row_subtitle),
                                enabled = trackingState.isReady,
                                onClick = onTransferClick
                            )
                            SettingsActionRow(
                                title = stringResource(R.string.trakt_watch_progress_title),
                                subtitle = stringResource(R.string.trakt_watch_progress_subtitle),
                                value = watchProgressSourceLabel(trackingState.watchProgressSource),
                                enabled = trackingState.isReady,
                                onClick = onWatchProgressClick,
                                modifier = Modifier
                                    .focusRequester(watchProgressFocusRequester)
                                    .testTag(TrackingSettingsTestTags.WATCH_PROGRESS_SOURCE)
                            )
                            if (traktConnected || simklState.mode == SimklConnectionMode.CONNECTED || weTrakrState.isConnected) {
                                SettingsActionRow(
                                    title = stringResource(R.string.trakt_more_like_this_source_title),
                                    subtitle = stringResource(R.string.trakt_more_like_this_source_subtitle),
                                    value = moreLikeThisSourceLabel(traktState.moreLikeThisSource),
                                    enabled = true,
                                    onClick = onMoreLikeThisClick,
                                    modifier = Modifier
                                        .focusRequester(moreLikeThisFocusRequester)
                                        .testTag(TrackingSettingsTestTags.MORE_LIKE_THIS)
                                )
                            }
                            if (trackingState.availableRatingSources.isNotEmpty()) {
                                SettingsActionRow(
                                    title = stringResource(R.string.tracking_ratings_title),
                                    subtitle = stringResource(R.string.tracking_ratings_subtitle),
                                    value = ratingSourceLabel(trackingState.ratingSource),
                                    onClick = onRatingsClick,
                                    modifier = Modifier
                                        .then(ratingsFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                                        .testTag(TrackingSettingsTestTags.RATINGS)
                                )
                            }
                        }
                    }
                    if (after != null) item(key = "tracking_after") { SettingsGroupCard(modifier = Modifier.fillMaxWidth()) { after() } }
                    if (traktConnected) {
                        item(key = "tracking_trakt_features") {
                            SettingsGroupCard(
                                title = stringResource(R.string.tracking_trakt_features_title),
                                subtitle = stringResource(R.string.tracking_trakt_features_subtitle)
                            ) {
                                SettingsActionRow(
                                    title = stringResource(R.string.trakt_continue_watching_window),
                                    subtitle = if (!traktProgressActive) {
                                        stringResource(R.string.tracking_trakt_progress_required)
                                    } else {
                                        stringResource(R.string.trakt_continue_watching_subtitle)
                                    },
                                    value = continueWatchingWindowLabel(traktState.continueWatchingDaysCap),
                                    enabled = traktProgressActive,
                                    onClick = onContinueWatchingWindowClick,
                                    modifier = Modifier
                                        .focusRequester(continueWatchingFocusRequester)
                                        .testTag(TrackingSettingsTestTags.CONTINUE_WATCHING)
                                )
                                SettingsToggleRow(
                                    title = stringResource(R.string.trakt_comments_title),
                                    subtitle = stringResource(R.string.trakt_comments_subtitle),
                                    checked = traktState.showMetaComments,
                                    enabled = true,
                                    onToggle = {
                                        onCommentsChanged(!traktState.showMetaComments)
                                    },
                                    modifier = Modifier.testTag(TrackingSettingsTestTags.COMMENTS)
                                )
                            }
                        }
                    }
                    if (simklState.mode == SimklConnectionMode.CONNECTED) {
                        item(key = "tracking_simkl_features") {
                            SettingsGroupCard(
                                title = stringResource(R.string.tracking_simkl_features_title),
                                subtitle = stringResource(R.string.tracking_simkl_features_subtitle)
                            ) {
                                SettingsActionRow(
                                    title = stringResource(R.string.tracking_simkl_anime_id_title),
                                    subtitle = stringResource(R.string.tracking_simkl_anime_id_subtitle),
                                    value = animeIdPreferenceLabel(trackingState.simklAnimeIdPreference),
                                    onClick = onAnimeIdClick,
                                    modifier = Modifier.testTag("tracking_simkl_anime_id")
                                )
                                SliderSettingsItem(
                                    title = stringResource(R.string.settings_tracking_completion_title),
                                    subtitle = stringResource(R.string.settings_tracking_completion_subtitle),
                                    value = trackingState.simklWatchedThresholdPercent,
                                    valueText = stringResource(
                                        R.string.settings_tracking_completion_value,
                                        trackingState.simklWatchedThresholdPercent.toString()
                                    ),
                                    minValue = SIMKL_WATCHED_THRESHOLD_MIN_PERCENT,
                                    maxValue = SIMKL_WATCHED_THRESHOLD_MAX_PERCENT,
                                    step = 1,
                                    showStepper = false,
                                    onValueChange = onWatchedThresholdChange,
                                    modifier = Modifier.testTag(TrackingSettingsTestTags.WATCHED_THRESHOLD)
                                )
                                SettingsActionRow(
                                    title = stringResource(R.string.settings_tracking_rewatch_title),
                                    subtitle = stringResource(R.string.settings_tracking_rewatch_subtitle),
                                    value = simklRewatchModeLabel(trackingState.simklRewatchMode),
                                    onClick = onRewatchModeClick,
                                    modifier = Modifier.testTag(TrackingSettingsTestTags.REWATCH_MODE)
                                )
                            }
                        }
                    }
                    if (weTrakrState.isConnected) {
                        item(key = "tracking_wetrakr_features") {
                            SettingsGroupCard(
                                title = stringResource(R.string.tracking_wetrakr_features_title),
                                subtitle = stringResource(R.string.tracking_wetrakr_features_subtitle)
                            ) {
                                SettingsActionRow(
                                    title = stringResource(R.string.wetrakr_upload_title),
                                    subtitle = stringResource(R.string.wetrakr_upload_subtitle),
                                    onClick = onWeTrakrUploadClick,
                                    modifier = Modifier.testTag(TrackingSettingsTestTags.WETRAKR_UPLOAD)
                                )
                                SettingsActionRow(
                                    title = stringResource(R.string.trakt_continue_watching_window),
                                    subtitle = stringResource(R.string.wetrakr_continue_watching_subtitle),
                                    value = continueWatchingWindowLabel(weTrakrState.continueWatchingDays.toCapValue()),
                                    onClick = onWeTrakrDaysClick,
                                    modifier = Modifier.testTag(TrackingSettingsTestTags.WETRAKR_CONTINUE_WATCHING)
                                )
                            }
                        }
                    }
                    if (mdbListState.isConnected) {
                        item(key = "tracking_mdblist_features") {
                            SettingsGroupCard(
                                title = stringResource(R.string.tracking_mdblist_features_title),
                                subtitle = stringResource(R.string.tracking_mdblist_features_subtitle)
                            ) {
                                SettingsActionRow(
                                    title = stringResource(R.string.mdblist_library_lists),
                                    subtitle = stringResource(R.string.mdblist_library_lists_description),
                                    value = mdbListLibraryLists.lists.takeIf { it.isNotEmpty() }?.let { lists ->
                                        stringResource(R.string.mdblist_library_lists_summary, lists.count { it.visible }, lists.size)
                                    },
                                    onClick = onMdbListLibraryListsClick,
                                    modifier = Modifier.testTag(TrackingSettingsTestTags.MDBLIST_LIBRARY_LISTS)
                                )
                                SliderSettingsItem(
                                    title = stringResource(R.string.settings_tracking_completion_title),
                                    subtitle = stringResource(R.string.settings_tracking_completion_subtitle),
                                    value = trackingState.mdbListWatchedThresholdPercent,
                                    valueText = stringResource(
                                        R.string.settings_tracking_completion_value,
                                        trackingState.mdbListWatchedThresholdPercent.toString()
                                    ),
                                    minValue = SIMKL_WATCHED_THRESHOLD_MIN_PERCENT,
                                    maxValue = SIMKL_WATCHED_THRESHOLD_MAX_PERCENT,
                                    step = 1,
                                    showStepper = false,
                                    onValueChange = onMdbListWatchedThresholdChange,
                                    modifier = Modifier.testTag(TrackingSettingsTestTags.MDBLIST_WATCHED_THRESHOLD)
                                )
                            }
                        }
                    }
                }
                SettingsVerticalScrollIndicators(state = listState)
            }
        }
    }
    if (standalone) {
        SettingsStandaloneScaffold(
            title = stringResource(R.string.settings_tracking_title),
            subtitle = stringResource(R.string.settings_tracking_description),
            classicContainer = false
        ) { content() }
    } else {
        content()
    }
}

private data class TrackingConnectionPresentation(
    val subtitle: String,
    val value: String,
    val color: Color
)

@Composable
private fun traktConnectionPresentation(state: TraktUiState): TrackingConnectionPresentation {
    return when {
        state.isLoading && state.mode != TraktConnectionMode.CONNECTED -> TrackingConnectionPresentation(
            subtitle = stringResource(R.string.tracking_connecting_provider, stringResource(R.string.trakt_name)),
            value = stringResource(R.string.tracking_status_connecting),
            color = NuvioTheme.colors.Info
        )
        state.mode == TraktConnectionMode.CONNECTED && state.needsNewSignIn -> TrackingConnectionPresentation(
            subtitle = stringResource(R.string.trakt_needs_new_sign_in),
            value = stringResource(R.string.trakt_sign_in_again),
            color = NuvioTheme.colors.Warning
        )
        state.mode == TraktConnectionMode.CONNECTED -> TrackingConnectionPresentation(
            subtitle = stringResource(
                R.string.trakt_connected_as,
                state.username ?: stringResource(R.string.trakt_user_fallback)
            ),
            value = stringResource(R.string.tracking_status_connected),
            color = NuvioTheme.colors.Success
        )
        state.mode == TraktConnectionMode.AWAITING_APPROVAL -> TrackingConnectionPresentation(
            subtitle = stringResource(R.string.tracking_finish_connection),
            value = stringResource(R.string.tracking_status_waiting),
            color = NuvioTheme.colors.Warning
        )
        else -> TrackingConnectionPresentation(
            subtitle = stringResource(R.string.trakt_description),
            value = stringResource(R.string.tracking_status_disconnected),
            color = NuvioTheme.colors.TextSecondary
        )
    }
}

@Composable
private fun simklConnectionPresentation(state: SimklSettingsUiState): TrackingConnectionPresentation {
    return when {
        state.isLoading && state.mode != SimklConnectionMode.CONNECTED -> TrackingConnectionPresentation(
            subtitle = stringResource(R.string.tracking_connecting_provider, stringResource(R.string.simkl_name)),
            value = stringResource(R.string.tracking_status_connecting),
            color = NuvioTheme.colors.Info
        )
        state.mode == SimklConnectionMode.CONNECTED -> TrackingConnectionPresentation(
            subtitle = stringResource(
                R.string.simkl_connected_as,
                state.username ?: stringResource(R.string.simkl_user_fallback)
            ),
            value = stringResource(R.string.tracking_status_connected),
            color = NuvioTheme.colors.Success
        )
        state.mode == SimklConnectionMode.AWAITING_APPROVAL -> TrackingConnectionPresentation(
            subtitle = stringResource(R.string.tracking_finish_connection),
            value = stringResource(R.string.tracking_status_waiting),
            color = NuvioTheme.colors.Warning
        )
        else -> TrackingConnectionPresentation(
            subtitle = stringResource(R.string.simkl_description),
            value = stringResource(R.string.tracking_status_disconnected),
            color = NuvioTheme.colors.TextSecondary
        )
    }
}

@Composable
private fun floppyConnectionPresentation(state: FloppyTrackerUiState): TrackingConnectionPresentation = when {
    state.isConnected -> TrackingConnectionPresentation(
        stringResource(R.string.floppy_connected_to, state.serverLabel.orEmpty()),
        stringResource(R.string.tracking_status_connected), NuvioTheme.colors.Success
    )
    state.session != null -> TrackingConnectionPresentation(
        state.errorMessage ?: stringResource(R.string.tracking_finish_connection),
        stringResource(R.string.tracking_status_waiting), NuvioTheme.colors.Warning
    )
    else -> TrackingConnectionPresentation(
        stringResource(R.string.floppy_tracking_description),
        stringResource(R.string.tracking_status_disconnected), NuvioTheme.colors.TextSecondary
    )
}

@Composable
private fun mdbListConnectionPresentation(state: MdbListTrackerUiState): TrackingConnectionPresentation = when {
    state.isLoading && !state.isConnected -> TrackingConnectionPresentation(
        stringResource(R.string.tracking_connecting_provider, stringResource(R.string.mdblist_name)),
        stringResource(R.string.tracking_status_connecting), NuvioTheme.colors.Info
    )
    state.isConnected -> TrackingConnectionPresentation(
        stringResource(R.string.mdblist_connected_as, state.username ?: stringResource(R.string.mdblist_account_fallback)),
        stringResource(R.string.tracking_status_connected), NuvioTheme.colors.Success
    )
    state.session != null -> TrackingConnectionPresentation(
        state.errorMessage ?: stringResource(R.string.tracking_finish_connection),
        stringResource(R.string.tracking_status_waiting), NuvioTheme.colors.Warning
    )
    else -> TrackingConnectionPresentation(
        state.errorMessage ?: stringResource(R.string.mdblist_tracking_description),
        stringResource(R.string.tracking_status_disconnected), NuvioTheme.colors.TextSecondary
    )
}

@Composable
private fun weTrakrConnectionPresentation(state: WeTrakrTrackerUiState): TrackingConnectionPresentation = when {
    state.isLoading && !state.isConnected -> TrackingConnectionPresentation(
        stringResource(R.string.tracking_connecting_provider, stringResource(R.string.wetrakr_name)),
        stringResource(R.string.tracking_status_connecting), NuvioTheme.colors.Info
    )
    state.isConnected && state.pausedUntilEpochMs != null -> TrackingConnectionPresentation(
        stringResource(R.string.wetrakr_daily_limit_row, weTrakrTime(state.pausedUntilEpochMs)),
        stringResource(R.string.wetrakr_status_paused), NuvioTheme.colors.Warning
    )
    state.isConnected -> TrackingConnectionPresentation(
        stringResource(R.string.wetrakr_connected_as, state.username ?: stringResource(R.string.wetrakr_account_fallback)),
        stringResource(R.string.tracking_status_connected), NuvioTheme.colors.Success
    )
    state.session != null -> TrackingConnectionPresentation(
        state.errorMessage ?: stringResource(R.string.tracking_finish_connection),
        stringResource(R.string.tracking_status_waiting), NuvioTheme.colors.Warning
    )
    else -> TrackingConnectionPresentation(
        state.errorMessage ?: stringResource(R.string.wetrakr_tracking_description),
        stringResource(R.string.tracking_status_disconnected), NuvioTheme.colors.TextSecondary
    )
}

private fun weTrakrTime(epochMs: Long): String = java.time.format.DateTimeFormatter
    .ofLocalizedTime(java.time.format.FormatStyle.SHORT)
    .withZone(java.time.ZoneId.systemDefault())
    .format(java.time.Instant.ofEpochMilli(epochMs))

private fun Int.toCapValue(): Int = if (this <= 0) TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL else this

@Composable
private fun watchProgressSourceLabel(source: WatchProgressSource): String = when (source) {
    WatchProgressSource.TRAKT -> stringResource(R.string.trakt_name)
    WatchProgressSource.SIMKL -> stringResource(R.string.simkl_name)
    WatchProgressSource.MDBLIST -> stringResource(R.string.mdblist_name)
    WatchProgressSource.WETRAKR -> stringResource(R.string.wetrakr_name)
    WatchProgressSource.NUVIO_SYNC -> stringResource(R.string.trakt_watch_progress_source_nuvio)
}

@Composable
internal fun librarySourceLabel(mode: LibrarySourceMode): String = when (mode) {
    LibrarySourceMode.TRAKT -> stringResource(R.string.trakt_name)
    LibrarySourceMode.SIMKL -> stringResource(R.string.simkl_name)
    LibrarySourceMode.MDBLIST -> stringResource(R.string.mdblist_name)
    LibrarySourceMode.WETRAKR -> stringResource(R.string.wetrakr_name)
    LibrarySourceMode.LOCAL -> stringResource(R.string.trakt_library_source_nuvio)
}

@Composable
private fun moreLikeThisSourceLabel(source: MoreLikeThisSourcePreference): String = when (source) {
    MoreLikeThisSourcePreference.TRAKT -> stringResource(R.string.trakt_name)
    MoreLikeThisSourcePreference.TMDB -> stringResource(R.string.trakt_more_like_this_source_tmdb)
    MoreLikeThisSourcePreference.SIMKL -> stringResource(R.string.trakt_more_like_this_source_simkl)
    MoreLikeThisSourcePreference.WETRAKR -> stringResource(R.string.wetrakr_name)
}

@Composable
private fun ratingSourceLabel(source: TrackingProviderId?): String = when (source) {
    TrackingProviderId.TRAKT -> stringResource(R.string.trakt_name)
    TrackingProviderId.SIMKL -> stringResource(R.string.simkl_name)
    TrackingProviderId.MDBLIST -> stringResource(R.string.mdblist_name)
    TrackingProviderId.FLOPPY -> stringResource(R.string.floppy_name)
    TrackingProviderId.WETRAKR -> stringResource(R.string.wetrakr_name)
    null -> stringResource(R.string.trakt_setting_off)
}

@Composable
private fun ratingSourceDescription(source: TrackingProviderId): String? = when (source) {
    TrackingProviderId.SIMKL -> stringResource(R.string.tracking_ratings_simkl_watched_description)
    TrackingProviderId.MDBLIST -> stringResource(R.string.tracking_ratings_mdblist_description)
    TrackingProviderId.TRAKT -> stringResource(R.string.tracking_ratings_trakt_description)
    TrackingProviderId.FLOPPY, TrackingProviderId.WETRAKR -> null
}

@Composable
private fun continueWatchingWindowLabel(days: Int): String {
    return if (days == TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL) {
        stringResource(R.string.trakt_all_history)
    } else {
        stringResource(R.string.trakt_days_format, days)
    }
}

@Composable
private fun animeIdPreferenceLabel(preference: SimklAnimeIdPreference): String = when (preference) {
    SimklAnimeIdPreference.IMDB -> stringResource(R.string.tracking_simkl_anime_id_imdb)
    SimklAnimeIdPreference.MAL -> stringResource(R.string.tracking_simkl_anime_id_mal)
    SimklAnimeIdPreference.KITSU -> stringResource(R.string.tracking_simkl_anime_id_kitsu)
    SimklAnimeIdPreference.TVDB -> stringResource(R.string.tracking_simkl_anime_id_tvdb)
}

@Composable
private fun simklRewatchModeLabel(mode: SimklRewatchMode): String = when (mode) {
    SimklRewatchMode.OFF -> stringResource(R.string.settings_tracking_rewatch_off)
    SimklRewatchMode.SEMI_AUTOMATIC -> stringResource(R.string.settings_tracking_rewatch_semi)
    SimklRewatchMode.AUTOMATIC -> stringResource(R.string.settings_tracking_rewatch_automatic)
}

@Composable
private fun simklRewatchModeOptions(): List<SettingsPickerOption<SimklRewatchMode>> = listOf(
    SettingsPickerOption(
        value = SimklRewatchMode.OFF,
        title = stringResource(R.string.settings_tracking_rewatch_off),
        description = stringResource(R.string.settings_tracking_rewatch_off_subtitle)
    ),
    SettingsPickerOption(
        value = SimklRewatchMode.SEMI_AUTOMATIC,
        title = stringResource(R.string.settings_tracking_rewatch_semi),
        description = stringResource(R.string.settings_tracking_rewatch_semi_subtitle)
    ),
    SettingsPickerOption(
        value = SimklRewatchMode.AUTOMATIC,
        title = stringResource(R.string.settings_tracking_rewatch_automatic),
        description = stringResource(R.string.settings_tracking_rewatch_automatic_subtitle)
    )
)

private enum class TrackingFocusTarget {
    TRAKT,
    SIMKL,
    MDBLIST,
    FLOPPY,
    WETRAKR,
    LIBRARY,
    WATCH_PROGRESS,
    CONTINUE_WATCHING,
    MORE_LIKE_THIS,
    RATINGS
}

internal object TrackingSettingsTestTags {
    const val OVERVIEW_LIST = "tracking_overview_list"
    const val TRAKT_PROVIDER = "tracking_provider_trakt"
    const val SIMKL_PROVIDER = "tracking_provider_simkl"
    const val MDBLIST_PROVIDER = "tracking_provider_mdblist"
    const val FLOPPY_PROVIDER = "tracking_provider_floppy"
    const val WETRAKR_PROVIDER = "tracking_provider_wetrakr"
    const val WETRAKR_CONTINUE_WATCHING = "tracking_wetrakr_continue_watching"
    const val WETRAKR_UPLOAD = "tracking_wetrakr_upload"
    const val MDBLIST_LIBRARY_LISTS = "tracking_mdblist_library_lists"
    const val MDBLIST_WATCHED_THRESHOLD = "tracking_mdblist_watched_threshold"
    const val LIBRARY_SOURCE = "tracking_source_library"
    const val WATCH_PROGRESS_SOURCE = "tracking_source_watch_progress"
    const val CONTINUE_WATCHING = "tracking_trakt_continue_watching"
    const val COMMENTS = "tracking_trakt_comments"
    const val MORE_LIKE_THIS = "tracking_trakt_more_like_this"
    const val WATCHED_THRESHOLD = "tracking_simkl_watched_threshold"
    const val REWATCH_MODE = "tracking_simkl_rewatch_mode"
    const val RATINGS = "tracking_source_ratings"
}
