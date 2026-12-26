@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.v2.components.PlayerPanelContent
import com.nuvio.tv.ui.v2.components.arcInset
import com.nuvio.tv.data.local.SubtitleOutlineSize
import com.nuvio.tv.data.local.next
import com.nuvio.tv.ui.screens.settings.SubtitleFontDialog
import com.nuvio.tv.ui.screens.settings.subtitleFontLabel
import com.nuvio.tv.ui.screens.settings.subtitleOutlineSizeName
import com.nuvio.tv.ui.components.PanelEyebrow
import com.nuvio.tv.ui.components.PanelActionRow
import com.nuvio.tv.ui.components.PlayerPanelRow
import com.nuvio.tv.ui.v2.components.playerPanelGrey
import com.nuvio.tv.ui.v2.player.v2PlayerPanel
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.theme.NuvioTheme

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.util.dpadRepeatThrottle
import com.nuvio.tv.ui.util.isRtlLayout
import com.nuvio.tv.ui.util.keepLtr
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.stringResource
import kotlin.math.roundToInt
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import com.nuvio.tv.ui.light.IconButton
import com.nuvio.tv.ui.light.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.local.SUBTITLE_LANGUAGE_FORCED
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames

private const val SubtitleOffLanguageKey = "__off__"
private const val SubtitleUnknownLanguageKey = "__unknown__"
private const val SubtitleFocusTag = "SubtitleFocus"



private const val RailFadeDurationMs = 120

@Composable
internal fun SubtitleSelectionOverlay(
    visible: Boolean,
    internalTracks: List<TrackInfo>,
    selectedInternalIndex: Int,
    addonSubtitles: List<Subtitle>,
    selectedAddonSubtitle: Subtitle?,
    subtitleStyle: SubtitleStyleSettings,
    isEditingHdrStyle: Boolean = false,
    subtitleDelayMs: Int,
    installedSubtitleAddonOrder: List<String>,
    isLoadingAddons: Boolean,
    useLibass: Boolean = false,
    isUsingMpv: Boolean = false,
    aiSubtitles: AiSubtitleUi = AiSubtitleUi(),
    releaseName: String? = null,
    subtitleSyncPanel: SubtitleSyncPanelState? = null,
    positionMs: () -> Long = { 0L },
    speechSubtitles: SpeechSubtitlesUi = SpeechSubtitlesUi(),
    onInternalTrackSelected: (Int) -> Unit,
    onAddonSubtitleSelected: (Subtitle) -> Unit,
    onDisableSubtitles: () -> Unit,
    onEvent: (PlayerEvent) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val noneLabel = stringResource(R.string.subtitle_none)
    val unknownLabel = stringResource(R.string.subtitle_language_unknown)
    val builtInLabel = stringResource(R.string.subtitle_built_in)
    val forcedLabel = stringResource(R.string.sub_forced_lang)
    val exactMatchLabel = stringResource(R.string.subtitle_exact_match)

    // Session snapshots: the open panel works from the state at open time,
    // so mid-session addon arrivals don't reshuffle focus.
    val sessionInternalTracks = remember(visible) { internalTracks.map(TrackInfo::copy) }
    // Live keys: addon subtitles arrive progressively (sidecar
    // pipeline), so the snapshot re-takes when the list grows; the selection id
    // and open-time scroll position stay frozen so focus does not reshuffle.
    val sessionAddonSubtitles = remember(visible, addonSubtitles) { addonSubtitles.map(Subtitle::copy) }
    val sessionInstalledOrder = remember(visible) { installedSubtitleAddonOrder.toList() }
    val sessionIsLoadingAddons = isLoadingAddons
    val sessionSelectedOptionId = remember(visible) {
        selectedSubtitleOptionId(
            internalTracks = sessionInternalTracks,
            selectedInternalIndex = selectedInternalIndex,
            selectedAddonSubtitle = selectedAddonSubtitle
        )
    }
    // Language first: the panel lists the languages (preferred ones first, showOnlyPreferredLanguages
    // honoured, alphabetical after), then the subtitles of the one picked. Recomputes when addon
    // subtitles arrive (sessionAddonSubtitles key).
    val openLanguageKey = remember(visible) {
        selectedSubtitleLanguageKey(
            internalTracks = sessionInternalTracks,
            selectedInternalIndex = selectedInternalIndex,
            selectedAddonSubtitle = selectedAddonSubtitle
        )
    }
    val languageItems = remember(visible, sessionSelectedOptionId, sessionAddonSubtitles) {
        buildSubtitleLanguageRailItems(
            internalTracks = sessionInternalTracks,
            addonSubtitles = sessionAddonSubtitles,
            preferredLanguage = subtitleStyle.preferredLanguage,
            secondaryPreferredLanguage = subtitleStyle.secondaryPreferredLanguage,
            tertiaryPreferredLanguage = subtitleStyle.tertiaryPreferredLanguage,
            preferredLanguageBeforeOff = subtitleStyle.preferredLanguageBeforeOff,
            showOnlyPreferredLanguages = subtitleStyle.filtersToPreferredLanguages,
            currentLanguageKey = openLanguageKey,
            noneLabel = noneLabel,
            unknownLabel = unknownLabel
        ).filter { it.key != SubtitleOffLanguageKey }
    }
    val optionsByLanguage = remember(languageItems, sessionAddonSubtitles) {
        val addonSubtitlesByLanguage = groupAddonSubtitlesByLanguageKey(sessionAddonSubtitles)
        languageItems.associate { language ->
            language.key to buildSubtitleOptionRailItems(
                selectedLanguageKey = language.key,
                internalTracks = sessionInternalTracks,
                addonSubtitles = addonSubtitlesByLanguage[language.key].orEmpty(),
                installedAddonOrder = sessionInstalledOrder,
                selectedOptionId = sessionSelectedOptionId,
                builtInLabel = builtInLabel,
                forcedLabel = forcedLabel
            )
        }
    }
    val flatOptions = remember(optionsByLanguage) { optionsByLanguage.values.flatten() }

    var editorOpen by remember(visible) { mutableStateOf(false) }
    var syncPageOpen by remember(visible) { mutableStateOf(false) }
    var returnToSyncRow by remember(visible) { mutableStateOf(false) }
    val syncRowFocus = remember { FocusRequester() }
    val syncPageFocus = remember { FocusRequester() }
    var secondPickerOpen by remember(visible) { mutableStateOf(false) }
    var secondFilesOf by remember(visible) { mutableStateOf<String?>(null) }
    // The language row focus goes back to when its files close.
    var secondFocusLanguage by remember(visible) { mutableStateOf<String?>(null) }
    var secondStyleTab by remember(visible) { mutableStateOf(false) }
    val mainTranslating = aiSubtitles.translating && aiSubtitles.target == AiTranslateTarget.MAIN
    var sourcePickerOpen by remember(visible) { mutableStateOf(false) }
    var returnToSourceRow by remember(visible) { mutableStateOf(false) }
    val sourceRowFocus = remember { FocusRequester() }
    fun closeSourcePicker() {
        sourcePickerOpen = false
        returnToSourceRow = true
    }
    val translateOffer = remember(
        visible, sessionAddonSubtitles, sessionInternalTracks, isUsingMpv, selectedAddonSubtitle,
        aiSubtitles.englishSources, aiSubtitles.sourceChoice, aiSubtitles.pickedUrl
    ) {
        if (isUsingMpv) null else aiTranslateOffer(
            subtitleStyle.preferredLanguage, offerCandidates(sessionAddonSubtitles, aiSubtitles.englishSources),
            sessionInternalTracks, selectedAddonSubtitle, sessionInstalledOrder, releaseName,
            aiSubtitles.sourceChoice, aiSubtitles.pickedUrl
        )
    }
    val translateSource = if (mainTranslating) {
        aiSubtitles.sourceTrack?.let { TranslateSource.InFile(it) } ?: aiSubtitles.source?.let { TranslateSource.AddOn(it) }
    } else {
        translateOffer?.track?.let { TranslateSource.InFile(it) } ?: translateOffer?.source?.let { TranslateSource.AddOn(it) }
    }
    val sourceRows = remember(sourcePickerOpen, sessionAddonSubtitles, sessionInternalTracks, aiSubtitles.englishSources) {
        if (!sourcePickerOpen) emptyList() else translateSourceRows(
            offerCandidates(sessionAddonSubtitles, aiSubtitles.englishSources), sessionInternalTracks, sessionInstalledOrder
        )
    }
    val automaticSource = remember(sourceRows, selectedAddonSubtitle, aiSubtitles.pickedUrl) {
        if (!sourcePickerOpen) null else translateSources(
            offerCandidates(sessionAddonSubtitles, aiSubtitles.englishSources), sessionInternalTracks, selectedAddonSubtitle,
            sessionInternalTracks.firstOrNull { it.isSelected }?.index ?: -1, sessionInstalledOrder, releaseName, pickedUrl = aiSubtitles.pickedUrl
        ).firstOrNull()
    }
    val secondAvailable = !isUsingMpv && selectedAddonSubtitle != null &&
        !selectedAddonSubtitle.url.substringBefore('?').lowercase().let { it.endsWith(".ass") || it.endsWith(".ssa") }
    val secondOptions = secondSubtitleOptions(
        aiSubtitles, sessionAddonSubtitles, selectedAddonSubtitle, subtitleStyle.preferredLanguage, sessionInstalledOrder
    )
    val secondFiles = secondOptions.firstOrNull { it.language != null && it.language == secondFilesOf }
    BackHandler(enabled = visible && secondPickerOpen) { if (secondFiles != null) secondFilesOf = null else secondPickerOpen = false }
    BackHandler(enabled = visible && sourcePickerOpen) { closeSourcePicker() }
    var currentSelectedOptionId by remember(visible) { mutableStateOf(sessionSelectedOptionId) }
    // null = the language list is showing; otherwise the subtitles of that language.
    var shownLanguageKey by remember(visible) {
        mutableStateOf(openLanguageKey.takeUnless { it == SubtitleOffLanguageKey })
    }
    // The language row that takes focus when the language list comes up.
    var languageFocusKey by remember(visible) { mutableStateOf(shownLanguageKey) }
    val shownLanguage = languageItems.firstOrNull { it.key == shownLanguageKey }
    val shownOptions = shownLanguage?.let { optionsByLanguage[it.key] }.orEmpty()
    BackHandler(enabled = visible && !editorOpen && !syncPageOpen && shownLanguage != null && languageItems.size > 1) {
        languageFocusKey = shownLanguageKey
        shownLanguageKey = null
    }
    fun select(item: SubtitleOptionRailItem) {
        when (item.kind) {
            SubtitleOptionKind.INTERNAL -> item.internalTrackIndex?.let { trackIndex ->
                currentSelectedOptionId = item.id
                onInternalTrackSelected(trackIndex)
            }
            SubtitleOptionKind.ADDON -> item.addonSubtitle?.let { subtitle ->
                currentSelectedOptionId = item.id
                onAddonSubtitleSelected(subtitle)
            }
        }
    }
    val selectedOption = flatOptions.firstOrNull { it.id == currentSelectedOptionId }
    val syncAddonUrl = when (selectedOption?.kind) {
        SubtitleOptionKind.ADDON -> selectedOption?.addonSubtitle?.url
        SubtitleOptionKind.INTERNAL -> null
        null -> selectedAddonSubtitle?.url
    }
    val showSyncRow = subtitleSyncRowVisible(currentSelectedOptionId, mainTranslating)
    fun openSyncPage() {
        syncPageOpen = true
        onEvent(PlayerEvent.OnOpenSubtitleSyncPanel)
    }
    fun closeSyncPage() {
        syncPageOpen = false
        returnToSyncRow = true
        onEvent(PlayerEvent.OnDismissSubtitleSyncPanel)
    }
    BackHandler(enabled = visible && syncPageOpen) { closeSyncPage() }
    val syncRow: LazyListScope.(String) -> Unit = { key ->
        item(key = key) {
            SubtitleSyncRow(
                addonUrl = syncAddonUrl,
                delayMs = subtitleDelayMs,
                positionMs = positionMs,
                focusRequester = syncRowFocus,
                onClick = { openSyncPage() }
            )
        }
    }
    // Style controls are disabled while an ASS/SSA track is selected: every engine draws its own styling.
    val isStyleDisabledByLibass = remember(
        flatOptions,
        currentSelectedOptionId,
        sessionInternalTracks,
        selectedInternalIndex,
        selectedAddonSubtitle
    ) {
        val selectedOption = flatOptions.firstOrNull { it.id == currentSelectedOptionId }
        val isAss = when (selectedOption?.kind) {
            SubtitleOptionKind.INTERNAL -> {
                val track = selectedOption.internalTrackIndex?.let { sessionInternalTracks.getOrNull(it) }
                val codec = track?.codec?.lowercase(java.util.Locale.US).orEmpty()
                codec.contains("ass") || codec.contains("ssa") || track?.name?.contains("ASS", ignoreCase = true) == true
            }
            SubtitleOptionKind.ADDON -> {
                val url = selectedOption.addonSubtitle?.url?.lowercase(java.util.Locale.US).orEmpty()
                url.contains(".ass") || url.contains(".ssa")
            }
            null -> {
                val currentInternalTrack = sessionInternalTracks.getOrNull(selectedInternalIndex)
                val internalCodec = currentInternalTrack?.codec?.lowercase(java.util.Locale.US).orEmpty()
                val addonUrl = selectedAddonSubtitle?.url?.lowercase(java.util.Locale.US).orEmpty()
                internalCodec.contains("ass") || internalCodec.contains("ssa") ||
                    currentInternalTrack?.name?.contains("ASS", ignoreCase = true) == true ||
                    addonUrl.contains(".ass") || addonUrl.contains(".ssa")
            }
        }
        isAss
    }
    val listFocusRequester = remember { FocusRequester() }
    // Row 0 is "None" on the language list and "Languages" on a language's list.
    val focusOptionId = shownOptions.firstOrNull { it.id == currentSelectedOptionId }?.id
        ?: shownOptions.firstOrNull()?.id
    val listState = remember(visible, shownLanguage?.key) {
        val index = if (shownLanguage == null) {
            languageItems.indexOfFirst { it.key == languageFocusKey } + 1
        } else {
            shownOptions.indexOfFirst { it.id == focusOptionId } + 1
        }
        LazyListState(firstVisibleItemIndex = (index - 1).coerceAtLeast(0))
    }
    val styleListState = remember(visible) { LazyListState() }
    val styleRequesters = rememberStyleFocusRequesters()

    LaunchedEffect(syncPageOpen) {
        if (!visible) return@LaunchedEffect
        if (syncPageOpen) {
            kotlinx.coroutines.delay(80)
            runCatching { syncPageFocus.requestFocus() }
        } else if (returnToSyncRow) {
            returnToSyncRow = false
            kotlinx.coroutines.delay(80)
            if (runCatching { syncRowFocus.requestFocus() }.isFailure) {
                runCatching { listFocusRequester.requestFocus() }
            }
        }
    }

    LaunchedEffect(shownLanguage?.key, secondPickerOpen, secondFiles?.language, sourcePickerOpen) {
        if (!visible || editorOpen || syncPageOpen) return@LaunchedEffect
        kotlinx.coroutines.delay(80)
        val back = returnToSourceRow && !sourcePickerOpen
        returnToSourceRow = false
        if (!back || runCatching { sourceRowFocus.requestFocus() }.isFailure) runCatching { listFocusRequester.requestFocus() }
    }

    LaunchedEffect(visible, editorOpen) {
        if (!visible) return@LaunchedEffect
        kotlinx.coroutines.delay(120)
        if (!editorOpen) {
            runCatching { listFocusRequester.requestFocus() }
        } else {
            runCatching { styleRequesters[StyleFocusKey.FontSizeDecrease]?.requestFocus() }
        }
    }

    PlayerOverlayScaffold(
        visible = visible,
        onDismiss = onDismiss,
        modifier = modifier,
        captureKeys = false,
        contentPadding = PaddingValues(start = 44.dp, end = 44.dp, top = 28.dp, bottom = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .width(if (LocalV2Appearance.current != null) 400.dp else 320.dp)
                .align(Alignment.BottomEnd)
                .heightIn(max = 620.dp)
                .v2PlayerPanel()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            PlayerPanelContent {
            PanelEyebrow(
                text = stringResource(if (syncPageOpen) R.string.subtitle_sync_panel_title else R.string.subtitle_dialog_title)
            )

            PanelActionRow(
                label = if (editorOpen || syncPageOpen) {
                    stringResource(R.string.panel_audio_back_to_tracks)
                } else {
                    stringResource(R.string.subtitle_style_title)
                },
                onClick = { if (syncPageOpen) closeSyncPage() else editorOpen = !editorOpen }
            )

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))

            if (syncPageOpen) {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(top = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.sm),
                    modifier = Modifier
                        .heightIn(max = 500.dp)
                        .fillMaxWidth()
                        .dpadRepeatThrottle()
                ) {
                    subtitleSyncPage(
                        addonUrl = syncAddonUrl,
                        panel = subtitleSyncPanel,
                        delayMs = subtitleDelayMs,
                        positionMs = positionMs,
                        firstRowFocus = syncPageFocus,
                        onChoice = { onEvent(PlayerEvent.OnApplySubtitleSyncAction(it)) },
                        onAdjustDelay = { onEvent(PlayerEvent.OnShowSubtitleDelayOverlay) },
                        onSyncLine = { onEvent(PlayerEvent.OnShowSubtitleTimingDialog) }
                    )
                }
            } else if (editorOpen) {
                val codec = sessionInternalTracks.getOrNull(selectedInternalIndex)?.codec.orEmpty().lowercase(java.util.Locale.US)
                val bitmapTrack = selectedAddonSubtitle == null && isBitmapSubtitleCodec(codec)
                if (bitmapTrack) {
                    Text(stringResource(if (isUsingMpv) R.string.subtitle_bitmap_mpv_note else R.string.subtitle_bitmap_style_note), style = MaterialTheme.typography.bodySmall,
                        color = playerPanelGrey(Color.White.copy(alpha = .7f)), modifier = Modifier.padding(bottom = 8.dp))
                }
                val dual = aiSubtitles.second != SecondSubtitleChoice.Off
                if (dual) SecondStyleTabRows(secondTab = secondStyleTab, onTab = { secondStyleTab = it })
                if (dual && secondStyleTab) {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = NuvioTheme.spacing.sm),
                        modifier = Modifier.heightIn(max = 420.dp)
                    ) {
                        item(key = "second_style") {
                            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SecondSubtitleStyleRows(aiSubtitles.secondStyle) { change -> onEvent(PlayerEvent.AiSubtitles.SecondStyle(change)) }
                            }
                        }
                    }
                } else SubtitleStyleRail(
                    subtitleStyle = subtitleStyle,
                    isEditingHdrStyle = isEditingHdrStyle,
                    listState = styleListState,
                    onMoveLeft = {},
                    focusRequesters = styleRequesters,
                    onStyleFocused = {},
                    onEvent = onEvent,
                    isStyleDisabledByLibass = isStyleDisabledByLibass,
                    bitmapTrack = bitmapTrack,
                    bitmapScaleAvailable = !isUsingMpv
                )
            } else if (flatOptions.isEmpty() && sessionIsLoadingAddons) {
                OverlayLoadingCard(text = stringResource(R.string.subtitle_loading_addon))
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(top = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.sm),
                    modifier = Modifier
                        .heightIn(max = 500.dp)
                        .fillMaxWidth()
                        .dpadRepeatThrottle()
                ) {
                    if (secondPickerOpen && secondFiles != null) {
                        val chosenUrl = (aiSubtitles.second as? SecondSubtitleChoice.Human)?.subtitle?.url
                        val focusUrl = secondFiles.files.firstOrNull { it.url == chosenUrl }?.url ?: secondFiles.files.first().url
                        item(key = "second_files_back") {
                            PlayerPanelRow(
                                title = "‹ ${stringResource(R.string.ai_subs_second)}",
                                titleEnd = secondFiles.title,
                                selected = false,
                                onClick = { secondFilesOf = null }
                            )
                        }
                        items(items = secondFiles.files, key = { "second_file:${it.url}" }) { file ->
                            val title = file.addonName
                            PlayerPanelRow(
                                title = title,
                                subtitle = subtitleRowMeta(file.label ?: file.id.takeIf { it != file.lang && it != file.url }, title),
                                selected = file.url == chosenUrl,
                                onClick = { onEvent(PlayerEvent.AiSubtitles.Second(SecondSubtitleChoice.Human(file))) },
                                focusRequester = if (file.url == focusUrl) listFocusRequester else null
                            )
                        }
                    } else if (secondPickerOpen) {
                        val focusLanguage = secondFocusLanguage?.takeIf { key -> secondOptions.any { it.language == key } }
                        item(key = "second_back") {
                            PlayerPanelRow(
                                title = "‹ ${stringResource(R.string.subtitle_dialog_title)}",
                                titleEnd = stringResource(R.string.ai_subs_second),
                                selected = false,
                                onClick = { secondPickerOpen = false }
                            )
                        }
                        if (aiSubtitles.second is SecondSubtitleChoice.Human) {
                            item(key = "second_delay") {
                                SecondSubtitleDelayRow(aiSubtitles.secondDelayMs) { onEvent(PlayerEvent.AiSubtitles.SecondDelay(it)) }
                            }
                        }
                        items(items = secondOptions, key = { "second:${it.choice}" }) { option ->
                            val takesFocus = if (focusLanguage != null) option.language == focusLanguage else option.isChosen(aiSubtitles.second)
                            PlayerPanelRow(
                                title = option.title,
                                titleEnd = option.end,
                                subtitle = option.subtitle,
                                selected = option.isChosen(aiSubtitles.second),
                                onClick = click@{
                                    if (option.files.size > 1) {
                                        secondFocusLanguage = option.language
                                        secondFilesOf = option.language
                                        return@click
                                    }
                                    onEvent(PlayerEvent.AiSubtitles.Second(option.choice))
                                    secondPickerOpen = false
                                },
                                focusRequester = if (takesFocus) listFocusRequester else null
                            )
                        }
                    } else if (sourcePickerOpen) {
                        val choice = aiSubtitles.sourceChoice
                        fun choose(picked: TranslateSourceChoice) {
                            onEvent(PlayerEvent.AiSubtitles.TranslateFrom(picked))
                            closeSourcePicker()
                        }
                        val chosen = if (choice == TranslateSourceChoice.Automatic) null else translateSource?.toChoice()
                        item(key = "source_back") {
                            PlayerPanelRow(
                                title = "‹ ${stringResource(R.string.subtitle_dialog_title)}",
                                titleEnd = stringResource(R.string.ai_subs_from_picker),
                                selected = false,
                                onClick = { closeSourcePicker() },
                                focusRequester = if (automaticSource == null) listFocusRequester else null
                            )
                        }
                        automaticSource?.let { source ->
                            item(key = "source_automatic") {
                                TranslateSourceRow(
                                    source, automatic = true, selected = chosen == null,
                                    onClick = { choose(TranslateSourceChoice.Automatic) },
                                    focusRequester = if (sourceRows.none { it.toChoice() == chosen }) listFocusRequester else null
                                )
                            }
                        }
                        items(items = sourceRows, key = { "source:${it.toChoice()}" }) { source ->
                            val rowChoice = source.toChoice()
                            TranslateSourceRow(
                                source, automatic = false, selected = rowChoice == chosen,
                                onClick = { choose(rowChoice) },
                                focusRequester = if (rowChoice == chosen) listFocusRequester else null
                            )
                        }
                    } else if (shownLanguage == null) {
                        val focusLanguage = languageItems.firstOrNull { it.key == languageFocusKey }?.key
                        if (secondAvailable) {
                            item(key = "second_subtitle") {
                                PlayerPanelRow(
                                    title = stringResource(R.string.ai_subs_second),
                                    titleEnd = secondSubtitleValue(aiSubtitles),
                                    subtitle = if (aiSubtitles.second == SecondSubtitleChoice.Off) null else stringResource(
                                        if (aiSubtitles.secondStyle.position == com.nuvio.tv.core.aitranslate.SecondSubtitlePosition.TOP) R.string.ai_subs_second_top
                                        else R.string.ai_subs_second_above
                                    ),
                                    selected = false,
                                    onClick = {
                                        secondFocusLanguage = null
                                        secondPickerOpen = true
                                    }
                                )
                            }
                        }
                        item(key = "subtitle_off") {
                            PlayerPanelRow(
                                title = noneLabel,
                                selected = currentSelectedOptionId == null,
                                onClick = {
                                    currentSelectedOptionId = null
                                    onDisableSubtitles()
                                },
                                focusRequester = if (focusLanguage == null) listFocusRequester else null,
                                modifier = Modifier.panelRadioSemantics(currentSelectedOptionId == null)
                            )
                        }
                        val showTranslateRow = translateOffer != null || mainTranslating
                        val translateUnder = translateRowUnder(translateOffer, languageItems.map { it.key })
                        val translateRow: LazyListScope.() -> Unit = {
                            item(key = "ai_translate") {
                                AiTranslateRow(
                                    offer = translateOffer,
                                    ui = aiSubtitles,
                                    onTranslate = { code -> onEvent(PlayerEvent.AiSubtitles.Translate(AiTranslateTarget.MAIN, code)) },
                                    onStop = { onEvent(PlayerEvent.AiSubtitles.Stop) },
                                    focusRequester = null
                                )
                            }
                            translateSource?.let { source ->
                                item(key = "ai_translate_from") {
                                    TranslateFromRow(source, aiSubtitles.sourceChoice, onClick = { sourcePickerOpen = true }, focusRequester = sourceRowFocus)
                                }
                            }
                        }
                        if (showTranslateRow && translateUnder == null) translateRow()
                        if (speechSubtitles.offered || speechSubtitles.active) {
                            item(key = "speech_subtitles") {
                                SpeechSubtitleRow(ui = speechSubtitles, onEvent = onEvent)
                            }
                        }
                        languageItems.forEach { language ->
                            item(key = "language:${language.key}") {
                                val options = optionsByLanguage[language.key].orEmpty()
                                PlayerPanelRow(
                                    title = language.label,
                                    titleEnd = options.size.toString(),
                                    selected = !mainTranslating && options.any { it.id == currentSelectedOptionId },
                                    onClick = {
                                        // A language with one subtitle needs no second step.
                                        if (options.size == 1) {
                                            select(options.first())
                                        } else {
                                            shownLanguageKey = language.key
                                        }
                                    },
                                    focusRequester = if (language.key == focusLanguage) listFocusRequester else null
                                )
                            }
                            if (showSyncRow && optionsByLanguage[language.key].orEmpty().any { it.id == currentSelectedOptionId }) {
                                syncRow("subtitle_sync:${language.key}")
                            }
                            if (showTranslateRow && language.key == translateUnder) translateRow()
                        }
                        if (languageItems.isEmpty() && !sessionIsLoadingAddons) {
                            item(key = "subtitle_none_found") {
                                OverlayEmptyCard(text = stringResource(R.string.subtitle_no_subtitles_found))
                            }
                        }
                    } else {
                        item(key = "subtitle_languages") {
                            PlayerPanelRow(
                                title = "\u2039 ${stringResource(R.string.subtitle_panel_languages)}",
                                titleEnd = "${shownLanguage.label} \u00b7 ${shownOptions.size}",
                                selected = false,
                                onClick = {
                                    languageFocusKey = shownLanguage.key
                                    shownLanguageKey = null
                                },
                                focusRequester = if (focusOptionId == null) listFocusRequester else null
                            )
                        }
                        shownOptions.forEach { option ->
                            item(key = option.id) {
                                val item = option
                                // The language is the heading; keep the track's own name only when it adds something.
                                val variant = item.title.takeIf { title ->
                                    title.isNotBlank() &&
                                        !title.equals(shownLanguage.label, ignoreCase = true) &&
                                        !title.equals(shownLanguage.key, ignoreCase = true)
                                }
                                val title = if (variant != null) "$variant - ${item.sourceLabel}" else item.sourceLabel
                                val meta = subtitleRowSecondLine(
                                    exactLabel = exactMatchLabel.takeIf { item.fileMatch },
                                    meta = subtitleRowMeta(item.meta, title)
                                )
                                PlayerPanelRow(
                                    title = title,
                                    subtitle = meta,
                                    titleMaxLines = if (meta == null) 3 else 2,
                                    selected = !mainTranslating && item.id == currentSelectedOptionId,
                                    onClick = { select(item) },
                                    onLongClick = {
                                        if (item.id == currentSelectedOptionId) {
                                            currentSelectedOptionId = null
                                            onDisableSubtitles()
                                        }
                                    },
                                    focusRequester = if (item.id == focusOptionId) listFocusRequester else null,
                                    modifier = Modifier.panelRadioSemantics(item.id == currentSelectedOptionId)
                                )
                            }
                            if (showSyncRow && option.id == currentSelectedOptionId) syncRow("subtitle_sync")
                        }
                    }
                }
            }
            }
        }
    }
    if (visible && speechSubtitles.askDownload) {
        SpeechDownloadDialog(
            sizeMb = speechSubtitles.sizeMb,
            onDownload = { onEvent(PlayerEvent.SpeechSubtitles.Download(true)) },
            onDecline = { onEvent(PlayerEvent.SpeechSubtitles.Download(false)) }
        )
    }
    val consentProvider = aiSubtitles.consentProvider
    if (visible && consentProvider != null) {
        AiConsentDialog(
            provider = consentProvider,
            onAgree = { onEvent(PlayerEvent.AiSubtitles.Consent(true)) },
            onDecline = { onEvent(PlayerEvent.AiSubtitles.Consent(false)) }
        )
    }
}


@Composable
private fun SubtitleStyleRail(
    subtitleStyle: SubtitleStyleSettings,
    isEditingHdrStyle: Boolean,
    listState: LazyListState,
    onMoveLeft: () -> Unit,
    focusRequesters: Map<String, FocusRequester>,
    onStyleFocused: (String) -> Unit,
    onEvent: (PlayerEvent) -> Unit,
    isStyleDisabledByLibass: Boolean = false,
    bitmapTrack: Boolean = false,
    bitmapScaleAvailable: Boolean = true
) {
    var showFontPicker by remember { mutableStateOf(false) }
    // A styled track keeps its own font and colours; only its own size applies to it.
    val assTrack = isStyleDisabledByLibass && !bitmapTrack
    val displayedSize = when {
        bitmapTrack -> subtitleStyle.bitmapSize
        assTrack -> subtitleStyle.assSize
        else -> subtitleStyle.size
    }
    fun sizeEvent(value: Int): PlayerEvent = when {
        bitmapTrack -> PlayerEvent.OnSetSubtitleBitmapSize(value)
        assTrack -> PlayerEvent.OnSetSubtitleAssSize(value)
        else -> PlayerEvent.OnSetSubtitleSize(value)
    }
    val isRtl = isRtlLayout()
    val moveLeftKey = if (isRtl) android.view.KeyEvent.KEYCODE_DPAD_RIGHT else android.view.KeyEvent.KEYCODE_DPAD_LEFT
    // libass and MPV render ASS/SSA styling themselves, so the user style controls
    // are inert for those tracks: events are dropped and cards dimmed. Cards stay
    // focusable so D-pad can still leave the editor. The delay still applies to them.
    val dispatchStyleEvent: (PlayerEvent) -> Unit = { event ->
        if (!isStyleDisabledByLibass) {
            onEvent(event)
        }
    }
    val styleCardModifier = if (isStyleDisabledByLibass) Modifier.alpha(0.35f) else Modifier
    Column(modifier = Modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = NuvioTheme.spacing.sm),
            modifier = Modifier
                .heightIn(max = 420.dp)
        ) {
            item {
                OverlaySectionCard(
                    title = stringResource(
                        when {
                            bitmapTrack -> R.string.subtitle_style_image_size
                            assTrack -> R.string.subtitle_style_ass_size
                            else -> R.string.subtitle_style_font_size
                        }
                    ),
                    modifier = when {
                        bitmapTrack && !bitmapScaleAvailable -> Modifier.alpha(.35f)
                        assTrack -> Modifier
                        else -> styleCardModifier
                    }
                ) {
                    val sendSize: (Int) -> Unit = { value ->
                        when {
                            assTrack -> onEvent(sizeEvent(value))
                            !bitmapTrack || bitmapScaleAvailable -> dispatchStyleEvent(sizeEvent(value))
                        }
                    }
                    StepperRow(
                        value = "${displayedSize}%",
                        onDecrease = { sendSize(displayedSize - 5) },
                        onIncrease = { sendSize(displayedSize + 5) },
                        onMoveLeft = onMoveLeft,
                        decrementFocusRequester = focusRequesters[StyleFocusKey.FontSizeDecrease],
                        incrementFocusRequester = focusRequesters[StyleFocusKey.FontSizeIncrease],
                        decrementFocusKey = StyleFocusKey.FontSizeDecrease,
                        incrementFocusKey = StyleFocusKey.FontSizeIncrease,
                        onFocusChanged = onStyleFocused
                    )
                }
            }
            if (assTrack) {
                item {
                    Text(
                        text = stringResource(R.string.subtitle_ass_style_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = playerPanelGrey(Color.White.copy(alpha = 0.7f))
                    )
                }
            }
            if (!bitmapTrack) {
                item {
                    OverlaySectionCard(title = stringResource(R.string.subtitle_font_family), modifier = styleCardModifier) {
                        SubtitleAppearanceButton(subtitleFontLabel(subtitleStyle), { showFontPicker = true },
                            Modifier.focusRequester(requireNotNull(focusRequesters[StyleFocusKey.FontFamily]))
                                .onFocusChanged { if (it.isFocused) onStyleFocused(StyleFocusKey.FontFamily) }
                                .onPreviewKeyEvent { event ->
                                    if (event.nativeKeyEvent.keyCode == moveLeftKey) {
                                        if (event.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) onMoveLeft()
                                        true
                                    } else false
                                })
                    }
                }
                item {
                    OverlaySectionCard(
                        title = stringResource(R.string.subtitle_style_bold),
                        modifier = styleCardModifier
                    ) {
                        ToggleChip(
                            label = if (subtitleStyle.bold) stringResource(R.string.subtitle_style_on) else stringResource(R.string.subtitle_style_off),
                            isEnabled = subtitleStyle.bold,
                            onMoveLeft = onMoveLeft,
                            focusRequester = focusRequesters[StyleFocusKey.Bold],
                            focusKey = StyleFocusKey.Bold,
                            onFocused = onStyleFocused,
                            onClick = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleBold(!subtitleStyle.bold)) }
                        )
                    }
                }
                item {
                    OverlaySectionCard(
                        title = if (isEditingHdrStyle) {
                            stringResource(R.string.subtitle_style_text_color_hdr)
                        } else {
                            stringResource(R.string.subtitle_style_text_color)
                        },
                        modifier = styleCardModifier
                    ) {
                        ColorChipRow(
                            colors = SubtitleTextColors,
                            selectedColor = subtitleStyle.textColor,
                            onMoveLeft = onMoveLeft,
                            focusRequesters = focusRequesters,
                            focusKeyPrefix = StyleFocusKey.TextColorPrefix,
                            onFocused = onStyleFocused,
                            onColorSelected = { color -> dispatchStyleEvent(PlayerEvent.OnSetSubtitleTextColor(color)) }
                        )
                    }
                }
                item {
                    OverlaySectionCard(
                        title = if (isEditingHdrStyle) {
                            stringResource(R.string.subtitle_style_text_opacity_hdr)
                        } else {
                            stringResource(R.string.subtitle_style_text_opacity)
                        },
                        modifier = styleCardModifier
                    ) {
                        val currentColor = Color(subtitleStyle.textColor)
                        val currentAlphaPercent = (currentColor.alpha * 100f).roundToInt().coerceIn(0, 100)
                        StepperRow(
                            value = "$currentAlphaPercent%",
                            onDecrease = {
                                val newAlpha = (currentAlphaPercent - 10).coerceAtLeast(0) / 100f
                                dispatchStyleEvent(PlayerEvent.OnSetSubtitleTextColor(currentColor.copy(alpha = newAlpha).toArgb()))
                            },
                            onIncrease = {
                                val newAlpha = (currentAlphaPercent + 10).coerceAtMost(100) / 100f
                                dispatchStyleEvent(PlayerEvent.OnSetSubtitleTextColor(currentColor.copy(alpha = newAlpha).toArgb()))
                            },
                            onMoveLeft = onMoveLeft,
                            decrementFocusRequester = focusRequesters[StyleFocusKey.OpacityDecrease],
                            incrementFocusRequester = focusRequesters[StyleFocusKey.OpacityIncrease],
                            decrementFocusKey = StyleFocusKey.OpacityDecrease,
                            incrementFocusKey = StyleFocusKey.OpacityIncrease,
                            onFocusChanged = onStyleFocused
                        )
                    }
                }
                if (isEditingHdrStyle) {
                    item {
                        OverlaySectionCard(
                            title = stringResource(R.string.subtitle_style_brightness_hdr),
                            modifier = styleCardModifier
                        ) {
                            StepperRow(
                                value = "${subtitleStyle.hdrBrightness}%",
                                onDecrease = {
                                    dispatchStyleEvent(PlayerEvent.OnSetSubtitleHdrBrightness(subtitleStyle.hdrBrightness - 10))
                                },
                                onIncrease = {
                                    dispatchStyleEvent(PlayerEvent.OnSetSubtitleHdrBrightness(subtitleStyle.hdrBrightness + 10))
                                },
                                onMoveLeft = onMoveLeft,
                                decrementFocusRequester = focusRequesters[StyleFocusKey.HdrBrightnessDecrease],
                                incrementFocusRequester = focusRequesters[StyleFocusKey.HdrBrightnessIncrease],
                                decrementFocusKey = StyleFocusKey.HdrBrightnessDecrease,
                                incrementFocusKey = StyleFocusKey.HdrBrightnessIncrease,
                                onFocusChanged = onStyleFocused
                            )
                        }
                    }
                }
                item {
                    val outlineSize = subtitleStyle.effectiveOutlineSize
                    OverlaySectionCard(
                        title = stringResource(R.string.subtitle_style_outline),
                        modifier = styleCardModifier
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                            ToggleChip(
                                label = subtitleOutlineSizeName(outlineSize),
                                isEnabled = outlineSize != SubtitleOutlineSize.OFF,
                                onMoveLeft = onMoveLeft,
                                focusRequester = focusRequesters[StyleFocusKey.OutlineToggle],
                                focusKey = StyleFocusKey.OutlineToggle,
                                onFocused = onStyleFocused,
                                onClick = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleOutlineSize(outlineSize.next())) }
                            )
                            ColorChipRow(
                                colors = SubtitleOutlineColors,
                                selectedColor = subtitleStyle.outlineColor,
                                enabled = outlineSize != SubtitleOutlineSize.OFF,
                                onMoveLeft = onMoveLeft,
                                focusRequesters = focusRequesters,
                                focusKeyPrefix = StyleFocusKey.OutlineColorPrefix,
                                onFocused = onStyleFocused,
                                onColorSelected = { color ->
                                    if (outlineSize == SubtitleOutlineSize.OFF) {
                                        dispatchStyleEvent(PlayerEvent.OnSetSubtitleOutlineSize(SubtitleOutlineSize.NORMAL))
                                    }
                                    dispatchStyleEvent(PlayerEvent.OnSetSubtitleOutlineColor(color))
                                }
                            )
                        }
                    }
                }
                item {
                    val shadow = subtitleStyle.effectiveShadowEnabled
                    OverlaySectionCard(
                        title = stringResource(R.string.subtitle_shadow),
                        modifier = styleCardModifier
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                            ToggleChip(
                                label = stringResource(if (shadow) R.string.subtitle_style_on else R.string.subtitle_style_off),
                                isEnabled = shadow,
                                onMoveLeft = onMoveLeft,
                                focusRequester = focusRequesters[StyleFocusKey.ShadowToggle],
                                focusKey = StyleFocusKey.ShadowToggle,
                                onFocused = onStyleFocused,
                                onClick = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleShadowEnabled(!shadow)) }
                            )
                            Box(modifier = if (shadow) Modifier else Modifier.alpha(0.35f)) {
                                StepperRow(
                                    value = "${subtitleStyle.shadowOpacity}%",
                                    onDecrease = {
                                        dispatchStyleEvent(PlayerEvent.OnSetSubtitleShadowOpacity(subtitleStyle.shadowOpacity - 10))
                                    },
                                    onIncrease = {
                                        dispatchStyleEvent(PlayerEvent.OnSetSubtitleShadowOpacity(subtitleStyle.shadowOpacity + 10))
                                    },
                                    onMoveLeft = onMoveLeft,
                                    decrementFocusRequester = focusRequesters[StyleFocusKey.ShadowOpacityDecrease],
                                    incrementFocusRequester = focusRequesters[StyleFocusKey.ShadowOpacityIncrease],
                                    decrementFocusKey = StyleFocusKey.ShadowOpacityDecrease,
                                    incrementFocusKey = StyleFocusKey.ShadowOpacityIncrease,
                                    onFocusChanged = onStyleFocused
                                )
                            }
                            Box(modifier = if (shadow) Modifier else Modifier.alpha(0.35f)) {
                                StepperRow(
                                    value = subtitleStyle.shadowSize.toString(),
                                    onDecrease = {
                                        dispatchStyleEvent(PlayerEvent.OnSetSubtitleShadowSize(subtitleStyle.shadowSize - 1))
                                    },
                                    onIncrease = {
                                        dispatchStyleEvent(PlayerEvent.OnSetSubtitleShadowSize(subtitleStyle.shadowSize + 1))
                                    },
                                    onMoveLeft = onMoveLeft,
                                    decrementFocusRequester = focusRequesters[StyleFocusKey.ShadowSizeDecrease],
                                    incrementFocusRequester = focusRequesters[StyleFocusKey.ShadowSizeIncrease],
                                    decrementFocusKey = StyleFocusKey.ShadowSizeDecrease,
                                    incrementFocusKey = StyleFocusKey.ShadowSizeIncrease,
                                    onFocusChanged = onStyleFocused
                                )
                            }
                        }
                    }
                }
            }
            item {
                OverlaySectionCard(
                    title = stringResource(R.string.subtitle_style_bottom_offset),
                    modifier = styleCardModifier
                ) {
                    StepperRow(
                        value = subtitleStyle.verticalOffset.toString(),
                        onDecrease = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleVerticalOffset(subtitleStyle.verticalOffset - 1)) },
                        onIncrease = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleVerticalOffset(subtitleStyle.verticalOffset + 1)) },
                        onMoveLeft = onMoveLeft,
                        decrementFocusRequester = focusRequesters[StyleFocusKey.OffsetDecrease],
                        incrementFocusRequester = focusRequesters[StyleFocusKey.OffsetIncrease],
                        decrementFocusKey = StyleFocusKey.OffsetDecrease,
                        incrementFocusKey = StyleFocusKey.OffsetIncrease,
                        onFocusChanged = onStyleFocused
                    )
                }
            }
            item {
                Card(
                    onClick = { dispatchStyleEvent(PlayerEvent.OnResetSubtitleDefaults) },
                    colors = overlayCardColors(selected = false),
                    shape = CardDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md)),
                    modifier = Modifier
                        .then(styleCardModifier)
                        .focusRequester(requireNotNull(focusRequesters[StyleFocusKey.Reset]))
                        .onPreviewKeyEvent { event ->
                            when (event.nativeKeyEvent.keyCode) {
                                moveLeftKey -> {
                                    when (event.nativeKeyEvent.action) {
                                        android.view.KeyEvent.ACTION_DOWN -> {
                                            onMoveLeft()
                                            true
                                        }

                                        android.view.KeyEvent.ACTION_UP -> true
                                        else -> false
                                    }
                                }

                                else -> false
                            }
                        }
                        .onFocusChanged { if (it.isFocused) onStyleFocused(StyleFocusKey.Reset) },
                    scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
                ) {
                    Text(
                        text = stringResource(R.string.subtitle_reset_defaults),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = NuvioTheme.spacing.md, vertical = 8.dp)
                    )
                }
            }
        }
    }
    if (showFontPicker && !bitmapTrack && !isStyleDisabledByLibass) SubtitleFontDialog(
        selected = subtitleStyle.font,
        selectedImportedId = subtitleStyle.importedFontId,
        onSelected = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleFont(it)) },
        onSelectedImported = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleImportedFont(it)) },
        onDismiss = { showFontPicker = false }
    )
}

@Composable
private fun OverlayLoadingCard(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LoadingIndicator(modifier = Modifier.size(NuvioTheme.spacing.xl))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = playerPanelGrey(NuvioTheme.colors.TextTertiary)
            )
        }
    }
}

@Composable
private fun OverlayEmptyCard(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 10.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = playerPanelGrey(NuvioTheme.colors.TextTertiary)
        )
    }
}

@Composable
private fun OverlaySectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White
        )
        content()
    }
}

@Composable
private fun StepperRow(
    value: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    valueWidth: Dp = 84.dp,
    onMoveLeft: (() -> Unit)? = null,
    decrementFocusRequester: FocusRequester? = null,
    incrementFocusRequester: FocusRequester? = null,
    decrementFocusKey: String? = null,
    incrementFocusKey: String? = null,
    onFocusChanged: ((String) -> Unit)? = null
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StepperButton(
            icon = Icons.Default.Remove,
            contentDescription = stringResource(R.string.cd_decrease),
            onClick = onDecrease,
            onMoveLeft = onMoveLeft,
            focusRequester = decrementFocusRequester,
            focusKey = decrementFocusKey,
            onFocused = onFocusChanged
        )
        Box(
            modifier = Modifier
                .width(valueWidth)
                .arcInset(RoundedCornerShape(NuvioTheme.radii.md), Color.White.copy(alpha = 0.06f))
                .padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White
            )
        }
        StepperButton(
            icon = Icons.Default.Add,
            contentDescription = stringResource(R.string.cd_increase),
            onClick = onIncrease,
            focusRequester = incrementFocusRequester,
            focusKey = incrementFocusKey,
            onFocused = onFocusChanged
        )
    }
}

@Composable
private fun StepperButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    onMoveLeft: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    focusKey: String? = null,
    onFocused: ((String) -> Unit)? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    val isRtl = isRtlLayout()
    val moveLeftKey = if (isRtl) android.view.KeyEvent.KEYCODE_DPAD_RIGHT else android.view.KeyEvent.KEYCODE_DPAD_LEFT

    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(32.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onPreviewKeyEvent { event ->
                when (event.nativeKeyEvent.keyCode) {
                    moveLeftKey -> {
                        val moveLeft = onMoveLeft ?: return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.action) {
                            android.view.KeyEvent.ACTION_DOWN -> {
                                moveLeft()
                                true
                            }

                            android.view.KeyEvent.ACTION_UP -> true
                            else -> false
                        }
                    }

                    else -> false
                }
            }
            .then(
                if (isFocused) {
                    Modifier.border(NuvioTheme.spacing.xxs, com.nuvio.tv.ui.v2.components.arcOwnRing(Color.White), RoundedCornerShape(NuvioTheme.radii.md))
                } else {
                    Modifier.border(1.dp, com.nuvio.tv.ui.v2.components.arcControlLine(Color.Transparent), RoundedCornerShape(NuvioTheme.radii.md))
                }
            )
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) {
                Modifier.originalCutRing(RoundedCornerShape(NuvioTheme.radii.md), { isFocused }, originalCutRing())
            })
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused && focusKey != null) {
                    onFocused?.invoke(focusKey)
                }
            },
        colors = IconButtonDefaults.colors(
            containerColor = com.nuvio.tv.ui.v2.components.arcControlRestFill(Color.White.copy(alpha = 0.08f)),
            focusedContainerColor = com.nuvio.tv.ui.v2.components.arcControlFocusFill(Color.White.copy(alpha = 0.14f)),
            contentColor = Color.White,
            focusedContentColor = com.nuvio.tv.ui.v2.components.arcControlFocusContent(Color.White)
        ),
        shape = IconButtonDefaults.shape(shape = RoundedCornerShape(NuvioTheme.radii.md)),
        scale = IconButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription)
    }
}

@Composable
private fun ToggleChip(
    label: String,
    isEnabled: Boolean,
    onMoveLeft: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    focusKey: String? = null,
    onFocused: ((String) -> Unit)? = null,
    onClick: () -> Unit
) {
    val isRtl = isRtlLayout()
    val moveLeftKey = if (isRtl) android.view.KeyEvent.KEYCODE_DPAD_RIGHT else android.view.KeyEvent.KEYCODE_DPAD_LEFT
    val switchSemantics = Modifier.semantics {
        role = Role.Switch
        toggleableState = if (isEnabled) ToggleableState.On else ToggleableState.Off
    }
    Card(
        onClick = onClick,
        modifier = if (focusRequester != null) {
            Modifier
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    when (event.nativeKeyEvent.keyCode) {
                        moveLeftKey -> {
                            val moveLeft = onMoveLeft ?: return@onPreviewKeyEvent false
                            when (event.nativeKeyEvent.action) {
                                android.view.KeyEvent.ACTION_DOWN -> {
                                    moveLeft()
                                    true
                                }

                                android.view.KeyEvent.ACTION_UP -> true
                                else -> false
                            }
                        }

                        else -> false
                    }
                }
                .onFocusChanged {
                    if (it.isFocused && focusKey != null) onFocused?.invoke(focusKey)
                }
                .then(switchSemantics)
        } else {
            Modifier
                .onPreviewKeyEvent { event ->
                    when (event.nativeKeyEvent.keyCode) {
                        moveLeftKey -> {
                            val moveLeft = onMoveLeft ?: return@onPreviewKeyEvent false
                            when (event.nativeKeyEvent.action) {
                                android.view.KeyEvent.ACTION_DOWN -> {
                                    moveLeft()
                                    true
                                }

                                android.view.KeyEvent.ACTION_UP -> true
                                else -> false
                            }
                        }

                        else -> false
                    }
                }
                .onFocusChanged {
                    if (it.isFocused && focusKey != null) onFocused?.invoke(focusKey)
                }
                .then(switchSemantics)
        },
        colors = overlayCardColors(selected = isEnabled),
        shape = CardDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md)),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isEnabled) Color.White else Color.White,
            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.xs)
        )
    }
}

@Composable
private fun ColorChipRow(
    colors: List<Color>,
    selectedColor: Int,
    enabled: Boolean = true,
    onMoveLeft: (() -> Unit)? = null,
    focusRequesters: Map<String, FocusRequester>,
    focusKeyPrefix: String,
    onFocused: ((String) -> Unit)? = null,
    onColorSelected: (Int) -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(colors) { color ->
            val focusKey = "$focusKeyPrefix:${color.toArgb()}"
            ColorChip(
                color = if (enabled) color else color.copy(alpha = 0.35f),
                isSelected = (color.toArgb() and 0xFFFFFF) == (selectedColor and 0xFFFFFF),
                enabled = enabled,
                onMoveLeft = if (color == colors.firstOrNull()) onMoveLeft else null,
                focusRequester = focusRequesters[focusKey],
                focusKey = focusKey,
                onFocused = onFocused,
                onClick = { onColorSelected(color.toArgb()) }
            )
        }
    }
}

@Composable
private fun ColorChip(
    color: Color,
    isSelected: Boolean,
    enabled: Boolean,
    onMoveLeft: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    focusKey: String? = null,
    onFocused: ((String) -> Unit)? = null,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val isRtl = isRtlLayout()
    val moveLeftKey = if (isRtl) android.view.KeyEvent.KEYCODE_DPAD_RIGHT else android.view.KeyEvent.KEYCODE_DPAD_LEFT

    val swatchLabel = stringResource(R.string.cd_color_swatch, overlaySwatchColorLabel(color))
    Card(
        onClick = { if (enabled) onClick() },
        colors = CardDefaults.colors(
            containerColor = color,
            focusedContainerColor = color
        ),
        modifier = Modifier
            .size(NuvioTheme.spacing.xl)
            .clearAndSetSemantics {
                contentDescription = swatchLabel
                role = Role.RadioButton
                this.selected = isSelected
            }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onPreviewKeyEvent { event ->
                when (event.nativeKeyEvent.keyCode) {
                    moveLeftKey -> {
                        val moveLeft = onMoveLeft ?: return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.action) {
                            android.view.KeyEvent.ACTION_DOWN -> {
                                moveLeft()
                                true
                            }

                            android.view.KeyEvent.ACTION_UP -> true
                            else -> false
                        }
                    }

                    else -> false
                }
            }
            .then(
                when {
                    isSelected || isFocused -> Modifier.border(NuvioTheme.spacing.xxs, Color.White, CircleShape)
                    else -> Modifier
                }
            )
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused && focusKey != null) {
                    onFocused?.invoke(focusKey)
                }
            },
        shape = CardDefaults.shape(CircleShape)
        ,
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {}
}

@Composable
private fun overlayCardColors(selected: Boolean) = CardDefaults.colors(
    containerColor = if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent,
    focusedContainerColor = if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent
)

/** Accessible name for a colour swatch: its own RGB value, as that is the only colour
 *  description available on this screen (there are no per-colour name resources). */
private fun Modifier.panelRadioSemantics(isSelected: Boolean): Modifier = semantics {
    role = Role.RadioButton
    selected = isSelected
}

private fun overlaySwatchColorLabel(color: Color): String {
    val rgb = color.toArgb() and 0xFFFFFF
    return "#" + rgb.toString(16).padStart(6, '0').uppercase()
}

private object StyleFocusKey {
    const val FontSizeDecrease = "font_size_decrease"
    const val FontSizeIncrease = "font_size_increase"
    const val Bold = "bold"
    const val FontFamily = "font_family"
    const val OutlineToggle = "outline_toggle"
    const val OffsetDecrease = "offset_decrease"
    const val OffsetIncrease = "offset_increase"
    const val Reset = "reset"
    const val TextColorPrefix = "text_color"
    const val OpacityDecrease = "opacity_decrease"
    const val OpacityIncrease = "opacity_increase"
    const val HdrBrightnessDecrease = "hdr_brightness_decrease"
    const val HdrBrightnessIncrease = "hdr_brightness_increase"
    const val OutlineColorPrefix = "outline_color"
    const val ShadowToggle = "shadow_toggle"
    const val ShadowOpacityDecrease = "shadow_opacity_decrease"
    const val ShadowOpacityIncrease = "shadow_opacity_increase"
    const val ShadowSizeDecrease = "shadow_size_decrease"
    const val ShadowSizeIncrease = "shadow_size_increase"
}

private enum class OverlayFocusRail {
    LANGUAGE,
    OPTION,
    STYLE
}

private fun styleListIndexForFocusKey(focusKey: String): Int {
    return when {
        focusKey == StyleFocusKey.FontSizeDecrease || focusKey == StyleFocusKey.FontSizeIncrease -> 0
        focusKey == StyleFocusKey.FontFamily -> 1
        focusKey == StyleFocusKey.Bold -> 2
        focusKey.startsWith("${StyleFocusKey.TextColorPrefix}:") -> 3
        focusKey == StyleFocusKey.OpacityDecrease || focusKey == StyleFocusKey.OpacityIncrease -> 4
        focusKey == StyleFocusKey.OutlineToggle || focusKey.startsWith("${StyleFocusKey.OutlineColorPrefix}:") -> 5
        focusKey == StyleFocusKey.ShadowToggle || focusKey == StyleFocusKey.ShadowOpacityDecrease ||
            focusKey == StyleFocusKey.ShadowOpacityIncrease || focusKey == StyleFocusKey.ShadowSizeDecrease ||
            focusKey == StyleFocusKey.ShadowSizeIncrease -> 6
        focusKey == StyleFocusKey.OffsetDecrease || focusKey == StyleFocusKey.OffsetIncrease -> 7
        focusKey == StyleFocusKey.Reset -> 8
        else -> 0
    }
}

@Composable
private fun rememberFocusRequesterMap(keys: List<String>): Map<String, FocusRequester> {
    return remember(keys) { keys.associateWith { FocusRequester() } }
}

@Composable
private fun rememberStyleFocusRequesters(): Map<String, FocusRequester> {
    return remember {
        listOf(
            StyleFocusKey.FontSizeDecrease,
            StyleFocusKey.FontSizeIncrease,
            StyleFocusKey.Bold,
            StyleFocusKey.FontFamily,
            StyleFocusKey.OpacityDecrease,
            StyleFocusKey.OpacityIncrease,
            StyleFocusKey.HdrBrightnessDecrease,
            StyleFocusKey.HdrBrightnessIncrease,
            StyleFocusKey.OutlineToggle,
            StyleFocusKey.ShadowToggle,
            StyleFocusKey.ShadowOpacityDecrease,
            StyleFocusKey.ShadowOpacityIncrease,
            StyleFocusKey.ShadowSizeDecrease,
            StyleFocusKey.ShadowSizeIncrease,
            StyleFocusKey.OffsetDecrease,
            StyleFocusKey.OffsetIncrease,
            StyleFocusKey.Reset
        ).associateWith { FocusRequester() } +
            SubtitleTextColors.associate { color ->
                "${StyleFocusKey.TextColorPrefix}:${color.toArgb()}" to FocusRequester()
            } +
            SubtitleOutlineColors.associate { color ->
                "${StyleFocusKey.OutlineColorPrefix}:${color.toArgb()}" to FocusRequester()
            }
    }
}

private suspend fun androidx.compose.foundation.lazy.LazyListState.scrollItemIntoView(
    targetIndex: Int,
    contextItemsBefore: Int = 1
) {
    if (layoutInfo.visibleItemsInfo.any { it.index == targetIndex }) return
    scrollToItem((targetIndex - contextItemsBefore).coerceAtLeast(0))
}

private fun preferredVisibleStartIndex(targetIndex: Int): Int {
    if (targetIndex < 0) return 0
    return (targetIndex - 1).coerceAtLeast(0)
}

internal data class SubtitleLanguageRailItem(
    val key: String,
    val label: String,
    val count: Int
)

private enum class SubtitleOptionKind {
    INTERNAL,
    ADDON
}

private data class SubtitleOptionRailItem(
    val id: String,
    val kind: SubtitleOptionKind,
    val title: String,
    val sourceLabel: String,
    val meta: String?,
    val isSelected: Boolean,
    val internalTrackIndex: Int? = null,
    val addonSubtitle: Subtitle? = null,
    val fileMatch: Boolean = false
)

internal fun buildSubtitleLanguageRailItems(
    internalTracks: List<TrackInfo>,
    addonSubtitles: List<Subtitle>,
    preferredLanguage: String,
    secondaryPreferredLanguage: String?,
    tertiaryPreferredLanguage: String?,
    preferredLanguageBeforeOff: String? = null,
    showOnlyPreferredLanguages: Boolean,
    currentLanguageKey: String,
    noneLabel: String,
    unknownLabel: String
): List<SubtitleLanguageRailItem> {
    val counts = linkedMapOf<String, Int>()
    internalTracks.forEach { track ->
        val key = normalizeOverlayLanguageKeyForTrack(track)
        counts[key] = (counts[key] ?: 0) + 1
    }
    addonSubtitles.forEach { subtitle ->
        val key = normalizeOverlayLanguageKey(subtitle.lang)
        counts[key] = (counts[key] ?: 0) + 1
    }

    val preferredOrder = preferredOverlayLanguageOrder(
        preferredLanguage = preferredLanguage.takeUnless { it.equals("none", ignoreCase = true) }
            ?: preferredLanguageBeforeOff.orEmpty(),
        secondaryPreferredLanguage = secondaryPreferredLanguage,
        tertiaryPreferredLanguage = tertiaryPreferredLanguage
    )

    val languageEntries = if (showOnlyPreferredLanguages) {
        val preferredKeys = preferredOrder.toSet()
        counts.entries.filter { entry ->
            entry.key in preferredKeys ||
                entry.key == currentLanguageKey ||
                entry.key == SubtitleUnknownLanguageKey
        }
    } else {
        counts.entries
    }

    val sortedItems = languageEntries
        .sortedWith(
            compareBy<Map.Entry<String, Int>>(
                { entry ->
                    val preferredIndex = preferredOrder.indexOf(entry.key)
                    if (preferredIndex >= 0) preferredIndex else Int.MAX_VALUE
                },
                { entry -> subtitleLanguageSortLabel(entry.key) }
            )
        )
        .map { (key, count) ->
            SubtitleLanguageRailItem(
                key = key,
                label = subtitleLanguageLabel(key, unknownLabel),
                count = count
            )
        }

    return listOf(
        SubtitleLanguageRailItem(
            key = SubtitleOffLanguageKey,
            label = noneLabel,
            count = 0
        )
    ) + sortedItems
}

private fun preferredOverlayLanguageOrder(
    preferredLanguage: String,
    secondaryPreferredLanguage: String?,
    tertiaryPreferredLanguage: String?
): List<String> {
    fun toOverlayLanguageKey(language: String?): String? {
        if (language.isNullOrBlank()) return null
        val normalized = PlayerSubtitleUtils.normalizeLanguageCode(language)
        if (normalized == "none" || normalized == SUBTITLE_LANGUAGE_FORCED) return null
        return normalizeOverlayLanguageKey(language)
            .takeUnless { it == SubtitleUnknownLanguageKey }
    }

    return listOfNotNull(
        toOverlayLanguageKey(preferredLanguage),
        toOverlayLanguageKey(secondaryPreferredLanguage),
        toOverlayLanguageKey(tertiaryPreferredLanguage)
    ).distinct()
}

/** The second line of a subtitle row, left out when it only repeats what the title already says. */
internal fun subtitleRowMeta(meta: String?, title: String): String? {
    fun squash(text: String) = text.trim().replace(Regex("\\s+"), " ").lowercase()
    val shown = meta?.takeIf { it.isNotBlank() } ?: return null
    return shown.takeUnless { squash(title).contains(squash(shown)) }
}

internal fun subtitleRowSecondLine(exactLabel: String?, meta: String?): String? =
    listOfNotNull(exactLabel, meta).joinToString(" \u00b7 ").ifBlank { null }

/** Subtitles made for this exact file first, then the installed add-on order, then the order the add-ons sent. */
internal fun subtitleOptionOrder(addonOrder: Map<String, Int>): Comparator<IndexedValue<Subtitle>> =
    compareBy(
        { (_, subtitle) -> !subtitle.fileMatch },
        { (_, subtitle) -> addonOrder[subtitle.addonName] ?: Int.MAX_VALUE },
        { (index, _) -> index }
    )

private fun buildSubtitleOptionRailItems(
    selectedLanguageKey: String,
    internalTracks: List<TrackInfo>,
    addonSubtitles: List<Subtitle>,
    installedAddonOrder: List<String>,
    selectedOptionId: String?,
    builtInLabel: String,
    forcedLabel: String
): List<SubtitleOptionRailItem> {
    if (selectedLanguageKey == SubtitleOffLanguageKey) return emptyList()

    val addonOrderMap = installedAddonOrder.withIndex().associate { (index, name) -> name to index }
    fun toAddonItem(subtitle: Subtitle): SubtitleOptionRailItem {
        val optionId = addonSubtitleOptionId(subtitle)
        return SubtitleOptionRailItem(
            id = optionId,
            kind = SubtitleOptionKind.ADDON,
            title = subtitle.label ?: if (subtitle.isStreamProvided) {
                streamProvidedSubtitleTitle(subtitle)
            } else {
                Subtitle.languageCodeToName(PlayerSubtitleUtils.normalizeLanguageCode(subtitle.lang))
            },
            sourceLabel = if (subtitle.isStreamProvided) builtInLabel else subtitle.addonName,
            meta = subtitle.id.takeIf { it.isNotBlank() && it != subtitle.lang && it != subtitle.url },
            isSelected = optionId == selectedOptionId,
            addonSubtitle = subtitle,
            fileMatch = subtitle.fileMatch
        )
    }

    val matchingAddonSubtitles = addonSubtitles
        .filter { normalizeOverlayLanguageKey(it.lang) == selectedLanguageKey }
        .distinctBy { addonSubtitleOptionId(it) }

    val streamProvidedItems = matchingAddonSubtitles
        .filter { it.isStreamProvided }
        .map(::toAddonItem)

    val internalItems = internalTracks
        .filter { normalizeOverlayLanguageKeyForTrack(it) == selectedLanguageKey }
        .map { track ->
            SubtitleOptionRailItem(
                id = "internal:${track.index}",
                kind = SubtitleOptionKind.INTERNAL,
                title = track.name.takeUnless { it.equals(track.language, ignoreCase = true) }.orEmpty(),
                sourceLabel = builtInLabel,
                meta = listOfNotNull(
                    subtitleFormatName(track.codec),
                    if (track.isForced) forcedLabel else null
                ).joinToString(" • ").ifBlank { null },
                isSelected = "internal:${track.index}" == selectedOptionId,
                internalTrackIndex = track.index
            )
        }

    val addonFetchedItems = matchingAddonSubtitles
        .filter { !it.isStreamProvided }
        .withIndex()
        .sortedWith(subtitleOptionOrder(addonOrderMap))
        .map { (_, subtitle) -> toAddonItem(subtitle) }

    return internalItems + streamProvidedItems + addonFetchedItems
}

private fun selectedSubtitleLanguageKey(
    internalTracks: List<TrackInfo>,
    selectedInternalIndex: Int,
    selectedAddonSubtitle: Subtitle?
): String {
    val selectedAddonKey = selectedAddonSubtitle?.let { normalizeOverlayLanguageKey(it.lang) }
    if (selectedAddonKey != null) return selectedAddonKey

    val selectedInternalKey = internalTracks
        .firstOrNull { it.index == selectedInternalIndex }
        ?.let { normalizeOverlayLanguageKeyForTrack(it) }
        ?: internalTracks.firstOrNull { it.isSelected }
            ?.let { normalizeOverlayLanguageKeyForTrack(it) }
    if (selectedInternalKey != null) return selectedInternalKey

    return SubtitleOffLanguageKey
}

private fun selectedSubtitleOptionId(
    internalTracks: List<TrackInfo>,
    selectedInternalIndex: Int,
    selectedAddonSubtitle: Subtitle?
): String? {
    selectedAddonSubtitle?.let { subtitle ->
        return addonSubtitleOptionId(subtitle)
    }

    internalTracks
        .firstOrNull { it.index == selectedInternalIndex }
        ?.let { track ->
            return "internal:${track.index}"
        }

    internalTracks
        .firstOrNull { it.isSelected }
        ?.let { track ->
            return "internal:${track.index}"
        }

    return null
}

/** MPV reports decoder names; show the format name the ExoPlayer list uses. */
internal fun subtitleFormatName(codec: String?): String? {
    val name = codec?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when (name.lowercase(java.util.Locale.US)) {
        "ass", "ssa" -> "ASS"
        "hdmv_pgs_subtitle", "pgssub" -> "PGS"
        "dvd_subtitle", "dvdsub" -> "VobSub"
        "dvb_subtitle", "dvbsub" -> "DVB"
        else -> name
    }
}

private fun addonSubtitleOptionId(subtitle: Subtitle): String {
    return "addon:${subtitle.addonName}:${subtitle.id}:${subtitle.url}"
}

private fun streamProvidedSubtitleTitle(subtitle: Subtitle): String {
    val name = subtitle.addonName.trim()
    if (name.isNotBlank() && !name.equals("Plugin", ignoreCase = true)) {
        return name
    }
    return subtitle.lang
}

private const val OverlayLanguageKeyCacheLimit = 512
private val overlayLanguageKeyCache = java.util.concurrent.ConcurrentHashMap<String, String>()

internal fun normalizeOverlayLanguageKey(language: String?): String {
    if (language == null || PlayerSubtitleUtils.isUnknownLanguage(language)) return SubtitleUnknownLanguageKey
    overlayLanguageKeyCache[language]?.let { return it }
    val normalized = PlayerSubtitleUtils.normalizeLanguageCode(language)
    val key = when (normalized) {
        "pt-br", "es-419", "sr-me" -> normalized
        else -> normalized
            .substringBefore('-')
            .substringBefore('_')
            .ifBlank { SubtitleUnknownLanguageKey }
    }
    if (overlayLanguageKeyCache.size >= OverlayLanguageKeyCacheLimit) overlayLanguageKeyCache.clear()
    overlayLanguageKeyCache[language] = key
    return key
}

internal fun groupAddonSubtitlesByLanguageKey(addonSubtitles: List<Subtitle>): Map<String, List<Subtitle>> =
    addonSubtitles.groupBy { normalizeOverlayLanguageKey(it.lang) }

/**
 * Variant-aware language key for embedded tracks. Inspects name/label/trackId
 * to detect regional accents (e.g. Brazilian Portuguese, Latin American Spanish)
 * even when the language field is generic ("por", "spa").
 */
private fun normalizeOverlayLanguageKeyForTrack(track: TrackInfo): String {
    val variant = PlayerSubtitleUtils.detectTrackLanguageVariant(
        language = track.language,
        name = track.name,
        trackId = track.trackId
    )
    if (PlayerSubtitleUtils.isUnknownLanguage(variant)) return SubtitleUnknownLanguageKey
    return when (variant) {
        "pt-br", "es-419", "sr-me" -> variant
        else -> variant
            .substringBefore('-')
            .substringBefore('_')
            .ifBlank { SubtitleUnknownLanguageKey }
    }
}

private fun subtitleLanguageLabel(key: String, unknownLabel: String): String {
    return when (key) {
        SubtitleOffLanguageKey -> Subtitle.languageCodeToName("none")
        SubtitleUnknownLanguageKey -> unknownLabel
        else -> Subtitle.languageCodeToName(key)
    }
}

private fun subtitleLanguageSortLabel(key: String): String = when (key) {
    SubtitleUnknownLanguageKey -> "\uFFFF"
    SubtitleOffLanguageKey -> Subtitle.languageCodeToName("none").lowercase()
    else -> Subtitle.languageCodeToName(key).lowercase()
}

/** The "Subtitle sync" row sits under the subtitle in use and is hidden with subtitles off. */
internal fun subtitleSyncRowVisible(selectedOptionId: String?, translating: Boolean): Boolean =
    selectedOptionId != null && !translating
