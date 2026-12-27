package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.theme.NuvioTheme

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.addon.QrCodeOverlay
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.withFrameNanos

@Composable
fun LayoutSettingsScreen(
    viewModel: LayoutSettingsViewModel = hiltViewModel(),
    onBackPress: () -> Unit
) {
    BackHandler { onBackPress() }

    SettingsStandaloneScaffold(
        title = stringResource(R.string.layout_title),
        subtitle = stringResource(R.string.layout_subtitle)
    ) {
        LayoutSettingsContent(viewModel = viewModel)
    }
}

private const val LAYOUT_ENTRY_FOCUS_FRAMES = 10

@Composable
internal fun LayoutSettingsContent(
    viewModel: LayoutSettingsViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null,
    essentialMode: Boolean = false,
    calendarViewModel: CalendarSettingsViewModel = hiltViewModel(),
    /** The sections of this page; one alone stands open, without its own row. Null shows all. */
    only: List<LayoutSection>? = null,
    title: String? = null,
    subtitle: String? = null,
    /** Rows above the sections; they take the page's entry focus. */
    before: (@Composable (FocusRequester?) -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val streamBadgeUiState by viewModel.streamBadgeUiState.collectAsStateWithLifecycle()
    val calendarSettings by calendarViewModel.settings.collectAsStateWithLifecycle()
    val customPosterQrState by viewModel.customPosterQrState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusedPosterHasOptions = uiState.focusedPosterHasOptions()
    val sections = remember(essentialMode, focusedPosterHasOptions, only) {
        visibleLayoutSections(essentialMode = essentialMode, focusedPosterHasOptions = focusedPosterHasOptions)
            .filter { only == null || it in only }
    }
    var expandedSections by rememberSaveable(essentialMode) {
        mutableStateOf(if (essentialMode) listOf(LayoutSection.HOME_LAYOUT.name) else emptyList())
    }
    val customPosterQrFocusRequester = remember { FocusRequester() }
    val streamBadgeQrFocusRequester = remember { FocusRequester() }

    LaunchedEffect(streamBadgeUiState.serverError) {
        val error = streamBadgeUiState.serverError ?: return@LaunchedEffect
        com.nuvio.tv.ui.components.ArcNotice.makeText(context, error, Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SettingsDetailHeader(
            title = title ?: stringResource(R.string.layout_title),
            subtitle = subtitle ?: stringResource(
                if (essentialMode) R.string.layout_selection_subtitle else R.string.layout_subtitle
            )
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            SettingsGroupCard(modifier = Modifier.fillMaxSize()) {
                val listState = rememberLazyListState()
                val jumpTarget = LocalSettingsJump.current?.target?.entry?.layout
                LaunchedEffect(jumpTarget) {
                    if (jumpTarget != null && jumpTarget.name !in expandedSections) expandedSections = expandedSections + jumpTarget.name
                }
                // The section list and Home rows depend on the saved layout, so they wait for it; until then a
                // holder keeps the entry focus and hands it to the first section.
                var entryPending by remember { mutableStateOf(false) }
                LaunchedEffect(uiState.structureLoaded) {
                    if (!uiState.structureLoaded || !entryPending) return@LaunchedEffect
                    entryPending = false
                    repeat(LAYOUT_ENTRY_FOCUS_FRAMES) {
                        withFrameNanos { }
                        if (runCatching { initialFocusRequester?.requestFocus() == true }.getOrDefault(false)) return@LaunchedEffect
                    }
                }
                if (uiState.structureLoaded) {
                    SettingsJumpScroll(listState, SettingsCategory.LAYOUT, sections.indexOf(jumpTarget) + (if (before != null) 1 else 0))
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(if (isV2Settings()) 4.dp else NuvioTheme.spacing.md)
                    ) {
                        if (!uiState.structureLoaded) {
                            if (initialFocusRequester != null) item(key = "layout_loading") {
                                SettingsEntryHolder(initialFocusRequester) { entryPending = it }
                            }
                            return@LazyColumn
                        }
                        if (before != null) item(key = "before") { Column { before(initialFocusRequester) } }
                        items(items = sections, key = { it.name }) { section ->
                            if (section == only?.singleOrNull()) {
                                Column(
                                    modifier = Modifier.then(if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier).focusGroup(),
                                    verticalArrangement = Arrangement.spacedBy(if (isFlatSettingsStyle()) 4.dp else NuvioTheme.spacing.sm)
                                ) {
                                    LayoutSectionContent(section, uiState, streamBadgeUiState, viewModel, customPosterQrFocusRequester, streamBadgeQrFocusRequester)
                                }
                                return@items
                            }
                            val expanded = section.name in expandedSections
                            SettingsCollapsibleSection(
                                title = stringResource(section.title),
                                description = stringResource(section.description),
                                icon = section.icon,
                                expanded = expanded,
                                onToggle = {
                                    expandedSections = if (expanded) {
                                        expandedSections - section.name
                                    } else {
                                        expandedSections + section.name
                                    }
                                },
                                focusRequester = if (section == sections.first() && before == null) initialFocusRequester else null,
                                state = layoutSectionState(section, uiState, calendarSettings?.menuVisible),
                                modifier = Modifier.testTag(LayoutSettingsTestTags.section(section))
                            ) {
                                LayoutSectionContent(
                                    section = section,
                                    uiState = uiState,
                                    streamBadgeUiState = streamBadgeUiState,
                                    viewModel = viewModel,
                                    customPosterQrFocusRequester = customPosterQrFocusRequester,
                                    streamBadgeQrFocusRequester = streamBadgeQrFocusRequester
                                )
                            }
                        }
                    }
                    SettingsVerticalScrollIndicators(state = listState)
                }
            }

        if (streamBadgeUiState.isQrModeActive) {
            QrCodeOverlay(
                qrBitmap = streamBadgeUiState.qrCodeBitmap,
                serverUrl = streamBadgeUiState.serverUrl,
                code = streamBadgeUiState.serverCode,
                instruction = stringResource(R.string.stream_badge_qr_instruction),
                onClose = {
                    streamBadgeQrFocusRequester.requestFocus()
                    viewModel.stopStreamBadgeQrMode()
                },
                qrSize = 168.dp,
                modifier = Modifier.clip(settingsGroupShape())
            )
        }

        if (customPosterQrState.isActive) {
            QrCodeOverlay(
                qrBitmap = customPosterQrState.qrCodeBitmap,
                serverUrl = customPosterQrState.serverUrl,
                code = customPosterQrState.serverCode,
                instruction = stringResource(R.string.custom_poster_qr_instruction),
                onClose = {
                    customPosterQrFocusRequester.requestFocus()
                    viewModel.stopCustomPosterQrMode()
                },
                qrSize = 168.dp,
                modifier = Modifier.clip(settingsGroupShape())
            )
        }
        }
    }
}

@Composable
private fun LayoutSectionContent(
    section: LayoutSection,
    uiState: LayoutSettingsUiState,
    streamBadgeUiState: StreamBadgeSettingsUiState,
    viewModel: LayoutSettingsViewModel,
    customPosterQrFocusRequester: FocusRequester,
    streamBadgeQrFocusRequester: FocusRequester
) {
    val onEvent: (LayoutSettingsEvent) -> Unit = viewModel::onEvent
    when (section) {
        LayoutSection.HOME_LAYOUT -> LayoutHomeLayoutSection(uiState, onEvent)
        LayoutSection.HOME_CONTENT -> LayoutHomeContentSection(uiState, onEvent)
        LayoutSection.SIDEBAR -> LayoutSidebarSection(uiState, onEvent)
        LayoutSection.CALENDAR -> LayoutCalendarSection()
        LayoutSection.CONTINUE_WATCHING -> LayoutContinueWatchingSection(uiState, onEvent)
        LayoutSection.FOCUSED_POSTER -> LayoutFocusedPosterSection(uiState, onEvent)
        LayoutSection.POSTER_CARD -> LayoutPosterCardSection(uiState, onEvent)
        LayoutSection.CARD_DEPTH -> LayoutCardDepthSection(uiState, onEvent)
        LayoutSection.CUSTOM_POSTERS -> LayoutCustomPosterSection(
            uiState = uiState,
            onEvent = onEvent,
            onConfigureViaPhone = viewModel::startCustomPosterQrMode,
            focusRequester = customPosterQrFocusRequester
        )
        LayoutSection.DETAIL_PAGE -> LayoutDetailPageSection(uiState, onEvent)
        LayoutSection.STREAMS -> LayoutStreamsSection(
            streamBadgeUiState = streamBadgeUiState,
            onShowFileSizeBadgesChange = viewModel::setShowFileSizeBadges,
            onShowAddonLogoChange = viewModel::setShowAddonLogo,
            onTidyCardsChange = viewModel::setTidySourceCards,
            onBadgePlacementSelected = viewModel::setStreamBadgePlacement,
            onConfigureBadges = viewModel::startStreamBadgeQrMode,
            onShowInPlayerChange = viewModel::setShowBadgesInPlayer,
            onPlayerBadgeSourceSelected = viewModel::setPlayerBadgeSource,
            configureBadgesFocusRequester = streamBadgeQrFocusRequester
        )
    }
}
