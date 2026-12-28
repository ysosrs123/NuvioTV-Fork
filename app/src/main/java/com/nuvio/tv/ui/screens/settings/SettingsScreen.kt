@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Reorder
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import com.nuvio.tv.ui.light.movingWidth
import com.nuvio.tv.ui.light.movingHeight
import com.nuvio.tv.ui.util.isRtlLayout
import com.nuvio.tv.ui.v2.components.sidebarPageContent

import com.nuvio.tv.domain.model.AuthState

import com.nuvio.tv.ui.components.NuvioNoticePill
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.activity.compose.BackHandler
import androidx.annotation.RawRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.core.build.IssueReports
import com.nuvio.tv.domain.model.ExperienceMode
import com.nuvio.tv.domain.model.SettingsUiStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import com.nuvio.tv.data.local.ExperienceModeLoad
import kotlin.math.roundToInt

internal enum class IntegrationSettingsSection {
    Hub,
    Debrid,
    Usenet,
    Tmdb,
    MdbList,
    AnimeSkip
}

/** A visit to the Quality rules page from Playback's Quality rules row, and the way back to it. */
private enum class QualityRulesTrip {
    None,
    Out,
    Back
}

/** A visit to Atmosphere's page from Appearance's Atmosphere row, and the way back to it. */
private enum class AtmosphereTrip {
    None,
    Out,
    Back
}

internal enum class SettingsSectionDestination {
    Inline,
    External
}

internal data class SettingsSectionSpec(
    val category: SettingsCategory,
    val title: String,
    val icon: ImageVector? = null,
    @param:RawRes val rawIconRes: Int? = null,
    val destination: SettingsSectionDestination
)

internal const val SETTINGS_DETAIL_FOCUS_DELAY_MS = 120L
private const val SETTINGS_JUMP_TIMEOUT_MS = 3_000L
/** A section still opening can bring the row a moment after the page was walked. */
private const val SETTINGS_JUMP_LATE_ROW_MS = 1_000L
private const val SETTINGS_JUMP_NOTICE_MS = 5_000L
private const val SETTINGS_JUMP_GLOW_MS = 1_600L
// The rail gets the same treatment as the options pane: bring the item into view, then keep
// asking for a short while as it settles.
private const val SETTINGS_RAIL_FOCUS_RETRY_WINDOW_MS = 200L

/**
 * Stands for "no attempt handed focus to the rail container". Attempts are numbered from one, so
 * this has to sit outside that range: at zero it matches the number the counter starts on, and the
 * first time the rail takes focus the mark reads as set and the restoration is skipped.
 */
private const val NO_RAIL_FALLBACK = -1L
private const val SETTINGS_DETAIL_ANIM_IN_DURATION_MS = 200
private const val SETTINGS_DETAIL_ANIM_OUT_DURATION_MS = 180
internal const val SETTINGS_PANE_SETTLE_MS = 100L
/** While one press follows another quickly, so that no page is begun between two of them. */
internal const val SETTINGS_PANE_SETTLE_QUICK_MS = 160L
private const val SETTINGS_QUICK_PRESS_MS = 200L
private const val SETTINGS_TRAIL_SETTLE_MS = 600L

/** The open Settings page for a crash report, which otherwise only says "settings". */
internal fun settingsTrail(category: SettingsCategory, section: IntegrationSettingsSection?): String =
    listOfNotNull("settings", category.name.lowercase(java.util.Locale.ROOT), section?.name?.lowercase(java.util.Locale.ROOT)).joinToString(" ")

/**
 * How long the options next to the menu wait before showing [target]. Moving along the menu shows a
 * category's options once focus rests on it, so passing through does not build every page on the way.
 */
internal fun settingsPaneSettleMs(shown: SettingsCategory, target: SettingsCategory, movingAlongMenu: Boolean, sinceLastMove: Long = Long.MAX_VALUE): Long = when {
    shown == target || !movingAlongMenu -> 0L
    sinceLastMove < SETTINGS_QUICK_PRESS_MS -> SETTINGS_PANE_SETTLE_QUICK_MS
    else -> SETTINGS_PANE_SETTLE_MS
}

/**
 * How long a focus hand-over waits before its first request. Options already showing the category take
 * focus on the next frame. A page that is being swapped inside the options (a sub-page opening or
 * closing) keeps the short wait so the request does not land on the page that is leaving.
 */
internal fun settingsPaneFocusDelayMs(handover: Boolean): Long =
    if (handover) SETTINGS_DETAIL_FOCUS_DELAY_MS else 0L

internal enum class RailEntry { NONE, STAY, PENDING_PANE, QUALITY_RULES, FIRST_ROW }

/**
 * What a sideways press on the menu does. Only the press toward the options enters them: to the page
 * still catching up with the menu, to the open Quality rules page, or otherwise to the page's first row.
 * An entry that opens a screen of its own, such as Account, has no options beside it to enter.
 */
internal fun railSideEntry(
    pressedRight: Boolean,
    isRtl: Boolean,
    paneBehind: Boolean,
    qualityRulesOpen: Boolean,
    opensOwnScreen: Boolean = false
): RailEntry =
    when {
        pressedRight == isRtl -> RailEntry.NONE
        opensOwnScreen -> RailEntry.STAY
        paneBehind -> RailEntry.PENDING_PANE
        qualityRulesOpen -> RailEntry.QUALITY_RULES
        else -> RailEntry.FIRST_ROW
    }

// The focus window has two parts: settingsPaneFocusDelayMs before the first request, then
// this long retrying once per frame, so a category has both added together before focus falls
// back to a directional move. This part is taken from the enter animation so the two cannot
// drift apart, and is timed rather than counted in frames since a frame count assumes a
// refresh rate. The worst case wait before the fallback is SETTINGS_DETAIL_FOCUS_DELAY_MS plus
// this window, not this window alone.
private const val SETTINGS_DETAIL_FOCUS_RETRY_WINDOW_MS = SETTINGS_DETAIL_ANIM_IN_DURATION_MS
private const val PANE_HANDOVER_FOCUS_WINDOW_MS = 2_000

@Composable
private fun settingsSectionSpec(category: SettingsCategory): SettingsSectionSpec = when (category) {
    SettingsCategory.SEARCH -> SettingsSectionSpec(category, stringResource(R.string.settings_search_rail), Icons.Default.Search, destination = SettingsSectionDestination.Inline)
    SettingsCategory.ACCOUNT -> SettingsSectionSpec(category, stringResource(R.string.settings_account), Icons.Default.Person, destination = SettingsSectionDestination.Inline)
    SettingsCategory.PROFILES -> SettingsSectionSpec(category, stringResource(R.string.settings_profiles), Icons.Default.People, destination = SettingsSectionDestination.Inline)
    SettingsCategory.APPEARANCE -> SettingsSectionSpec(category, stringResource(R.string.appearance_title), Icons.Default.Palette, destination = SettingsSectionDestination.Inline)
    SettingsCategory.LAYOUT -> SettingsSectionSpec(category, stringResource(R.string.settings_layout), Icons.Default.GridView, destination = SettingsSectionDestination.Inline)
    SettingsCategory.CONTENT_DISCOVERY -> SettingsSectionSpec(category, stringResource(R.string.settings_content_discovery), Icons.Default.Explore, destination = SettingsSectionDestination.Inline)
    SettingsCategory.PLAYBACK -> SettingsSectionSpec(category, stringResource(R.string.settings_playback), Icons.Rounded.PlayArrow, destination = SettingsSectionDestination.Inline)
    SettingsCategory.SCOUT -> SettingsSectionSpec(category, stringResource(R.string.scout_title), rawIconRes = R.raw.sidebar_scout, destination = SettingsSectionDestination.Inline)
    SettingsCategory.INTEGRATION -> SettingsSectionSpec(category, stringResource(R.string.settings_integration), Icons.Default.Link, destination = SettingsSectionDestination.Inline)
    SettingsCategory.TRACKING -> SettingsSectionSpec(category, stringResource(R.string.settings_tracking_title), Icons.Default.Sync, destination = SettingsSectionDestination.Inline)
    SettingsCategory.ADVANCED -> SettingsSectionSpec(category, stringResource(R.string.settings_advanced), Icons.Default.Build, destination = SettingsSectionDestination.Inline)
    SettingsCategory.BACKUP -> SettingsSectionSpec(category, stringResource(R.string.backup_title), Icons.Default.SettingsBackupRestore, destination = SettingsSectionDestination.Inline)
    SettingsCategory.REPORT -> SettingsSectionSpec(category, stringResource(R.string.report_panel_title), Icons.Default.BugReport, destination = SettingsSectionDestination.Inline)
    SettingsCategory.ABOUT -> SettingsSectionSpec(category, stringResource(R.string.about_title), Icons.Default.Info, destination = SettingsSectionDestination.Inline)
    SettingsCategory.DEBUG -> SettingsSectionSpec(category, stringResource(R.string.settings_debug), Icons.Default.BugReport, destination = SettingsSectionDestination.Inline)
    SettingsCategory.EXPERIENCE -> SettingsSectionSpec(category, stringResource(R.string.settings_experience), Icons.Default.Tune, destination = SettingsSectionDestination.Inline)
    SettingsCategory.SOUND -> SettingsSectionSpec(category, stringResource(R.string.settings_menu_sound), Icons.AutoMirrored.Filled.VolumeUp, destination = SettingsSectionDestination.Inline)
    SettingsCategory.SUBTITLES -> SettingsSectionSpec(category, stringResource(R.string.settings_menu_subtitles), Icons.Default.Subtitles, destination = SettingsSectionDestination.Inline)
    SettingsCategory.PICTURE -> SettingsSectionSpec(category, stringResource(R.string.settings_menu_picture), Icons.Default.Tv, destination = SettingsSectionDestination.Inline)
    SettingsCategory.HELP -> SettingsSectionSpec(category, stringResource(R.string.settings_menu_help), Icons.Default.Info, destination = SettingsSectionDestination.Inline)
    SettingsCategory.MY_ACCOUNT, SettingsCategory.SOURCE_CHOICE, SettingsCategory.SOURCE_CARDS, SettingsCategory.TORRENTS ->
        SettingsSectionSpec(category, stringResource(category.searchTitle()), destination = SettingsSectionDestination.Inline)
}

@Composable
fun SettingsScreen(
    startPage: String? = null,
    showBuiltInHeader: Boolean = true,
    onNavigateToAddons: () -> Unit = {},
    onNavigateToPlugins: () -> Unit = {},
    onNavigateToScoutTaste: () -> Unit = {},
    onNavigateToScoutRoute: (String) -> Unit = {},
    onNavigateToWatchParty: () -> Unit = {},
    onNavigateToCatalogOrder: () -> Unit = {},
    onNavigateToCollections: () -> Unit = {},
    onNavigateToAuthQrSignIn: () -> Unit = {},
    onNavigateToManageProfiles: () -> Unit = {},
    onNavigateToSupportersContributors: () -> Unit = {},
    onNavigateToLicensesAttributions: () -> Unit = {},
    profileViewModel: ProfileSettingsViewModel = hiltViewModel(),
    experienceModeViewModel: ExperienceModeSettingsViewModel = hiltViewModel()
) {
    val isPrimaryProfileActive by profileViewModel.isPrimaryProfileActive.collectAsStateWithLifecycle()
    val isAddonManagementReadOnly by profileViewModel.isAddonManagementReadOnly.collectAsStateWithLifecycle()
    val experienceModeState by experienceModeViewModel.modeState.collectAsStateWithLifecycle(
        initialValue = experienceModeViewModel.modeState.value
    )
    val loadedExperienceMode = (experienceModeState as? ExperienceModeLoad.Loaded)?.mode
    val experienceModeLoaded = experienceModeState is ExperienceModeLoad.Loaded

    if (!experienceModeLoaded) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(NuvioTheme.colors.Background)
        )
        return
    }

    val isEssentialMode = loadedExperienceMode == ExperienceMode.ESSENTIAL

    val visibleCategories = remember(isPrimaryProfileActive, isEssentialMode) {
        visibleSettingsCategories(
            isPrimaryProfile = isPrimaryProfileActive,
            isEssentialMode = isEssentialMode,
            isDebugBuild = BuildConfig.IS_DEBUG_BUILD,
            reportsAvailable = IssueReports.available
        )
    }
    val pages = remember(visibleCategories, isEssentialMode) { reachableSettingsPages(visibleCategories, isEssentialMode, IssueReports.available) }
    val visibleSections = visibleCategories.map { category ->
        settingsSectionSpec(category).copy(title = stringResource(category.menuTitle(isEssentialMode)))
    }
    // The page that opens Quality rules and Formats.
    val rulesHome = if (isEssentialMode) SettingsCategory.PLAYBACK else SettingsCategory.SOURCE_CHOICE

    val isRtl = isRtlLayout()
    val isHorizonStyle = NuvioTheme.settingsUiStyle == SettingsUiStyle.HORIZON
    var selectedCategory by rememberSaveable {
        mutableStateOf(
            pages.firstOrNull { it.name == startPage }
                ?: visibleSections.firstOrNull { it.category != SettingsCategory.SEARCH }?.category ?: SettingsCategory.APPEARANCE
        )
    }
    val settingsJump = remember { SettingsJumpState() }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchReturnKey by remember { mutableStateOf<Int?>(null) }
    var returnToSearch by remember { mutableStateOf(false) }
    val searchListState = rememberLazyListState()
    val railFocusRequesters = remember(visibleSections) {
        visibleSections.associate { it.category to FocusRequester() }
    }
    val contentFocusRequesters = remember {
        SettingsCategory.entries.associateWith { FocusRequester() }
    }
    val railContainerFocusRequester = remember { FocusRequester() }
    val integrationHubFocusRequester = remember { FocusRequester() }
    val integrationDebridFocusRequester = remember { FocusRequester() }
    val integrationUsenetFocusRequester = remember { FocusRequester() }
    val integrationTmdbFocusRequester = remember { FocusRequester() }
    val integrationMdbListFocusRequester = remember { FocusRequester() }
    val integrationAnimeSkipFocusRequester = remember { FocusRequester() }
    var integrationSection by rememberSaveable { mutableStateOf(IntegrationSettingsSection.Hub) }
    var qualityRulesTrip by remember { mutableStateOf(QualityRulesTrip.None) }
    // The same trip opens Stream choice's Formats page instead of Advanced rules when this is set.
    var formatsPage by remember { mutableStateOf(false) }
    var integrationHubReturnSection by remember { mutableStateOf(IntegrationSettingsSection.Hub) }
    fun entryOf(category: SettingsCategory) = category.menuEntry(integrationSection, isEssentialMode)
    // The page last opened from a row, so its entry's page can put the highlight back on that row.
    var openedPage by remember { mutableStateOf<OpenedPage?>(null) }
    var leftBy by rememberSaveable { mutableStateOf<LeavingRow?>(null) }
    var pendingContentFocusCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    var pendingContentFocusRequestId by remember { mutableLongStateOf(0L) }
    // A page opened from inside the pane replaces the row that had focus, and the rail then takes focus
    // on its own. Until the user presses a key, that is not a move to the rail.
    var paneHandover by remember { mutableStateOf(false) }
    var paneCategory by remember { mutableStateOf(selectedCategory) }
    // The page being built out of sight, and the turn of the one that is shown.
    var nextPane by remember { mutableStateOf<Pair<SettingsCategory, SettingsPageTurn>?>(null) }
    var paneTurn by remember { mutableStateOf<SettingsPageTurn?>(null) }
    val showPane: (SettingsCategory) -> Unit = { category ->
        val ready = nextPane?.takeIf { it.first == category }?.second
        if (paneCategory != category) paneTurn = ready
        paneTurn?.finish()
        nextPane = null
        paneCategory = category
    }
    var keyDownCount by remember { mutableIntStateOf(0) }
    var handoverKeyCount by remember { mutableIntStateOf(-1) }
    // Saveable so it survives a trip out to one of the screens a category opens. The pane bounces
    // focus back to the rail whenever it gains focus while this is false, so a plain remember made
    // every return from those screens land on the rail rather than where the user had been.
    var allowDetailAutofocus by rememberSaveable { mutableStateOf(false) }
    var detailHasFocus by remember { mutableStateOf(false) }
    // Back from trying an Atmosphere theme on Home: its row takes the focus itself, wherever the menu's
    // own restore would have put it.
    val atmosphereViewModel: AtmosphereSettingsViewModel = hiltViewModel()
    val heldRowReturning by atmosphereViewModel.heldRowReturning.collectAsStateWithLifecycle()
    var atmosphereTrip by remember {
        mutableStateOf(if (atmospherePageWanted(atmosphereViewModel.triedThemeWaiting)) AtmosphereTrip.Out else AtmosphereTrip.None)
    }
    // Keep the last rail item across sidebar/child-screen trips. Focus also selects its
    // inline pane, while explicit entry into that pane remains a separate action.
    var railFocusCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val railFocusCategory = railFocusCategoryName
        ?.let { name -> SettingsCategory.entries.firstOrNull { it.name == name } }
        // The name surviving is not enough. Which categories the rail shows depends on the profile
        // and on essential mode, so the one that was left can be gone by the time it is returned
        // to. Restoring to it would spend the whole retry window on an item that is not there.
        ?.takeIf { category -> visibleSections.any { it.category == category } }
        ?: entryOf(selectedCategory)
    val railListState = rememberLazyListState()
    val railScope = rememberCoroutineScope()

    // The rail is a lazy list, so an item that has scrolled out of view has no attached requester
    // and cannot take focus. Bring it back into view first, then ask, retrying while it composes.
    // Without this, restoring to a scrolled out item silently failed and focus was left to the
    // geometric search, which is how coming back from the sidebar landed on the wrong item.
    var railHadFocus by remember { mutableStateOf(false) }
    var railFocusJob by remember { mutableStateOf<Job?>(null) }
    // The attempt whose fallback handed focus to the rail container, or 0. The container gaining
    // focus is what triggers a restoration, so without this the fallback asks for the same
    // unavailable item again instead of ending the attempt. Numbered rather than a flag so a
    // newer attempt cannot inherit an older one's mark.
    var railFallbackAttempt by remember { mutableLongStateOf(NO_RAIL_FALLBACK) }
    // The category an attempt is currently working towards, so that item can end the attempt when
    // it takes focus by any route. Only that item: cancelling on any other is how an earlier
    // version let the rail's own choice of child kill a restoration and drift away from the user.
    var railRestoringCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    // Identifies an attempt. Cancellation is cooperative, so a stopped attempt can still run as
    // far as its next suspension point, and without this its cleanup would clear state belonging
    // to the attempt that replaced it.
    var railFocusAttempt by remember { mutableLongStateOf(0L) }
    val focusRailCategory: (SettingsCategory) -> Unit = { category ->
        railFocusJob?.cancel()
        railFocusJob = null
        // Cleared here, not only by the attempt that set it. A cancelled attempt is forbidden from
        // clearing it once the number has moved on, and an attempt that lands straight away never
        // sets one, so without this a target could outlive every attempt behind it.
        railRestoringCategory = null
        railFocusAttempt += 1L
        val attempt = railFocusAttempt
        // Try straight away first, without a coroutine: a suspension point before the request
        // leaves a gap for the rail to settle on a child of its own, and that child then records
        // itself as the item to come back to.
        //
        // The rail's own focusRestorer covers the ordinary case, where the item being returned to
        // is still composed and is the one the rail last had focus on. This is for what it cannot
        // do: a target that is off screen and so has no node to restore to, and a target that is
        // not the child the rail last held, such as the category a Back press names. Only those
        // reach the scroll and retry below.
        val landed = railFocusRequesters[category]
            ?.let { runCatching { it.requestFocus() }.getOrDefault(false) } ?: false
        if (!landed) {
            // Set before launching, so the attempt advertises its target from the start.
            railRestoringCategory = category
            railFocusJob = railScope.launch {
                try {
                    val index = visibleSections.indexOfFirst { it.category == category }
                    // Only when it is not on screen at all. An item that is even partly on screen
                    // can usually take focus as it is, and scrollToItem would drag it to the start
                    // of the viewport and move the whole rail under the user for nothing.
                    // Visibility is not the same as having an attached requester, which is what
                    // the retry below is for.
                    if (index >= 0 && !railListState.isItemVisible(index)) {
                        runCatching { railListState.scrollToItem(index) }
                    }
                    val deadline =
                        System.nanoTime() + SETTINGS_RAIL_FOCUS_RETRY_WINDOW_MS * 1_000_000L
                    var focused = false
                    while (!focused && attempt == railFocusAttempt && System.nanoTime() < deadline) {
                        focused = railFocusRequesters[category]
                            ?.let { runCatching { it.requestFocus() }.getOrDefault(false) } ?: false
                        if (!focused) withFrameNanos { }
                    }
                    // Only when the rail does not already hold focus. If it does, focus is
                    // somewhere sensible in it already, and asking the container again would
                    // neither move anything nor produce the transition that clears the mark.
                    if (!focused && !railHadFocus && attempt == railFocusAttempt) {
                        val handedOver = runCatching {
                            railContainerFocusRequester.requestFocus()
                        }.getOrDefault(false)
                        if (handedOver) railFallbackAttempt = attempt
                    }
                } finally {
                    // Also on cancellation, so a stopped attempt does not leave its target or its
                    // job behind, and only if this is still the current attempt.
                    if (attempt == railFocusAttempt) {
                        railRestoringCategory = null
                        railFocusJob = null
                    }
                }
            }
        }
    }

    // Back inside the options pane returns to the category rail before it leaves settings, the
    // way back inside a row returns to the start of that row. Anything the pane declares itself,
    // such as the integrations sub sections, composes later and so is asked first.
    BackHandler(enabled = detailHasFocus) {
        // Cleared up front rather than after the request. The rail reports its own focus a frame
        // later, and until it does a second quick press would be consumed here again instead of
        // leaving settings. The result of the request is deliberately not read: either way this
        // press was the step back, and with the flag already cleared the next one carries on out.
        detailHasFocus = false
        focusRailCategory(railFocusCategory)
    }

    val focusManager = LocalFocusManager.current

    LaunchedEffect(visibleSections) {
        if (selectedCategory !in pages && selectedCategory != SettingsCategory.EXPERIENCE) {
            selectedCategory = visibleSections.firstOrNull { it.category != SettingsCategory.SEARCH }?.category
                ?: SettingsCategory.APPEARANCE
        }
    }

    LaunchedEffect(Unit) {
        // Categories such as plugins and addons open a destination of their own, so Settings leaves
        // composition and comes back with nothing asking for the options pane: the rail is simply
        // the first thing able to take focus. Landing there loses the user's place for a trip they
        // did not take through the rail. The saved flag says the pane was where they were, so aim
        // for it and leave the rail to the case where it really was the last thing focused.
        if (heldRowReturning) {
            allowDetailAutofocus = true
            railFocusCategoryName = SettingsCategory.APPEARANCE.name
            selectedCategory = SettingsCategory.APPEARANCE
        } else if (allowDetailAutofocus) {
            pendingContentFocusCategory = selectedCategory
            pendingContentFocusRequestId += 1L
        } else {
            runCatching { railContainerFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(pendingContentFocusRequestId) {
        // A hand-over that a menu move or a key press ended leaves nothing behind for the next request.
        if (pendingContentFocusCategory == null || keyDownCount != handoverKeyCount) paneHandover = false
        val category = pendingContentFocusCategory ?: return@LaunchedEffect
        // A search result: the row takes focus itself once its page has built it. Only a row that never
        // came falls through to the page's usual first row.
        if (settingsJump.target?.entry?.page(isEssentialMode) == category) {
            snapshotFlow { settingsJump.target }.first { it == null }
            if (settingsJump.landedTitle != null) {
                pendingContentFocusCategory = null
                paneHandover = false
                return@LaunchedEffect
            }
        }
        val focusDelay = settingsPaneFocusDelayMs(paneHandover)
        if (focusDelay > 0) {
            delay(focusDelay)
        } else if (paneCategory != category) {
            withTimeoutOrNull(SETTINGS_DETAIL_FOCUS_DELAY_MS) {
                snapshotFlow { paneCategory }.first { it == category }
            }
        }
        // Asked once per frame until the pane takes focus or the window closes, rather than
        // betting on one fixed delay. The pane is not always laid out when the delay expires,
        // and the fallback below moves by direction, which lands wherever is nearest the rail
        // row the user came from, usually the middle of the options.
        var requested = false
        // A page opened from inside the pane is built on arrival, which a busy box does not finish
        // inside the usual window; moving by direction from nothing then lands on the rail.
        val window = if (paneHandover || leftBy != null) PANE_HANDOVER_FOCUS_WINDOW_MS else SETTINGS_DETAIL_FOCUS_RETRY_WINDOW_MS
        val deadline = System.nanoTime() + window * 1_000_000L
        while (!requested && System.nanoTime() < deadline) {
            val requester = if (category == SettingsCategory.INTEGRATION) {
                when (integrationSection) {
                    IntegrationSettingsSection.Hub -> when (integrationHubReturnSection) {
                        IntegrationSettingsSection.Hub -> contentFocusRequesters[category]
                        IntegrationSettingsSection.Debrid -> integrationDebridFocusRequester
                        IntegrationSettingsSection.Usenet -> integrationUsenetFocusRequester
                        IntegrationSettingsSection.Tmdb -> integrationTmdbFocusRequester
                        IntegrationSettingsSection.MdbList -> integrationMdbListFocusRequester
                        IntegrationSettingsSection.AnimeSkip -> integrationAnimeSkipFocusRequester
                    }
                    IntegrationSettingsSection.Debrid -> integrationDebridFocusRequester
                    IntegrationSettingsSection.Usenet -> integrationUsenetFocusRequester
                    IntegrationSettingsSection.Tmdb -> integrationTmdbFocusRequester
                    IntegrationSettingsSection.MdbList -> integrationMdbListFocusRequester
                    IntegrationSettingsSection.AnimeSkip -> integrationAnimeSkipFocusRequester
                }
            } else {
                contentFocusRequesters[category]
            }
            requested = requester
                ?.let { runCatching { it.requestFocus() }.getOrDefault(false) } ?: false
            if (!requested) withFrameNanos { }
        }
        if (!requested) {
            focusManager.moveFocus(
                when {
                    isHorizonStyle -> FocusDirection.Down
                    isRtl -> FocusDirection.Left
                    else -> FocusDirection.Right
                }
            )
        }
        pendingContentFocusCategory = null
        paneHandover = false
    }

    val handFocusToPane: (SettingsCategory) -> Unit = { category ->
        allowDetailAutofocus = true
        paneHandover = true
        handoverKeyCount = keyDownCount
        pendingContentFocusCategory = category
        pendingContentFocusRequestId += 1L
    }

    // Quality rules opens as a page of Playback, so the menu stays on Playback. The row that opens it goes
    // away with the Playback options, so focus is carried over the same way a rail click does.
    val moveQualityRulesTrip: (QualityRulesTrip) -> Unit = { trip ->
        qualityRulesTrip = trip
        railFocusCategoryName = entryOf(rulesHome).name
        selectedCategory = rulesHome
        handFocusToPane(rulesHome)
    }
    val openQualityRules: () -> Unit = {
        formatsPage = false
        moveQualityRulesTrip(QualityRulesTrip.Out)
    }
    val openFormats: () -> Unit = {
        formatsPage = true
        moveQualityRulesTrip(QualityRulesTrip.Out)
    }
    val closeQualityRules: () -> Unit = { moveQualityRulesTrip(QualityRulesTrip.Back) }

    // Atmosphere's page opens from Appearance's row the same way, and Back lands on that row again.
    val moveAtmosphereTrip: (AtmosphereTrip) -> Unit = { trip ->
        atmosphereTrip = trip
        railFocusCategoryName = SettingsCategory.APPEARANCE.name
        selectedCategory = SettingsCategory.APPEARANCE
        handFocusToPane(SettingsCategory.APPEARANCE)
    }
    val openAtmosphere: () -> Unit = { moveAtmosphereTrip(AtmosphereTrip.Out) }
    val closeAtmosphere: () -> Unit = { moveAtmosphereTrip(AtmosphereTrip.Back) }

    val openPage: (OpenedPage) -> Unit = { page ->
        openedPage = page
        leftBy = null
        if (page.section != null) {
            integrationHubReturnSection = page.section
            integrationSection = page.section
        }
        qualityRulesTrip = QualityRulesTrip.None
        railFocusCategoryName = page.category.menuEntry(page.section, isEssentialMode).name
        selectedCategory = page.category
        handFocusToPane(page.category)
    }
    val closePage: () -> Unit = {
        val entry = entryOf(selectedCategory)
        openedPage = OpenedPage(selectedCategory, integrationSection.takeIf { selectedCategory == SettingsCategory.INTEGRATION })
        qualityRulesTrip = QualityRulesTrip.None
        railFocusCategoryName = entry.name
        selectedCategory = entry
        handFocusToPane(entry)
    }
    val onIntegrationSectionBack: () -> Unit = {
        if (isEssentialMode) {
            integrationSection = IntegrationSettingsSection.Hub
            handFocusToPane(SettingsCategory.INTEGRATION)
        } else {
            closePage()
        }
    }
    val onSelectIntegrationSection: (IntegrationSettingsSection) -> Unit = { section ->
        if (section != IntegrationSettingsSection.Hub) integrationHubReturnSection = section
        integrationSection = section
        handFocusToPane(SettingsCategory.INTEGRATION)
    }
    // Into the Quality rules page from the menu, focus goes to its first row rather than the row
    // level with the menu entry.
    val enterQualityRulesFromRail: () -> Boolean = {
        if (qualityRulesTrip == QualityRulesTrip.Out && selectedCategory == rulesHome) {
            handFocusToPane(rulesHome)
            true
        } else if (atmosphereTrip == AtmosphereTrip.Out && selectedCategory == SettingsCategory.APPEARANCE) {
            handFocusToPane(SettingsCategory.APPEARANCE)
            true
        } else {
            false
        }
    }
    // Right from the menu goes to the page's first row, as a click on the menu entry does, rather than the
    // row level with the menu entry. A page with nothing to take it falls back to moving by direction.
    val enterPaneFromRail: () -> Boolean = {
        allowDetailAutofocus = true
        paneHandover = false
        pendingContentFocusCategory = selectedCategory
        pendingContentFocusRequestId += 1L
        true
    }
    val resources = androidx.compose.ui.platform.LocalResources.current
    val openSearchResult: (SettingsSearchEntry, String, Int) -> Unit = { entry, title, key ->
        searchReturnKey = key
        returnToSearch = true
        qualityRulesTrip = if (entry.qualityRules) QualityRulesTrip.Out else QualityRulesTrip.None
        formatsPage = false
        atmosphereTrip = if (entry.atmosphere) AtmosphereTrip.Out else AtmosphereTrip.None
        if (entry.category == SettingsCategory.INTEGRATION) {
            integrationSection = entry.pageSection(isEssentialMode) ?: IntegrationSettingsSection.Hub
            integrationHubReturnSection = entry.pageSection(isEssentialMode) ?: IntegrationSettingsSection.Hub
        }
        val page = entry.page(isEssentialMode)
        leftBy = null
        railFocusCategoryName = page.menuEntry(entry.pageSection(isEssentialMode), isEssentialMode).name
        selectedCategory = page
        val row = entry.rowTitle(isEssentialMode)
        settingsJump.start(entry, if (row == entry.title) title else resources.getString(row))
        handFocusToPane(page)
    }
    BackHandler(enabled = returnToSearch && detailHasFocus) {
        returnToSearch = false
        qualityRulesTrip = QualityRulesTrip.None
        atmosphereTrip = AtmosphereTrip.None
        integrationSection = IntegrationSettingsSection.Hub
        integrationHubReturnSection = IntegrationSettingsSection.Hub
        railFocusCategoryName = SettingsCategory.SEARCH.name
        selectedCategory = SettingsCategory.SEARCH
        handFocusToPane(SettingsCategory.SEARCH)
    }
    var jumpUnavailableVisible by remember { mutableStateOf(false) }
    LaunchedEffect(settingsJump.target?.id) {
        val target = settingsJump.target ?: return@LaunchedEffect
        val switch = target.entry.shownBy()
        if (switch == null) {
            delay(SETTINGS_JUMP_TIMEOUT_MS)
        } else {
            withTimeoutOrNull(SETTINGS_JUMP_TIMEOUT_MS) {
                snapshotFlow { settingsJump.walkedThrough }.first { it == target.id }
                delay(SETTINGS_JUMP_LATE_ROW_MS)
            }
        }
        if (settingsJump.target?.id == target.id) {
            if (switch == null) settingsJump.giveUp() else settingsJump.start(switch, resources.getString(switch.rowTitle(isEssentialMode)))
            jumpUnavailableVisible = true
        }
    }
    LaunchedEffect(jumpUnavailableVisible) {
        if (jumpUnavailableVisible) {
            delay(SETTINGS_JUMP_NOTICE_MS)
            jumpUnavailableVisible = false
        }
    }
    LaunchedEffect(settingsJump.landedTitle) {
        if (settingsJump.landedTitle == null) return@LaunchedEffect
        delay(SETTINGS_JUMP_GLOW_MS)
        settingsJump.clearLanded()
    }
    val searchViewModel: SettingsSearchViewModel = hiltViewModel()
    val simklConnected by searchViewModel.simklConnected.collectAsStateWithLifecycle()
    val customStyle by searchViewModel.customStyle.collectAsStateWithLifecycle()
    val searchPane: @Composable (FocusRequester?) -> Unit = { focusRequester ->
        SettingsSearchContent(
            query = searchQuery,
            onQueryChange = {
                searchQuery = it
                searchReturnKey = null
            },
            visibleCategories = pages,
            isEssentialMode = isEssentialMode,
            simklConnected = simklConnected,
            customStyle = customStyle,
            listState = searchListState,
            returnKey = searchReturnKey,
            initialFocusRequester = focusRequester,
            onOpen = openSearchResult
        )
    }
    LaunchedEffect(selectedCategory, integrationSection) {
        delay(SETTINGS_TRAIL_SETTLE_MS)
        val section = integrationSection.takeIf { selectedCategory == SettingsCategory.INTEGRATION }
        com.nuvio.tv.data.repository.ArcBreadcrumbs.note(settingsTrail(selectedCategory, section))
    }

    val lastMove = remember { longArrayOf(0L) }
    LaunchedEffect(selectedCategory, allowDetailAutofocus, pendingContentFocusRequestId) {
        val moved = android.os.SystemClock.uptimeMillis()
        val sinceLastMove = moved - lastMove[0]
        lastMove[0] = moved
        val movingAlongMenu = !isHorizonStyle && railHadFocus && !allowDetailAutofocus && pendingContentFocusCategory == null
        val wait = settingsPaneSettleMs(shown = paneCategory, target = selectedCategory, movingAlongMenu = movingAlongMenu, sinceLastMove = sinceLastMove)
        if (wait > 0) {
            if (nextPane?.first != selectedCategory) nextPane = null
            delay(wait)
            val turn = SettingsPageTurn()
            nextPane = selectedCategory to turn
            snapshotFlow { turn.showable }.first { it }
            paneTurn = turn
            paneCategory = selectedCategory
            nextPane = null
        } else if (movingAlongMenu && paneCategory == selectedCategory) {
            nextPane = null
        } else {
            showPane(selectedCategory)
        }
    }
    // Into the options before they have caught up with the menu: show them now and focus their first row,
    // rather than moving into the options of the category passed on the way.
    val enterPendingPane: () -> Boolean = {
        if (paneCategory != selectedCategory) {
            showPane(selectedCategory)
            handFocusToPane(selectedCategory)
            true
        } else {
            false
        }
    }

    val glassStill = remember { androidx.compose.runtime.mutableStateOf<com.nuvio.tv.ui.v2.components.BackdropStill?>(null) }
    CompositionLocalProvider(LocalSettingsJump provides settingsJump,
        com.nuvio.tv.ui.v2.components.LocalStillBackdrop provides glassStill) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            // In Arc the page background below covers the whole screen with an opaque base, so this fill is never seen.
            .then(if (com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null &&
                com.nuvio.tv.ui.v2.appearance.PageScrimBake.on()) Modifier else Modifier.background(NuvioTheme.colors.Background))
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) keyDownCount += 1
                false
            }
    ) {
        com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current?.let { appearance ->
            com.nuvio.tv.ui.v2.appearance.V2Atmosphere(
                rich = v2SettingsCards(appearance.visualStyle),
                background = appearance.settingsBackground,
                stillForGlass = glassStill)
        }
        SettingsWorkspaceSurface(
            modifier = Modifier
                .sidebarPageContent()
                .fillMaxSize()
            .padding(
                start = if (isV2Settings()) 16.dp else NuvioTheme.spacing.xxl,
                end = NuvioTheme.spacing.xxl,
                top = when {
                    com.nuvio.tv.ui.v2.navigation.LocalV2TopChrome.current -> 16.dp
                    showBuiltInHeader -> NuvioTheme.spacing.xl
                    // Arc's menu is a column at the side: nothing floats above the page, so it begins where the other pages do.
                    isV2Settings() -> NuvioTheme.spacing.screen.overscanVertical
                    else -> 68.dp
                },
                bottom = NuvioTheme.spacing.xl
            )
        ) {

            val onSectionFocused: (SettingsSectionSpec) -> Unit = { section ->
                val restoringTo = railRestoringCategory
                // Ignore temporary lazy-list focus while restoring an off-screen category.
                val handingOver = paneHandover && pendingContentFocusCategory != null &&
                    keyDownCount == handoverKeyCount
                if (!handingOver && (restoringTo == null || restoringTo == section.category)) {
                    railRestoringCategory = null
                    returnToSearch = false
                    settingsJump.giveUp()
                    // Sitting on Playback in the menu keeps the Quality rules page, as a sub-page of
                    // Integrations stays while its row is focused; Right goes back into it.
                    if (section.category != rulesHome) qualityRulesTrip = QualityRulesTrip.None
                    if (section.category != SettingsCategory.APPEARANCE) atmosphereTrip = AtmosphereTrip.None
                    railFocusCategoryName = section.category.name
                    openedPage = null
                    leftBy = null
                    allowDetailAutofocus = false
                    // A previous click must not pull focus into a pane after the user moves on.
                    if (pendingContentFocusCategory != null) {
                        pendingContentFocusCategory = null
                        pendingContentFocusRequestId += 1L
                    }
                    if (section.destination == SettingsSectionDestination.Inline &&
                        selectedCategory != section.category) {
                        if (section.category == SettingsCategory.INTEGRATION) {
                            integrationSection = IntegrationSettingsSection.Hub
                            integrationHubReturnSection = IntegrationSettingsSection.Hub
                        }
                        selectedCategory = section.category
                    }
                }
            }

            val onSectionClick: (SettingsSectionSpec) -> Unit = { section ->
                qualityRulesTrip = QualityRulesTrip.None
                atmosphereTrip = AtmosphereTrip.None
                if (section.destination == SettingsSectionDestination.External) {
                    // These have no options of their own to come back to: the rail row is the
                    // whole category, and it is the rail the user is leaving from. Without this
                    // the flag keeps whatever an earlier visit to the pane left in it, and the
                    // return aims at the options of a category that was never opened.
                    allowDetailAutofocus = false
                    when (section.category) {
                        SettingsCategory.ACCOUNT -> onNavigateToAuthQrSignIn()
                        else -> Unit
                    }
                } else {
                    if (section.category == SettingsCategory.INTEGRATION) {
                        integrationSection = IntegrationSettingsSection.Hub
                        integrationHubReturnSection = IntegrationSettingsSection.Hub
                    }
                    allowDetailAutofocus = true
                    selectedCategory = section.category
                    pendingContentFocusCategory = section.category
                    pendingContentFocusRequestId += 1L
                }
            }

            if (isHorizonStyle) {
                var topBarCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
                var focusedTabBounds by remember { mutableStateOf<Rect?>(null) }
                val density = LocalDensity.current

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { topBarCoordinates = it }
                    ) {
                        focusedTabBounds?.let { bounds ->
                            SettingsHorizonFocusPill(
                                bounds = bounds,
                                focused = railHadFocus,
                                modifier = Modifier.align(AbsoluteAlignment.TopLeft)
                            )
                        }
                        LazyRow(
                            state = railListState,
                            modifier = Modifier
                                .focusRequester(railContainerFocusRequester)
                                // Lets the rail resolve its own focus enter to the item that was on it when
                                // it last lost focus. Without this the enter is resolved by stepping on from
                                // whatever holds focus, which lands an item further along and drags the rail
                                // with it. It agrees with focusRailCategory rather than competing with it:
                                // both name the item the rail was left on. It cannot restore an item that is
                                // no longer composed, which is what the retry there is for.
                                .focusRestorer()
                                .fillMaxWidth()
                                .onFocusChanged { state ->
                                    val justGainedFocus = !railHadFocus && state.hasFocus
                                    railHadFocus = state.hasFocus
                                    if (justGainedFocus) {
                                        if (railFallbackAttempt == railFocusAttempt) {
                                            railFallbackAttempt = NO_RAIL_FALLBACK
                                        } else {
                                            focusRailCategory(railFocusCategory)
                                        }
                                    }
                                }
                                .onPreviewKeyEvent { event ->
                                    // The user moving is the one signal that is unambiguously
                                    // theirs, unlike a focus change, which the rail also produces
                                    // on its own. Stop a restoration still retrying.
                                    if (event.type == KeyEventType.KeyDown && event.key.isDirection()) {
                                        // Retired by number as well as cancelled. The loops check the
                                        // attempt number rather than isActive, so bumping it is what
                                        // actually stops them; the cancel is just the quicker of the
                                        // two.
                                        railFocusAttempt += 1L
                                        railFocusJob?.cancel()
                                        railFocusJob = null
                                        railRestoringCategory = null
                                    }
                                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                                        allowDetailAutofocus = true
                                        enterQualityRulesFromRail()
                                    } else {
                                        false
                                    }
                                },
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm, Alignment.CenterHorizontally),
                            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.xs)
                        ) {
                            itemsIndexed(
                                items = visibleSections,
                                key = { _, section -> section.category }
                            ) { index, section ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (visibleCategories.startsNewGroup(index)) {
                                        SettingsTopBarDivider()
                                    }
                                    SettingsTopBarTab(
                                        title = section.title,
                                        icon = section.icon,
                                        rawIconRes = section.rawIconRes,
                                        isSelected = entryOf(selectedCategory) == section.category,
                                        focusRequester = railFocusRequesters[section.category],
                                        onClick = { onSectionClick(section) },
                                        onFocused = { onSectionFocused(section) },
                                        onFocusedTabPositioned = { tabCoordinates ->
                                            topBarCoordinates?.let { container ->
                                                focusedTabBounds = container.localBoundingBoxOf(tabCoordinates, clipBounds = false)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        SettingsHorizontalScrollIndicators(state = railListState)
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .onFocusChanged { state ->
                                detailHasFocus = state.hasFocus
                                if (state.hasFocus && heldRowReturning) allowDetailAutofocus = true
                                if (optionsFocusGoesToMenu(state.hasFocus, allowDetailAutofocus, heldRowReturning)) {
                                    focusRailCategory(railFocusCategory)
                                }
                            }
                    ) {
                        AnimatedContent(
                            targetState = selectedCategory,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxHeight()
                                .widthIn(max = 880.dp)
                                .fillMaxWidth(),
                            transitionSpec = {
                                val order = visibleSections.map { it.category }
                                val forward = slidesForward(initialState, targetState, order, ::entryOf)
                                val toStart = forward != isRtl
                                (slideInHorizontally(
                                    animationSpec = tween(SETTINGS_DETAIL_ANIM_IN_DURATION_MS, easing = FastOutSlowInEasing)
                                ) { fullWidth -> if (toStart) fullWidth / 4 else -fullWidth / 4 } +
                                    fadeIn(tween(SETTINGS_DETAIL_ANIM_IN_DURATION_MS)))
                                    .togetherWith(
                                        slideOutHorizontally(
                                            animationSpec = tween(SETTINGS_DETAIL_ANIM_OUT_DURATION_MS, easing = FastOutSlowInEasing)
                                        ) { fullWidth -> if (toStart) -fullWidth / 4 else fullWidth / 4 } +
                                            fadeOut(tween(SETTINGS_DETAIL_ANIM_OUT_DURATION_MS))
                                    )
                            },
                            label = "settingsDetailTransition"
                        ) { animatedCategory ->
                            SettingsDetailPane(
                                selectedCategory = animatedCategory,
                                isCurrent = animatedCategory == selectedCategory,
                                isEssentialMode = isEssentialMode,
                                isAddonManagementReadOnly = isAddonManagementReadOnly,
                                allowDetailAutofocus = allowDetailAutofocus,
                                contentFocusRequesters = contentFocusRequesters,
                                experienceModeViewModel = experienceModeViewModel,
                                integrationSection = integrationSection,
                                onSelectIntegrationSection = onSelectIntegrationSection,
                                onIntegrationSectionBack = onIntegrationSectionBack,
                                qualityRulesTrip = qualityRulesTrip,
                                onOpenConnectedServices = openQualityRules,
                                onCloseQualityRules = closeQualityRules,
                                formatsPage = formatsPage,
                                onOpenFormats = openFormats,
                                onFormatsPageSwap = { handFocusToPane(rulesHome) },
                                atmosphereTrip = atmosphereTrip,
                                detailHasFocus = detailHasFocus,
                                onOpenAtmosphere = openAtmosphere,
                                onCloseAtmosphere = closeAtmosphere,
                                integrationHubReturnSection = integrationHubReturnSection,
                                integrationHubFocusRequester = integrationHubFocusRequester,
                                integrationDebridFocusRequester = integrationDebridFocusRequester,
                                integrationUsenetFocusRequester = integrationUsenetFocusRequester,
                                integrationTmdbFocusRequester = integrationTmdbFocusRequester,
                                integrationMdbListFocusRequester = integrationMdbListFocusRequester,
                                integrationAnimeSkipFocusRequester = integrationAnimeSkipFocusRequester,
                                onNavigateToManageProfiles = onNavigateToManageProfiles,
                                onNavigateToAddons = onNavigateToAddons,
                                onNavigateToPlugins = onNavigateToPlugins,
                                onNavigateToScoutTaste = onNavigateToScoutTaste,
                                onNavigateToScoutRoute = onNavigateToScoutRoute,
                                onNavigateToWatchParty = onNavigateToWatchParty,
                                onNavigateToCatalogOrder = onNavigateToCatalogOrder,
                                onNavigateToCollections = onNavigateToCollections,
                                onNavigateToAuthQrSignIn = onNavigateToAuthQrSignIn,
                                onNavigateToSupportersContributors = onNavigateToSupportersContributors,
                                onNavigateToLicensesAttributions = onNavigateToLicensesAttributions,
                                returnToSearch = returnToSearch,
                                searchPane = searchPane,
                                onOpenPage = openPage,
                                onClosePage = closePage,
                                openedPage = openedPage,
                                leftBy = leftBy,
                                onLeave = { leftBy = it }
                            )
                        }
                    }
                }
            } else {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
            ) {
                Box(
                    modifier = Modifier
                        .width(244.dp)
                        .fillMaxHeight()
                        .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.obsidianRail(NuvioTheme.spacing.lg) })
                ) {
                    LazyColumn(
                        state = railListState,
                        modifier = Modifier
                            .focusRequester(railContainerFocusRequester)
                            // Lets the rail resolve its own focus enter to the item that was on it when
                            // it last lost focus. Without this the enter is resolved by stepping on from
                            // whatever holds focus, which lands an item further along and drags the rail
                            // with it. It agrees with focusRailCategory rather than competing with it:
                            // both name the item the rail was left on. It cannot restore an item that is
                            // no longer composed, which is what the retry there is for.
                            .focusRestorer()
                            .fillMaxSize()
                            .onFocusChanged { state ->
                                val justGainedFocus = !railHadFocus && state.hasFocus
                                railHadFocus = state.hasFocus
                                if (justGainedFocus) {
                                    if (railFallbackAttempt == railFocusAttempt) {
                                        railFallbackAttempt = NO_RAIL_FALLBACK
                                    } else {
                                        focusRailCategory(railFocusCategory)
                                    }
                                }
                            }
                            .onPreviewKeyEvent { event ->
                                // The user moving is the one signal that is unambiguously theirs,
                                // unlike a focus change, which the rail also produces on its own.
                                // Stop a restoration still retrying.
                                if (event.type == KeyEventType.KeyDown && event.key.isDirection()) {
                                    // Retired by number as well as cancelled. The loops check the
                                    // attempt number rather than isActive, so bumping it is what
                                    // actually stops them; the cancel is just the quicker of the
                                    // two.
                                    railFocusAttempt += 1L
                                    railFocusJob?.cancel()
                                    railFocusJob = null
                                    railRestoringCategory = null
                                }
                                val sideways = event.key == Key.DirectionRight || event.key == Key.DirectionLeft
                                val entry = if (event.type == KeyEventType.KeyDown && sideways) {
                                    railSideEntry(
                                        pressedRight = event.key == Key.DirectionRight,
                                        isRtl = isRtl,
                                        paneBehind = paneCategory != selectedCategory,
                                        qualityRulesOpen = qualityRulesTrip == QualityRulesTrip.Out,
                                        opensOwnScreen = visibleSections.firstOrNull { it.category == railFocusCategory }
                                            ?.destination == SettingsSectionDestination.External
                                    )
                                } else {
                                    RailEntry.NONE
                                }
                                if (entry != RailEntry.NONE && entry != RailEntry.STAY) allowDetailAutofocus = true
                                when (entry) {
                                    RailEntry.NONE -> false
                                    RailEntry.STAY -> true
                                    RailEntry.PENDING_PANE -> enterPendingPane()
                                    RailEntry.QUALITY_RULES -> enterQualityRulesFromRail()
                                    RailEntry.FIRST_ROW -> enterPaneFromRail()
                                }
                            },
                        verticalArrangement = if (com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null)
                            Arrangement.spacedBy(2.dp, Alignment.Top)
                        else Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
                    ) {
                        itemsIndexed(
                            items = visibleSections,
                            key = { _, section -> section.category }
                        ) { index, section ->
                            Column {
                                if (visibleCategories.startsNewGroup(index)) {
                                    SettingsRailDivider()
                                }
                                SettingsRailButton(
                                    onFocused = { onSectionFocused(section) },
                                    title = section.title,
                                    icon = section.icon,
                                    rawIconRes = section.rawIconRes,
                                    isSelected = entryOf(selectedCategory) == section.category,
                                    focusRequester = railFocusRequesters[section.category],
                                    onClick = { onSectionClick(section) }
                                )
                            }
                        }
                    }
                    SettingsVerticalScrollIndicators(state = railListState)
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .onKeyEvent { event ->
                            val toRailKey = if (isRtl) Key.DirectionRight else Key.DirectionLeft
                            if (event.type == KeyEventType.KeyDown && event.key == toRailKey) {
                                val movedLeft = focusManager.moveFocus(if (isRtl) FocusDirection.Right else FocusDirection.Left)
                                if (!movedLeft) {
                                    allowDetailAutofocus = false
                                    focusRailCategory(railFocusCategory)
                                }
                                true
                            } else {
                                false
                            }
                        }
                        .onFocusChanged { state ->
                            detailHasFocus = state.hasFocus
                            if (state.hasFocus && heldRowReturning) allowDetailAutofocus = true
                            if (optionsFocusGoesToMenu(state.hasFocus, allowDetailAutofocus, heldRowReturning)) {
                                focusRailCategory(railFocusCategory)
                            }
                        }
                ) {
                    listOfNotNull(paneCategory to paneTurn, nextPane).forEach { (category, turn) ->
                        key(category) {
                            if (turn != null) LaunchedEffect(turn) { turn.run() }
                            CompositionLocalProvider(LocalSettingsPageTurn provides turn) {
                                Box(Modifier.fillMaxSize().then(if (category == paneCategory) Modifier else Modifier.outOfSight())) {
                                    SettingsDetailPane(
                                        selectedCategory = category,
                                        isCurrent = category == selectedCategory,
                                        isEssentialMode = isEssentialMode,
                                        isAddonManagementReadOnly = isAddonManagementReadOnly,
                                        allowDetailAutofocus = allowDetailAutofocus,
                                        contentFocusRequesters = contentFocusRequesters,
                                        experienceModeViewModel = experienceModeViewModel,
                                        integrationSection = integrationSection,
                                        onSelectIntegrationSection = onSelectIntegrationSection,
                                        onIntegrationSectionBack = onIntegrationSectionBack,
                                        qualityRulesTrip = qualityRulesTrip,
                                        onOpenConnectedServices = openQualityRules,
                                        onCloseQualityRules = closeQualityRules,
                                        formatsPage = formatsPage,
                                        onOpenFormats = openFormats,
                                        onFormatsPageSwap = { handFocusToPane(rulesHome) },
                                        atmosphereTrip = atmosphereTrip,
                                        detailHasFocus = detailHasFocus,
                                        onOpenAtmosphere = openAtmosphere,
                                        onCloseAtmosphere = closeAtmosphere,
                                        integrationHubReturnSection = integrationHubReturnSection,
                                        integrationHubFocusRequester = integrationHubFocusRequester,
                                        integrationDebridFocusRequester = integrationDebridFocusRequester,
                                        integrationUsenetFocusRequester = integrationUsenetFocusRequester,
                                        integrationTmdbFocusRequester = integrationTmdbFocusRequester,
                                        integrationMdbListFocusRequester = integrationMdbListFocusRequester,
                                        integrationAnimeSkipFocusRequester = integrationAnimeSkipFocusRequester,
                                        onNavigateToManageProfiles = onNavigateToManageProfiles,
                                        onNavigateToAddons = onNavigateToAddons,
                                        onNavigateToPlugins = onNavigateToPlugins,
                                        onNavigateToScoutTaste = onNavigateToScoutTaste,
                                        onNavigateToScoutRoute = onNavigateToScoutRoute,
                                        onNavigateToWatchParty = onNavigateToWatchParty,
                                        onNavigateToCatalogOrder = onNavigateToCatalogOrder,
                                        onNavigateToCollections = onNavigateToCollections,
                                        onNavigateToAuthQrSignIn = onNavigateToAuthQrSignIn,
                                        onNavigateToSupportersContributors = onNavigateToSupportersContributors,
                                        onNavigateToLicensesAttributions = onNavigateToLicensesAttributions,
                                        returnToSearch = returnToSearch,
                                        searchPane = searchPane,
                                        onOpenPage = openPage,
                                        onClosePage = closePage,
                                        openedPage = openedPage,
                                        leftBy = leftBy,
                                        onLeave = { leftBy = it }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
        if (jumpUnavailableVisible) {
            NuvioNoticePill(
                text = stringResource(R.string.settings_search_unavailable),
                maxLines = 2,
                solid = true,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        start = NuvioTheme.spacing.xl,
                        end = NuvioTheme.spacing.xl,
                        top = NuvioTheme.spacing.xl,
                    )
            )
        }
    }
    }
}

@Composable
private fun SettingsDetailPane(
    selectedCategory: SettingsCategory,
    // False while this page is still on screen after the menu has moved on; its own Back handling then stays out.
    isCurrent: Boolean,
    isEssentialMode: Boolean,
    isAddonManagementReadOnly: Boolean,
    allowDetailAutofocus: Boolean,
    contentFocusRequesters: Map<SettingsCategory, FocusRequester>,
    experienceModeViewModel: ExperienceModeSettingsViewModel,
    integrationSection: IntegrationSettingsSection,
    onSelectIntegrationSection: (IntegrationSettingsSection) -> Unit,
    onIntegrationSectionBack: () -> Unit,
    qualityRulesTrip: QualityRulesTrip,
    onOpenConnectedServices: (() -> Unit)? = null,
    onCloseQualityRules: () -> Unit = {},
    formatsPage: Boolean = false,
    onOpenFormats: (() -> Unit)? = null,
    onFormatsPageSwap: () -> Unit = {},
    atmosphereTrip: AtmosphereTrip = AtmosphereTrip.None,
    detailHasFocus: Boolean = true,
    onOpenAtmosphere: () -> Unit = {},
    onCloseAtmosphere: () -> Unit = {},
    integrationHubReturnSection: IntegrationSettingsSection,
    integrationHubFocusRequester: FocusRequester,
    integrationDebridFocusRequester: FocusRequester,
    integrationUsenetFocusRequester: FocusRequester,
    integrationTmdbFocusRequester: FocusRequester,
    integrationMdbListFocusRequester: FocusRequester,
    integrationAnimeSkipFocusRequester: FocusRequester,
    onNavigateToManageProfiles: () -> Unit,
    onNavigateToAddons: () -> Unit,
    onNavigateToPlugins: () -> Unit,
    onNavigateToScoutTaste: () -> Unit,
    onNavigateToScoutRoute: (String) -> Unit,
    onNavigateToWatchParty: () -> Unit,
    onNavigateToCatalogOrder: () -> Unit,
    onNavigateToCollections: () -> Unit,
    onNavigateToAuthQrSignIn: () -> Unit,
    onNavigateToSupportersContributors: () -> Unit,
    onNavigateToLicensesAttributions: () -> Unit,
    returnToSearch: Boolean,
    searchPane: @Composable (FocusRequester?) -> Unit,
    onOpenPage: (OpenedPage) -> Unit = {},
    onClosePage: () -> Unit = {},
    openedPage: OpenedPage? = null,
    leftBy: LeavingRow? = null,
    onLeave: (LeavingRow?) -> Unit = {}
) {
    val section = integrationSection.takeIf { selectedCategory == SettingsCategory.INTEGRATION }
    val entry = selectedCategory.menuEntry(section, isEssentialMode)
    val returnTo = openedPage?.takeIf { it.category.menuEntry(it.section, isEssentialMode) == selectedCategory }
    // Composed before the page, so a page's own Back comes first.
    BackHandler(enabled = entry != selectedCategory && isCurrent && !returnToSearch && detailHasFocus) { onClosePage() }
    val paneFocus = contentFocusRequesters[selectedCategory].takeIf { allowDetailAutofocus }
    @Composable
    fun link(category: SettingsCategory, title: Int, subtitle: Int, icon: ImageVector, section: IntegrationSettingsSection? = null, name: String? = null) =
        OpenedPage(category, section).let { page -> SettingsLink(name ?: stringResource(title), stringResource(subtitle), icon, page) { onOpenPage(page) } }

    when (selectedCategory) {
        SettingsCategory.SOUND -> PlaybackSettingsContent(
            initialFocusRequester = paneFocus, only = SOUND_PAGE,
            title = stringResource(R.string.settings_menu_sound), subtitle = stringResource(R.string.settings_menu_sound_sub)
        )
        SettingsCategory.SUBTITLES -> PlaybackSettingsContent(
            initialFocusRequester = paneFocus, only = SUBTITLES_PAGE,
            title = stringResource(R.string.settings_menu_subtitles), subtitle = stringResource(R.string.settings_menu_subtitles_sub)
        )
        SettingsCategory.PICTURE -> PlaybackSettingsContent(
            initialFocusRequester = paneFocus, only = PICTURE_PAGE,
            title = stringResource(R.string.settings_menu_picture), subtitle = stringResource(R.string.settings_menu_picture_sub)
        )
        SettingsCategory.TORRENTS -> PlaybackSettingsContent(
            initialFocusRequester = paneFocus, only = TORRENTS_PAGE,
            title = stringResource(R.string.settings_p2p_title), subtitle = stringResource(R.string.settings_p2p_subtitle)
        )
        SettingsCategory.SOURCE_CARDS -> LayoutSettingsContent(
            initialFocusRequester = paneFocus, only = SOURCE_CARDS_PAGE,
            title = stringResource(R.string.settings_source_cards), subtitle = stringResource(R.string.layout_section_streams_desc)
        )
        SettingsCategory.HELP -> SettingsLinksPage(
            title = stringResource(R.string.settings_menu_help),
            subtitle = stringResource(R.string.settings_menu_help_sub),
            groups = listOf(
                stringResource(R.string.settings_group_wrong) to listOfNotNull(
                    if (IssueReports.available) link(SettingsCategory.REPORT, R.string.report_panel_title, R.string.report_row_playback_hint, Icons.Default.BugReport) else null,
                    link(SettingsCategory.ADVANCED, R.string.settings_advanced, R.string.settings_check_box_sub, Icons.Default.Build)
                ),
                stringResource(R.string.about_title) to listOf(link(SettingsCategory.ABOUT, R.string.about_title, R.string.about_subtitle, Icons.Default.Info))
            ),
            initialFocusRequester = paneFocus,
            returnTo = returnTo,
            note = stringResource(R.string.settings_moved_title) + ". " + stringResource(R.string.settings_moved_body)
        )
        SettingsCategory.MY_ACCOUNT -> AccountSettingsInline(onNavigateToAuthQrSignIn = onNavigateToAuthQrSignIn, initialFocusRequester = paneFocus)
        SettingsCategory.SEARCH -> searchPane(
            if (allowDetailAutofocus) contentFocusRequesters[SettingsCategory.SEARCH] else null
        )
        SettingsCategory.EXPERIENCE -> EssentialAdvancedSettingsContent(
            experienceModeViewModel = experienceModeViewModel,
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.EXPERIENCE]
            } else {
                null
            }
        )
        SettingsCategory.PROFILES -> ProfileSettingsContent(
            onManageProfiles = onNavigateToManageProfiles,
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.PROFILES]
            } else {
                null
            }
        )
        SettingsCategory.APPEARANCE -> if (atmosphereTrip == AtmosphereTrip.Out) {
            BackHandler(enabled = isCurrent && !returnToSearch && detailHasFocus) { onCloseAtmosphere() }
            AtmospherePage(
                initialFocusRequester = if (allowDetailAutofocus) {
                    contentFocusRequesters[SettingsCategory.APPEARANCE]
                } else {
                    null
                }
            )
        } else {
            ThemeSettingsContent(
                initialFocusRequester = if (allowDetailAutofocus) {
                    contentFocusRequesters[SettingsCategory.APPEARANCE]
                } else {
                    null
                },
                onNavigateToSignIn = onNavigateToAuthQrSignIn,
                onOpenAtmosphere = onOpenAtmosphere,
                returnToAtmosphere = atmosphereTrip == AtmosphereTrip.Back,
                title = stringResource(if (isEssentialMode) R.string.appearance_title else R.string.settings_menu_look),
                subtitle = stringResource(if (isEssentialMode) R.string.appearance_subtitle else R.string.settings_menu_look_sub)
            )
        }
        SettingsCategory.LAYOUT -> if (isEssentialMode) {
            LayoutSettingsContent(initialFocusRequester = paneFocus, essentialMode = true)
        } else {
            val order = SettingsLink(stringResource(R.string.addon_reorder_title), stringResource(R.string.addon_reorder_subtitle), Icons.Default.Reorder) { onLeave(null); onNavigateToCatalogOrder() }
            val folders = SettingsLink(stringResource(R.string.collections_card_title), stringResource(R.string.collections_card_subtitle), Icons.Default.FolderOpen) { onLeave(LeavingRow.COLLECTIONS); onNavigateToCollections() }
            val rows = listOfNotNull(order.takeIf { !isAddonManagementReadOnly }, folders)
            LayoutSettingsContent(
                initialFocusRequester = paneFocus,
                only = HOME_PAGE,
                title = stringResource(R.string.settings_menu_home),
                subtitle = stringResource(R.string.settings_menu_home_sub),
                before = { focus -> SettingsLinkRows(rows, focus, if (leftBy == LeavingRow.COLLECTIONS) folders else rows.first()) }
            )
        }
        SettingsCategory.PLAYBACK, SettingsCategory.SOURCE_CHOICE -> if (isEssentialMode) {
            EssentialPlaybackSettingsContent(
                initialFocusRequester = if (allowDetailAutofocus) {
                    contentFocusRequesters[selectedCategory]
                } else {
                    null
                }
            )
        } else if (selectedCategory == SettingsCategory.PLAYBACK) {
            val animeSkip = link(SettingsCategory.INTEGRATION, 0, R.string.animeskip_enable_subtitle, Icons.Default.FastForward, IntegrationSettingsSection.AnimeSkip, "Anime-Skip")
            val party = SettingsLink(stringResource(R.string.party_title), stringResource(R.string.party_settings_row_subtitle), Icons.Default.Groups) { onLeave(LeavingRow.WATCH_PARTY); onNavigateToWatchParty() }
            val back = if (leftBy == LeavingRow.WATCH_PARTY) party else animeSkip.takeIf { returnTo?.section == IntegrationSettingsSection.AnimeSkip }
            PlaybackSettingsContent(
                initialFocusRequester = paneFocus.takeIf { back == null },
                only = PLAYBACK_PAGE,
                subtitle = stringResource(R.string.settings_menu_playback_sub),
                after = { SettingsLinkRows(listOf(animeSkip, party), paneFocus.takeIf { back != null }, back) },
                startAtEnd = back != null,
                returnFocusRequester = paneFocus.takeIf { back != null }
            )
        } else if (qualityRulesTrip == QualityRulesTrip.Out && formatsPage) {
            BackHandler(enabled = isCurrent && !returnToSearch && detailHasFocus) { onCloseQualityRules() }
            com.nuvio.tv.ui.screens.settings.streamchoice.StreamFormatsPage(
                initialFocusRequester = if (allowDetailAutofocus) {
                    contentFocusRequesters[selectedCategory]
                } else {
                    null
                },
                onPageSwap = onFormatsPageSwap
            )
        } else if (qualityRulesTrip == QualityRulesTrip.Out) {
            BackHandler(enabled = isCurrent && !returnToSearch && detailHasFocus) { onCloseQualityRules() }
            DebridSettingsContent(
                initialFocusRequester = if (allowDetailAutofocus) {
                    contentFocusRequesters[selectedCategory]
                } else {
                    null
                },
                qualityRulesPage = true
            )
        } else {
            CompositionLocalProvider(
                com.nuvio.tv.ui.screens.settings.streamchoice.LocalStreamChoicePages provides
                    com.nuvio.tv.ui.screens.settings.streamchoice.StreamChoicePages(
                        openFormats = onOpenFormats,
                        backFromFormats = formatsPage && qualityRulesTrip == QualityRulesTrip.Back
                    )
            ) {
                PlaybackSettingsContent(
                    onOpenConnectedServices = onOpenConnectedServices,
                    returnToQualityRules = qualityRulesTrip == QualityRulesTrip.Back,
                    only = SOURCE_CHOICE_PAGE,
                    title = stringResource(R.string.stream_choice_title),
                    subtitle = stringResource(R.string.stream_choice_subtitle),
                    initialFocusRequester = if (allowDetailAutofocus) {
                        contentFocusRequesters[selectedCategory]
                    } else {
                        null
                    }
                )
            }
        }
        SettingsCategory.ADVANCED -> if (isEssentialMode) {
            EssentialAdvancedSettingsContent(
                experienceModeViewModel = experienceModeViewModel,
                initialFocusRequester = if (allowDetailAutofocus) {
                    contentFocusRequesters[SettingsCategory.ADVANCED]
                } else {
                    null
                }
            )
        } else {
            AdvancedSettingsContent(
                initialFocusRequester = if (allowDetailAutofocus) {
                    contentFocusRequesters[SettingsCategory.ADVANCED]
                } else {
                    null
                },
                experienceModeViewModel = experienceModeViewModel
            )
        }
        SettingsCategory.INTEGRATION -> IntegrationSettingsContent(
            selectedSection = integrationSection,
            onSelectSection = onSelectIntegrationSection,
            onBackFromSection = onIntegrationSectionBack,
            hubReturnSection = integrationHubReturnSection,
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.INTEGRATION]
            } else {
                null
            },
            hubFocusRequester = integrationHubFocusRequester,
            debridFocusRequester = integrationDebridFocusRequester,
            usenetFocusRequester = integrationUsenetFocusRequester,
            tmdbFocusRequester = integrationTmdbFocusRequester,
            mdbListFocusRequester = integrationMdbListFocusRequester,
            animeSkipFocusRequester = integrationAnimeSkipFocusRequester,
            autoFocusEnabled = allowDetailAutofocus,
            backEnabled = isCurrent && !returnToSearch
        )
        SettingsCategory.BACKUP -> BackupSettingsContent(
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.BACKUP]
            } else {
                null
            }
        )
        SettingsCategory.REPORT -> ReportProblemSettingsContent(
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.REPORT]
            } else {
                null
            }
        )
        SettingsCategory.ABOUT -> AboutSettingsContent(
            onNavigateToSupportersContributors = onNavigateToSupportersContributors,
            onNavigateToLicensesAttributions = onNavigateToLicensesAttributions,
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.ABOUT]
            } else {
                null
            }
        )
        SettingsCategory.SCOUT -> ScoutSettingsContent(
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.SCOUT]
            } else {
                null
            },
            onOpenTaste = onNavigateToScoutTaste,
            onOpenRoute = onNavigateToScoutRoute
        )
        SettingsCategory.CONTENT_DISCOVERY -> ContentDiscoverySettingsContent(
            onNavigateToAddons = onNavigateToAddons,
            onNavigateToPlugins = onNavigateToPlugins,
            onNavigateToWatchParty = onNavigateToWatchParty,
            onNavigateToCatalogOrder = onNavigateToCatalogOrder,
            onNavigateToCollections = onNavigateToCollections,
            showPlugins = AppFeaturePolicy.pluginsEnabled && !isEssentialMode,
            showCatalogOrder = false,
            showCollections = false,
            sources = if (isEssentialMode) null else SourcesLinks(
                where = listOfNotNull(
                    link(SettingsCategory.INTEGRATION, R.string.debrid_title, R.string.debrid_subtitle, Icons.Default.Link, IntegrationSettingsSection.Debrid),
                    if (com.nuvio.tv.core.usenet.BuiltInUsenet.available) {
                        link(SettingsCategory.INTEGRATION, R.string.usenet_title, R.string.usenet_builtin_description, Icons.Default.Dns, IntegrationSettingsSection.Usenet)
                    } else null,
                    link(SettingsCategory.TORRENTS, R.string.settings_p2p_title, R.string.settings_p2p_subtitle, Icons.Default.Hub)
                ),
                picks = listOf(
                    link(SettingsCategory.SOURCE_CHOICE, R.string.stream_choice_title, R.string.stream_choice_subtitle, Icons.AutoMirrored.Filled.PlaylistPlay),
                    link(SettingsCategory.SOURCE_CARDS, R.string.settings_source_cards, R.string.layout_section_streams_desc, Icons.AutoMirrored.Filled.ViewList)
                ),
                returnTo = returnTo
            ),
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.CONTENT_DISCOVERY]
            } else {
                null
            }
        )
        SettingsCategory.ACCOUNT -> if (!isEssentialMode) SettingsLinksPage(
            title = stringResource(R.string.settings_menu_account),
            subtitle = stringResource(R.string.settings_menu_account_sub),
            groups = listOf(
                null to listOf(
                    link(SettingsCategory.MY_ACCOUNT, R.string.settings_account, R.string.settings_account_section_subtitle, Icons.Default.Person),
                    link(SettingsCategory.PROFILES, R.string.settings_profiles, R.string.profile_subtitle, Icons.Default.People),
                    link(SettingsCategory.BACKUP, R.string.backup_title, R.string.backup_subtitle, Icons.Default.SettingsBackupRestore)
                )
            ),
            initialFocusRequester = paneFocus,
            returnTo = returnTo
        ) else AccountSettingsInline(
            onNavigateToAuthQrSignIn = onNavigateToAuthQrSignIn,
            initialFocusRequester = if (allowDetailAutofocus) {
                contentFocusRequesters[SettingsCategory.ACCOUNT]
            } else {
                null
            }
        )
        SettingsCategory.DEBUG -> DebugSettingsContent()
        SettingsCategory.TRACKING -> if (isEssentialMode) {
            TrackingSettingsContent(initialFocusRequester = paneFocus)
        } else {
            val scores = link(SettingsCategory.INTEGRATION, R.string.mdblist_title, R.string.mdblist_subtitle, Icons.Default.Star, IntegrationSettingsSection.MdbList)
            val details = link(SettingsCategory.INTEGRATION, 0, R.string.tmdb_subtitle, Icons.Default.Description, IntegrationSettingsSection.Tmdb, "TMDB")
            val back = listOf(scores, details).firstOrNull { it.opens == returnTo }
            TrackingSettingsContent(
                initialFocusRequester = paneFocus.takeIf { back == null },
                after = { SettingsLinkRows(listOf(scores, details), paneFocus.takeIf { back != null }, back) },
                startAtAfter = back != null
            )
        }
    }
}

@Composable
private fun EssentialAdvancedSettingsContent(
    experienceModeViewModel: ExperienceModeSettingsViewModel,
    initialFocusRequester: FocusRequester?
) {
    var showConfirmation by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.settings_advanced),
            subtitle = stringResource(R.string.experience_mode_switch_to_advanced_header_subtitle)
        )
        SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
            SettingsActionRow(
                title = stringResource(R.string.experience_mode_switch_to_advanced),
                subtitle = stringResource(R.string.experience_mode_switch_to_advanced_subtitle),
                value = stringResource(R.string.experience_mode_essential),
                onClick = { showConfirmation = true },
                modifier = if (initialFocusRequester != null) {
                    Modifier.focusRequester(initialFocusRequester)
                } else {
                    Modifier
                }
            )
        }
    }

    if (showConfirmation) {
        ExperienceModeConfirmationDialog(
            targetMode = ExperienceMode.ADVANCED,
            onConfirm = { experienceModeViewModel.setMode(ExperienceMode.ADVANCED) },
            onDismiss = { showConfirmation = false }
        )
    }
}

@Composable
private fun AccountSettingsInline(
    onNavigateToAuthQrSignIn: () -> Unit,
    initialFocusRequester: FocusRequester?
) {
    val accountViewModel: com.nuvio.tv.ui.screens.account.AccountViewModel = hiltViewModel()
    val accountUiState by accountViewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.settings_account),
            subtitle = stringResource(R.string.settings_account_section_subtitle)
        )
        SettingsGroupCard(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (isV2Settings()) Modifier else Modifier.weight(1f))
        ) {
            com.nuvio.tv.ui.screens.account.AccountSettingsContent(
                uiState = accountUiState,
                viewModel = accountViewModel,
                onNavigateToAuthQrSignIn = onNavigateToAuthQrSignIn,
                initialFocusRequester = initialFocusRequester
            )
        }
    }
}

@Composable
private fun IntegrationSettingsContent(
    selectedSection: IntegrationSettingsSection,
    onSelectSection: (IntegrationSettingsSection) -> Unit,
    onBackFromSection: () -> Unit,
    hubReturnSection: IntegrationSettingsSection,
    initialFocusRequester: FocusRequester?,
    hubFocusRequester: FocusRequester,
    debridFocusRequester: FocusRequester,
    usenetFocusRequester: FocusRequester,
    tmdbFocusRequester: FocusRequester,
    mdbListFocusRequester: FocusRequester,
    animeSkipFocusRequester: FocusRequester,
    autoFocusEnabled: Boolean,
    backEnabled: Boolean = true
) {
    BackHandler(enabled = backEnabled && selectedSection != IntegrationSettingsSection.Hub) {
        onBackFromSection()
    }
    val hubEntryFocusRequester = when (hubReturnSection) {
        IntegrationSettingsSection.Hub ->
            initialFocusRequester ?: hubFocusRequester
        IntegrationSettingsSection.Debrid -> debridFocusRequester
        IntegrationSettingsSection.Usenet -> usenetFocusRequester
        IntegrationSettingsSection.Tmdb -> tmdbFocusRequester
        IntegrationSettingsSection.MdbList -> mdbListFocusRequester
        IntegrationSettingsSection.AnimeSkip -> animeSkipFocusRequester
    }
    val hubEntryTargetSection = hubReturnSection.takeIf {
        it != IntegrationSettingsSection.Hub
    } ?: IntegrationSettingsSection.Debrid

    val jumping = LocalSettingsJump.current?.target != null
    LaunchedEffect(selectedSection, autoFocusEnabled) {
        if (!autoFocusEnabled || jumping) return@LaunchedEffect
        val requester = when (selectedSection) {
            IntegrationSettingsSection.Hub -> hubEntryFocusRequester
            IntegrationSettingsSection.Debrid -> debridFocusRequester
            IntegrationSettingsSection.Usenet -> usenetFocusRequester
            IntegrationSettingsSection.Tmdb -> tmdbFocusRequester
            IntegrationSettingsSection.MdbList -> mdbListFocusRequester
            IntegrationSettingsSection.AnimeSkip -> animeSkipFocusRequester
        }
        val deadline = System.nanoTime() + SETTINGS_DETAIL_FOCUS_RETRY_WINDOW_MS * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (runCatching { requester.requestFocus() }.getOrDefault(false)) break
            withFrameNanos { }
        }
    }

    when (selectedSection) {
        IntegrationSettingsSection.Hub -> {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                SettingsDetailHeader(
                    title = stringResource(R.string.settings_integrations_section),
                    subtitle = stringResource(R.string.settings_integrations_section_subtitle)
                )

                SettingsGroupCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = !isV2Settings())
                ) {
                    val integrationHubState = rememberLazyListState()
                    Box(modifier = if (isV2Settings()) Modifier.fillMaxWidth() else Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = integrationHubState,
                            verticalArrangement = Arrangement.spacedBy(if (isV2Settings()) 4.dp else 10.dp)
                        ) {
                            item(key = "integration_hub_debrid") {
                                SettingsActionRow(
                                    title = stringResource(R.string.debrid_title),
                                    subtitle = stringResource(R.string.settings_debrid_subtitle),
                                    leadingIcon = Icons.Default.CloudDownload,
                                    onClick = { onSelectSection(IntegrationSettingsSection.Debrid) },
                                    modifier = if (hubEntryTargetSection == IntegrationSettingsSection.Debrid) {
                                        Modifier.focusRequester(hubEntryFocusRequester)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                            if (com.nuvio.tv.core.usenet.BuiltInUsenet.available) item(key = "integration_hub_usenet") {
                                SettingsActionRow(
                                    title = stringResource(R.string.usenet_title),
                                    subtitle = stringResource(R.string.settings_usenet_subtitle),
                                    leadingIcon = Icons.Default.Dns,
                                    onClick = { onSelectSection(IntegrationSettingsSection.Usenet) },
                                    modifier = if (hubEntryTargetSection == IntegrationSettingsSection.Usenet) {
                                        Modifier.focusRequester(hubEntryFocusRequester)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                            item(key = "integration_hub_tmdb") {
                                SettingsActionRow(
                                    title = "TMDB",
                                    subtitle = stringResource(R.string.settings_tmdb_subtitle),
                                    leadingRawIconRes = R.raw.mdblist_tmdb,
                                    onClick = { onSelectSection(IntegrationSettingsSection.Tmdb) },
                                    modifier = if (hubEntryTargetSection == IntegrationSettingsSection.Tmdb) {
                                        Modifier.focusRequester(hubEntryFocusRequester)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                            item(key = "integration_hub_mdblist") {
                                SettingsActionRow(
                                    title = stringResource(R.string.mdblist_title),
                                    subtitle = stringResource(R.string.settings_mdblist_subtitle),
                                    leadingRawIconRes = R.raw.mdblist_logo,
                                    onClick = { onSelectSection(IntegrationSettingsSection.MdbList) },
                                    modifier = if (hubEntryTargetSection == IntegrationSettingsSection.MdbList) {
                                        Modifier.focusRequester(hubEntryFocusRequester)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                            item(key = "integration_hub_animeskip") {
                                SettingsActionRow(
                                    title = "Anime-Skip",
                                    subtitle = stringResource(R.string.settings_animeskip_subtitle),
                                    leadingIcon = Icons.Default.FastForward,
                                    onClick = { onSelectSection(IntegrationSettingsSection.AnimeSkip) },
                                    modifier = if (hubEntryTargetSection == IntegrationSettingsSection.AnimeSkip) {
                                        Modifier.focusRequester(hubEntryFocusRequester)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                        SettingsVerticalScrollIndicators(state = integrationHubState)
                    }
                }
            }
        }

        IntegrationSettingsSection.Debrid -> {
            PinnedAccounts(stringResource(R.string.debrid_title), onBackFromSection, debridFocusRequester) {
                DebridSettingsContent(
                    initialFocusRequester = debridFocusRequester
                )
            }
        }

        IntegrationSettingsSection.Usenet -> {
            PinnedAccounts(stringResource(R.string.usenet_title), onBackFromSection, usenetFocusRequester) {
                UsenetSettingsContent(initialFocusRequester = usenetFocusRequester)
            }
        }

        IntegrationSettingsSection.Tmdb -> {
            TmdbSettingsContent(
                initialFocusRequester = tmdbFocusRequester
            )
        }

        IntegrationSettingsSection.MdbList -> {
            MDBListSettingsContent(
                initialFocusRequester = mdbListFocusRequester
            )
        }
        IntegrationSettingsSection.AnimeSkip -> {
            AnimeSkipSettingsContent(
                initialFocusRequester = animeSkipFocusRequester
            )
        }
    }
}

@Composable
private fun PinnedAccounts(page: String, onCancel: () -> Unit, focus: FocusRequester, content: @Composable () -> Unit) {
    com.nuvio.tv.ui.components.SourcePinGuard(page = page, onCancel = onCancel, paneFocus = focus, content = content)
}

/**
 * Whether the item at [index] is on screen at all. Used to decide whether the rail has to be
 * scrolled before an item can be reached, not whether the item can take focus: being listed here
 * does not promise an attached requester, which is what the retry after the scroll is for.
 */
private fun LazyListState.isItemVisible(index: Int): Boolean =
    layoutInfo.visibleItemsInfo.any { it.index == index }

/** Whether [this] is one of the directional keys, so a press of it means the user is moving. */
private fun Key.isDirection(): Boolean =
    this == Key.DirectionUp ||
        this == Key.DirectionDown ||
        this == Key.DirectionLeft ||
        this == Key.DirectionRight


/** Keep animated pill dimensions in their own scope instead of recomposing the Settings page. */
@Composable
private fun SettingsHorizonFocusPill(bounds: Rect, focused: Boolean, modifier: Modifier) {
    val density = LocalDensity.current
    val glideSpec = tween<Float>(durationMillis = 250, easing = FastOutSlowInEasing)
    val pillLeft = animateFloatAsState(bounds.left, glideSpec, label = "pillLeft")
    val pillTop = animateFloatAsState(bounds.top, glideSpec, label = "pillTop")
    val pillWidth = animateFloatAsState(bounds.width, glideSpec, label = "pillWidth")
    val pillHeight = animateFloatAsState(bounds.height, glideSpec, label = "pillHeight")
    val pillAlpha = animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "pillAlpha"
    )
    Box(
        modifier = modifier
            .absoluteOffset { IntOffset(pillLeft.value.roundToInt(), pillTop.value.roundToInt()) }
            .movingWidth { with(density) { pillWidth.value.toDp() } }
            .movingHeight { with(density) { pillHeight.value.toDp() } }
            .graphicsLayer { alpha = pillAlpha.value }
            .clip(RoundedCornerShape(SettingsPillRadius))
            .background(NuvioTheme.colors.FocusBackground)
    )
}
