@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.components.PanelEyebrow
import com.nuvio.tv.ui.components.PanelActionRow
import com.nuvio.tv.ui.components.PlayerPanelRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import com.nuvio.tv.ui.v2.components.PlayerPanelContent
import com.nuvio.tv.ui.v2.components.playerPanelGrey
import com.nuvio.tv.ui.v2.player.v2PlayerPanel
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcControlFocusContent
import com.nuvio.tv.ui.v2.components.arcControlLine
import com.nuvio.tv.ui.v2.components.arcControlRestFill
import com.nuvio.tv.ui.v2.components.arcControlSurface
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.local.NightModeLevel
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.util.dpadRepeatThrottle
import com.nuvio.tv.ui.util.languageCodeToName
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun AudioSelectionOverlay(
    visible: Boolean,
    tracks: List<TrackInfo>,
    selectedIndex: Int,
    audioDelayMs: Int,
    audioDelayClass: AudioDelayFormatClass?,
    audioAmplificationDb: Int,
    isAmplificationAvailable: Boolean,
    nightMode: NightModeLevel,
    nightScheduleUntilMinute: Int?,
    centerMixLevelDb: Int,
    isCenterMixAvailable: Boolean,
    dialogueBoostState: DialogueBoostState,
    persistAmplification: Boolean,
    onTrackSelected: (Int) -> Unit,
    onAudioDelayChange: (Int) -> Unit,
    onAmplificationChange: (Int) -> Unit,
    onNightModeChange: (NightModeLevel) -> Unit,
    onCenterMixLevelChange: (Int) -> Unit,
    onPersistAmplificationChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tracksFocusRequester = remember { FocusRequester() }
    val delayMinusFocusRequester = remember { FocusRequester() }
    val delayPlusFocusRequester = remember { FocusRequester() }
    val ampMinusFocusRequester = remember { FocusRequester() }
    val ampPlusFocusRequester = remember { FocusRequester() }
    val centerMinusFocusRequester = remember { FocusRequester() }
    val centerPlusFocusRequester = remember { FocusRequester() }
    val persistFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val currentDelayMs = audioDelayMs.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS)
    val canDecreaseDelay = currentDelayMs > AUDIO_DELAY_MIN_MS
    val canIncreaseDelay = currentDelayMs < AUDIO_DELAY_MAX_MS
    val currentDb = audioAmplificationDb.coerceIn(AUDIO_AMPLIFICATION_MIN_DB, AUDIO_AMPLIFICATION_MAX_DB)
    val canDecreaseAmp = isAmplificationAvailable && currentDb > AUDIO_AMPLIFICATION_MIN_DB
    val canIncreaseAmp = isAmplificationAvailable && currentDb < AUDIO_AMPLIFICATION_MAX_DB
    val currentCenterMixDb = centerMixLevelDb.coerceIn(DIALOGUE_BOOST_MIN_DB, DIALOGUE_BOOST_MAX_DB)
    val canDecreaseCenterMix = isCenterMixAvailable && currentCenterMixDb > DIALOGUE_BOOST_MIN_DB
    val canIncreaseCenterMix = isCenterMixAvailable && currentCenterMixDb < DIALOGUE_BOOST_MAX_DB

    var lastFocusedAudioIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingControlFocusTarget by rememberSaveable {
        mutableStateOf<AudioControlFocusTarget?>(null)
    }

    LaunchedEffect(visible, tracks, selectedIndex) {
        if (!visible) return@LaunchedEffect

        if (tracks.isNotEmpty()) {
            val selectedListIndex = tracks.indexOfFirst { it.index == selectedIndex }.takeIf { it >= 0 } ?: 0
            listState.scrollToItem(selectedListIndex)
            delay(120)
            runCatching { tracksFocusRequester.requestFocus() }
        } else {
            delay(120)
            val initialControlsFocusRequester = when {
                canDecreaseDelay -> delayMinusFocusRequester
                canIncreaseDelay -> delayPlusFocusRequester
                canDecreaseAmp -> ampMinusFocusRequester
                canIncreaseAmp -> ampPlusFocusRequester
                canDecreaseCenterMix -> centerMinusFocusRequester
                canIncreaseCenterMix -> centerPlusFocusRequester
                else -> persistFocusRequester
            }
            runCatching { initialControlsFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(visible, pendingControlFocusTarget, audioAmplificationDb, isAmplificationAvailable) {
        if (!visible) return@LaunchedEffect
        val target = pendingControlFocusTarget ?: return@LaunchedEffect
        val targetCanFocus = when (target) {
            AudioControlFocusTarget.DelayMinus -> canDecreaseDelay
            AudioControlFocusTarget.DelayPlus -> canIncreaseDelay
            AudioControlFocusTarget.AmpMinus -> canDecreaseAmp
            AudioControlFocusTarget.AmpPlus -> canIncreaseAmp
            AudioControlFocusTarget.CenterMinus -> canDecreaseCenterMix
            AudioControlFocusTarget.CenterPlus -> canIncreaseCenterMix
            AudioControlFocusTarget.Persist -> true
        }
        if (!targetCanFocus) return@LaunchedEffect
        val controlFocusRequester = when (target) {
            AudioControlFocusTarget.DelayMinus -> delayMinusFocusRequester
            AudioControlFocusTarget.DelayPlus -> delayPlusFocusRequester
            AudioControlFocusTarget.AmpMinus -> ampMinusFocusRequester
            AudioControlFocusTarget.AmpPlus -> ampPlusFocusRequester
            AudioControlFocusTarget.CenterMinus -> centerMinusFocusRequester
            AudioControlFocusTarget.CenterPlus -> centerPlusFocusRequester
            AudioControlFocusTarget.Persist -> persistFocusRequester
        }
        delay(80)
        controlFocusRequester.requestFocusAfterFrames(frames = 2)
        delay(200)
        runCatching { controlFocusRequester.requestFocus() }
        pendingControlFocusTarget = null
    }

    PlayerOverlayScaffold(
        visible = visible,
        onDismiss = onDismiss,
        modifier = modifier,
        captureKeys = false,
        contentPadding = PaddingValues(start = 44.dp, end = 44.dp, top = 28.dp, bottom = 28.dp)
    ) {
        var editorOpen by remember { mutableStateOf(false) }

        LaunchedEffect(editorOpen) {
            if (editorOpen) {
                runCatching { delayMinusFocusRequester.requestFocus() }
            } else {
                runCatching { tracksFocusRequester.requestFocus() }
            }
        }

        Column(
            modifier = Modifier
                .width(if (LocalV2Appearance.current != null) 400.dp else 320.dp)
                .align(Alignment.BottomEnd)
                .heightIn(max = 620.dp)
                .v2PlayerPanel()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            PlayerPanelContent {
            PanelEyebrow(text = stringResource(R.string.audio_dialog_title))

            PanelActionRow(
                label = if (editorOpen) {
                    stringResource(R.string.panel_audio_back_to_tracks)
                } else {
                    stringResource(R.string.panel_audio_adjustments)
                },
                onClick = { editorOpen = !editorOpen }
            )

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))

            if (editorOpen) {
                AudioControlsContent(
                    audioDelayMs = audioDelayMs,
                    audioDelayClass = audioDelayClass,
                    audioAmplificationDb = audioAmplificationDb,
                    isAmplificationAvailable = isAmplificationAvailable,
                    nightMode = nightMode,
                    nightScheduleUntilMinute = nightScheduleUntilMinute,
                    centerMixLevelDb = centerMixLevelDb,
                    isCenterMixAvailable = isCenterMixAvailable,
                    dialogueBoostState = dialogueBoostState,
                    persistAmplification = persistAmplification,
                    delayMinusFocusRequester = delayMinusFocusRequester,
                    delayPlusFocusRequester = delayPlusFocusRequester,
                    ampMinusFocusRequester = ampMinusFocusRequester,
                    ampPlusFocusRequester = ampPlusFocusRequester,
                    centerMinusFocusRequester = centerMinusFocusRequester,
                    centerPlusFocusRequester = centerPlusFocusRequester,
                    persistFocusRequester = persistFocusRequester,
                    leftFocusRequester = FocusRequester.Default,
                    onAudioDelayChange = onAudioDelayChange,
                    onAmplificationChange = { nextDb, focusTarget ->
                        pendingControlFocusTarget = focusTarget
                        onAmplificationChange(nextDb)
                    },
                    onNightModeChange = onNightModeChange,
                    onCenterMixLevelChange = onCenterMixLevelChange,
                    onPersistAmplificationChange = onPersistAmplificationChange
                )
            } else {
                AudioTracksContent(
                    tracks = tracks,
                    selectedIndex = selectedIndex,
                    listState = listState,
                    initialFocusRequester = tracksFocusRequester,
                    rightFocusRequester = FocusRequester.Default,
                    onTrackFocused = { lastFocusedAudioIndex = it },
                    onTrackSelected = onTrackSelected
                )
            }
            }
        }
    }
}

@Composable
private fun AudioTracksContent(
    tracks: List<TrackInfo>,
    selectedIndex: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    initialFocusRequester: FocusRequester,
    rightFocusRequester: FocusRequester,
    onTrackFocused: (Int) -> Unit,
    onTrackSelected: (Int) -> Unit
) {
    if (tracks.isEmpty()) {
        Text(
            text = stringResource(R.string.audio_lang_default),
            style = MaterialTheme.typography.bodyLarge,
            color = playerPanelGrey(Color.White.copy(alpha = 0.7f)),
            modifier = Modifier.padding(top = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.md)
        )
        return
    }

    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(top = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.sm),
        modifier = Modifier
            .heightIn(max = 500.dp)
            .fillMaxWidth()
            // A held key repeats faster than a slow box moves focus here over playback, which
            // starves frames: the list freezes, then jumps on release.
            .dpadRepeatThrottle()
    ) {
        items(items = tracks, key = { track -> track.index }) { track ->
            AudioTrackCard(
                track = track,
                isSelected = track.index == selectedIndex,
                onFocused = { onTrackFocused(track.index) },
                onClick = { onTrackSelected(track.index) },
                rightFocusRequester = rightFocusRequester,
                focusRequester = if (
                    track.index == selectedIndex || (selectedIndex < 0 && track == tracks.firstOrNull())
                ) {
                    initialFocusRequester
                } else {
                    null
                }
            )
        }
    }
}

@Composable
private fun AudioTrackCard(
    track: TrackInfo,
    isSelected: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    rightFocusRequester: FocusRequester,
    focusRequester: FocusRequester?
) {
    val languageName = track.language
        ?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { languageCodeToName(it) }
    val rowText = audioTrackRowText(
        track = track,
        languageName = languageName,
        fallbackTitle = stringResource(R.string.player_track_audio_fallback, track.index + 1),
        commentaryLabel = stringResource(R.string.player_track_role_commentary),
        audioDescriptionLabel = stringResource(R.string.player_track_role_audio_description)
    )

    PlayerPanelRow(
        title = rowText.title,
        subtitle = rowText.subtitle,
        titleMaxLines = 2,
        selected = isSelected,
        onClick = onClick,
        onFocused = onFocused,
        focusRequester = focusRequester,
        modifier = Modifier
            .semantics {
                role = Role.RadioButton
                this.selected = isSelected
            }
            .focusProperties { end = rightFocusRequester }
    )
}

@Composable
private fun AudioControlsContent(
    audioDelayMs: Int,
    audioDelayClass: AudioDelayFormatClass?,
    audioAmplificationDb: Int,
    isAmplificationAvailable: Boolean,
    nightMode: NightModeLevel,
    nightScheduleUntilMinute: Int?,
    centerMixLevelDb: Int,
    isCenterMixAvailable: Boolean,
    dialogueBoostState: DialogueBoostState,
    persistAmplification: Boolean,
    delayMinusFocusRequester: FocusRequester,
    delayPlusFocusRequester: FocusRequester,
    ampMinusFocusRequester: FocusRequester,
    ampPlusFocusRequester: FocusRequester,
    centerMinusFocusRequester: FocusRequester,
    centerPlusFocusRequester: FocusRequester,
    persistFocusRequester: FocusRequester,
    leftFocusRequester: FocusRequester,
    onAudioDelayChange: (Int) -> Unit,
    onAmplificationChange: (Int, AudioControlFocusTarget) -> Unit,
    onNightModeChange: (NightModeLevel) -> Unit,
    onCenterMixLevelChange: (Int) -> Unit,
    onPersistAmplificationChange: (Boolean) -> Unit
) {
    val nightMinusFocusRequester = remember { FocusRequester() }
    val nightPlusFocusRequester = remember { FocusRequester() }
    val nightLevels = NightModeLevel.entries
    val formatScheduleTime = rememberNightScheduleTimeFormatter()
    val nightScheduleText = if (isAmplificationAvailable && nightScheduleUntilMinute != null) {
        stringResource(R.string.audio_night_schedule_player_line, formatScheduleTime(nightScheduleUntilMinute))
    } else {
        null
    }
    val nightIndex = nightLevels.indexOf(nightMode)
    val canDecreaseNight = isAmplificationAvailable && nightIndex > 0
    val canIncreaseNight = isAmplificationAvailable && nightIndex < nightLevels.lastIndex
    val currentDelayMs = audioDelayMs.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS)
    val canDecreaseDelay = currentDelayMs > AUDIO_DELAY_MIN_MS
    val canIncreaseDelay = currentDelayMs < AUDIO_DELAY_MAX_MS
    val currentDb = audioAmplificationDb.coerceIn(AUDIO_AMPLIFICATION_MIN_DB, AUDIO_AMPLIFICATION_MAX_DB)
    val canDecreaseAmp = isAmplificationAvailable && currentDb > AUDIO_AMPLIFICATION_MIN_DB
    val canIncreaseAmp = isAmplificationAvailable && currentDb < AUDIO_AMPLIFICATION_MAX_DB
    val currentCenterMixDb = centerMixLevelDb.coerceIn(DIALOGUE_BOOST_MIN_DB, DIALOGUE_BOOST_MAX_DB)
    val canDecreaseCenterMix = isCenterMixAvailable && currentCenterMixDb > DIALOGUE_BOOST_MIN_DB
    val canIncreaseCenterMix = isCenterMixAvailable && currentCenterMixDb < DIALOGUE_BOOST_MAX_DB

    val firstDelayFocusRequester = if (canDecreaseDelay) {
        delayMinusFocusRequester
    } else {
        delayPlusFocusRequester
    }
    val firstAmpFocusRequester = when {
        canDecreaseAmp -> ampMinusFocusRequester
        canIncreaseAmp -> ampPlusFocusRequester
        canDecreaseCenterMix -> centerMinusFocusRequester
        canIncreaseCenterMix -> centerPlusFocusRequester
        else -> persistFocusRequester
    }
    val firstCenterFocusRequester = when {
        canDecreaseCenterMix -> centerMinusFocusRequester
        canIncreaseCenterMix -> centerPlusFocusRequester
        else -> persistFocusRequester
    }
    val firstNightFocusRequester = when {
        canDecreaseNight -> nightMinusFocusRequester
        canIncreaseNight -> nightPlusFocusRequester
        else -> firstCenterFocusRequester
    }
    val nightUpFocusRequester = when {
        canDecreaseAmp -> ampMinusFocusRequester
        canIncreaseAmp -> ampPlusFocusRequester
        else -> firstDelayFocusRequester
    }
    val centerUpFocusRequester = when {
        canDecreaseNight -> nightMinusFocusRequester
        canIncreaseNight -> nightPlusFocusRequester
        else -> firstAmpFocusRequester
    }
    val nightPlusLeftFocusRequester = if (canDecreaseNight) {
        nightMinusFocusRequester
    } else {
        leftFocusRequester
    }
    val persistUpFocusRequester = when {
        canDecreaseCenterMix -> centerMinusFocusRequester
        canIncreaseCenterMix -> centerPlusFocusRequester
        canDecreaseNight -> nightMinusFocusRequester
        canIncreaseNight -> nightPlusFocusRequester
        canDecreaseAmp -> ampMinusFocusRequester
        canIncreaseAmp -> ampPlusFocusRequester
        canDecreaseDelay -> delayMinusFocusRequester
        else -> delayPlusFocusRequester
    }
    val delayPlusLeftFocusRequester = if (canDecreaseDelay) {
        delayMinusFocusRequester
    } else {
        leftFocusRequester
    }
    val ampPlusLeftFocusRequester = if (canDecreaseAmp) {
        ampMinusFocusRequester
    } else {
        leftFocusRequester
    }
    val centerPlusLeftFocusRequester = if (canDecreaseCenterMix) {
        centerMinusFocusRequester
    } else {
        leftFocusRequester
    }
    val persistLeftFocusRequester = when {
        canIncreaseCenterMix -> centerPlusFocusRequester
        canDecreaseCenterMix -> centerMinusFocusRequester
        canIncreaseAmp -> ampPlusFocusRequester
        canDecreaseAmp -> ampMinusFocusRequester
        else -> leftFocusRequester
    }
    val centerHelperText = stringResource(
        when (dialogueBoostState) {
            DialogueBoostState.AVAILABLE -> R.string.audio_dialogue_boost_help
            DialogueBoostState.PASSTHROUGH -> R.string.audio_night_mode_unavailable
            DialogueBoostState.STEREO_TRACK -> R.string.audio_dialogue_boost_stereo
            DialogueBoostState.MIXED_TO_STEREO -> R.string.audio_dialogue_boost_mixed
            DialogueBoostState.MPV_MULTICHANNEL -> R.string.audio_dialogue_boost_mpv_multichannel
        }
    )

    val amplificationHelperText = when {
        !isAmplificationAvailable -> stringResource(R.string.audio_mix_unavailable)
        persistAmplification -> stringResource(
            R.string.audio_mix_range_saved,
            AUDIO_AMPLIFICATION_MIN_DB,
            AUDIO_AMPLIFICATION_MAX_DB
        )
        else -> stringResource(
            R.string.audio_mix_range,
            AUDIO_AMPLIFICATION_MIN_DB,
            AUDIO_AMPLIFICATION_MAX_DB
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = NuvioTheme.spacing.xs, bottom = NuvioTheme.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AdjustmentSection(
            title = stringResource(R.string.audio_delay_label),
            valueText = formatAudioDelay(currentDelayMs),
            extraText = audioDelayClass?.let {
                stringResource(
                    when (it) {
                        AudioDelayFormatClass.DOLBY_DIGITAL -> R.string.audio_delay_for_dolby_digital
                        AudioDelayFormatClass.HD -> R.string.audio_delay_for_hd
                        AudioDelayFormatClass.PCM -> R.string.audio_delay_for_pcm
                    }
                )
            },
            helperText = stringResource(
                R.string.audio_delay_range,
                AUDIO_DELAY_MIN_MS / 1000f,
                AUDIO_DELAY_MAX_MS / 1000f
            ),
            canDecrease = canDecreaseDelay,
            canIncrease = canIncreaseDelay,
            minusFocusRequester = delayMinusFocusRequester,
            plusFocusRequester = delayPlusFocusRequester,
            minusLeftFocusRequester = leftFocusRequester,
            plusLeftFocusRequester = delayPlusLeftFocusRequester,
            upFocusRequester = null,
            downFocusRequester = firstAmpFocusRequester,
            onDecrease = {
                val nextDelayMs = currentDelayMs - AUDIO_DELAY_STEP_MS
                onAudioDelayChange(nextDelayMs)
                if (nextDelayMs <= AUDIO_DELAY_MIN_MS && canIncreaseDelay) {
                    runCatching { delayPlusFocusRequester.requestFocus() }
                }
            },
            onIncrease = {
                val nextDelayMs = currentDelayMs + AUDIO_DELAY_STEP_MS
                onAudioDelayChange(nextDelayMs)
                if (nextDelayMs >= AUDIO_DELAY_MAX_MS && canDecreaseDelay) {
                    runCatching { delayMinusFocusRequester.requestFocus() }
                }
            },
            onDecreaseHold = { stepMs ->
                val nextDelayMs = currentDelayMs - stepMs
                onAudioDelayChange(nextDelayMs)
                if (nextDelayMs <= AUDIO_DELAY_MIN_MS && canIncreaseDelay) {
                    runCatching { delayPlusFocusRequester.requestFocus() }
                }
            },
            onIncreaseHold = { stepMs ->
                val nextDelayMs = currentDelayMs + stepMs
                onAudioDelayChange(nextDelayMs)
                if (nextDelayMs >= AUDIO_DELAY_MAX_MS && canDecreaseDelay) {
                    runCatching { delayMinusFocusRequester.requestFocus() }
                }
            }
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AdjustmentSection(
                title = stringResource(R.string.audio_mix_label),
                valueText = stringResource(R.string.audio_mix_value_db, currentDb),
                helperText = amplificationHelperText,
                canDecrease = canDecreaseAmp,
                canIncrease = canIncreaseAmp,
                minusFocusRequester = ampMinusFocusRequester,
                plusFocusRequester = ampPlusFocusRequester,
                minusLeftFocusRequester = leftFocusRequester,
                plusLeftFocusRequester = ampPlusLeftFocusRequester,
                upFocusRequester = firstDelayFocusRequester,
                downFocusRequester = firstNightFocusRequester,
                onDecrease = {
                    val nextDb = currentDb - 1
                    val target = if (nextDb <= AUDIO_AMPLIFICATION_MIN_DB && canIncreaseAmp) {
                        AudioControlFocusTarget.AmpPlus
                    } else {
                        AudioControlFocusTarget.AmpMinus
                    }
                    onAmplificationChange(nextDb, target)
                    if (nextDb <= AUDIO_AMPLIFICATION_MIN_DB && canIncreaseAmp) {
                        runCatching { ampPlusFocusRequester.requestFocus() }
                    }
                },
                onIncrease = {
                    val nextDb = currentDb + 1
                    val target = if (nextDb >= AUDIO_AMPLIFICATION_MAX_DB && canDecreaseAmp) {
                        AudioControlFocusTarget.AmpMinus
                    } else {
                        AudioControlFocusTarget.AmpPlus
                    }
                    onAmplificationChange(nextDb, target)
                    if (nextDb >= AUDIO_AMPLIFICATION_MAX_DB && canDecreaseAmp) {
                        runCatching { ampMinusFocusRequester.requestFocus() }
                    }
                }
            )

            AdjustmentSection(
                title = stringResource(R.string.audio_night_mode_label),
                valueText = stringResource(nightModeLabelRes(nightMode)),
                helperText = if (isAmplificationAvailable) {
                    stringResource(R.string.audio_night_mode_help)
                } else {
                    stringResource(R.string.audio_night_mode_unavailable)
                },
                extraText = nightScheduleText,
                canDecrease = canDecreaseNight,
                canIncrease = canIncreaseNight,
                minusFocusRequester = nightMinusFocusRequester,
                plusFocusRequester = nightPlusFocusRequester,
                minusLeftFocusRequester = leftFocusRequester,
                plusLeftFocusRequester = nightPlusLeftFocusRequester,
                upFocusRequester = nightUpFocusRequester,
                downFocusRequester = firstCenterFocusRequester,
                onDecrease = {
                    val next = nightLevels[nightIndex - 1]
                    onNightModeChange(next)
                    if (next == nightLevels.first()) {
                        runCatching { nightPlusFocusRequester.requestFocus() }
                    }
                },
                onIncrease = {
                    val next = nightLevels[nightIndex + 1]
                    onNightModeChange(next)
                    if (next == nightLevels.last()) {
                        runCatching { nightMinusFocusRequester.requestFocus() }
                    }
                }
            )

            AdjustmentSection(
                title = stringResource(R.string.audio_dialogue_boost_label),
                valueText = if (currentCenterMixDb == 0) {
                    stringResource(R.string.audio_night_mode_off)
                } else {
                    stringResource(R.string.audio_dialogue_boost_value_db, currentCenterMixDb)
                },
                helperText = centerHelperText,
                canDecrease = canDecreaseCenterMix,
                canIncrease = canIncreaseCenterMix,
                minusFocusRequester = centerMinusFocusRequester,
                plusFocusRequester = centerPlusFocusRequester,
                minusLeftFocusRequester = leftFocusRequester,
                plusLeftFocusRequester = centerPlusLeftFocusRequester,
                upFocusRequester = centerUpFocusRequester,
                downFocusRequester = persistFocusRequester,
                onDecrease = {
                    val nextDb = currentCenterMixDb - 1
                    onCenterMixLevelChange(nextDb)
                    if (nextDb <= DIALOGUE_BOOST_MIN_DB && canIncreaseCenterMix) {
                        runCatching { centerPlusFocusRequester.requestFocus() }
                    }
                },
                onIncrease = {
                    val nextDb = currentCenterMixDb + 1
                    onCenterMixLevelChange(nextDb)
                    if (nextDb >= DIALOGUE_BOOST_MAX_DB && canDecreaseCenterMix) {
                        runCatching { centerMinusFocusRequester.requestFocus() }
                    }
                }
            )

            var persistFocused by remember { mutableStateOf(false) }
            val persistShape = RoundedCornerShape(NuvioTheme.radii.md)
            Card(
                onClick = { onPersistAmplificationChange(!persistAmplification) },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { persistFocused = it.isFocused }
                    .audioControl(persistFocused, persistShape, on = persistAmplification, restEdge = false)
                    .focusRequester(persistFocusRequester)
                    .semantics {
                        role = Role.Switch
                        toggleableState = if (persistAmplification) {
                            ToggleableState.On
                        } else {
                            ToggleableState.Off
                        }
                    }
                    .focusProperties {
                        start = persistLeftFocusRequester
                        up = persistUpFocusRequester
                    },
                colors = CardDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
                shape = CardDefaults.shape(persistShape),
                border = CardDefaults.border(border = Border.None, focusedBorder = Border.None),
                scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (persistAmplification) {
                            stringResource(R.string.audio_mix_persist_on)
                        } else {
                            stringResource(R.string.audio_mix_persist_off)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (persistFocused) arcControlFocusContent(Color.White) else Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
                    com.nuvio.tv.ui.screens.settings.SettingsTogglePill(
                        checked = persistAmplification,
                        enabled = true,
                        onPill = com.nuvio.tv.ui.v2.components.arcShowsPill(persistFocused),
                        onSilver = persistFocused && arcLook() == ArcLook.OBSIDIAN
                    )
                }
            }
        }
    }
}

@Composable
private fun AdjustmentSection(
    title: String,
    valueText: String,
    helperText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    minusFocusRequester: FocusRequester,
    plusFocusRequester: FocusRequester,
    minusLeftFocusRequester: FocusRequester,
    plusLeftFocusRequester: FocusRequester,
    upFocusRequester: FocusRequester?,
    downFocusRequester: FocusRequester?,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    onDecreaseHold: ((Int) -> Unit)? = null,
    onIncreaseHold: ((Int) -> Unit)? = null,
    extraText: String? = null
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.92f)
        )

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                text = valueText,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White
            )
        }

        if (extraText != null) {
            Text(
                text = extraText,
                style = MaterialTheme.typography.bodySmall,
                color = playerPanelGrey(Color.White.copy(alpha = 0.66f))
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StepCard(
                icon = Icons.Default.Remove,
                contentDescription = stringResource(R.string.cd_decrease),
                enabled = canDecrease,
                focusRequester = minusFocusRequester,
                leftFocusRequester = minusLeftFocusRequester,
                rightFocusRequester = if (canIncrease) plusFocusRequester else FocusRequester.Default,
                upFocusRequester = upFocusRequester,
                downFocusRequester = downFocusRequester,
                onClick = onDecrease,
                onHoldTick = onDecreaseHold
            )
            StepCard(
                icon = Icons.Default.Add,
                contentDescription = stringResource(R.string.cd_increase),
                enabled = canIncrease,
                focusRequester = plusFocusRequester,
                leftFocusRequester = plusLeftFocusRequester,
                upFocusRequester = upFocusRequester,
                downFocusRequester = downFocusRequester,
                onClick = onIncrease,
                onHoldTick = onIncreaseHold
            )
        }

        Text(
            text = helperText,
            style = MaterialTheme.typography.bodySmall,
            color = playerPanelGrey(Color.White.copy(alpha = 0.66f))
        )
    }
}

@Composable
private fun StepCard(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    focusRequester: FocusRequester,
    leftFocusRequester: FocusRequester,
    rightFocusRequester: FocusRequester = FocusRequester.Default,
    upFocusRequester: FocusRequester? = null,
    downFocusRequester: FocusRequester? = null,
    onClick: () -> Unit,
    onHoldTick: ((Int) -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(NuvioTheme.radii.md)

    if (onHoldTick != null) {
        val isPressed by interactionSource.collectIsPressedAsState()
        val latestOnHoldTick by rememberUpdatedState(onHoldTick)
        LaunchedEffect(isPressed, enabled) {
            if (!isPressed || !enabled) return@LaunchedEffect
            // Let the initial click apply its normal (small) step; only start
            // auto-repeating once the button has been held down continuously.
            // The repeat step itself ramps up the longer the hold continues:
            // AUDIO_DELAY_HOLD_STEP_MS after AUDIO_DELAY_HOLD_THRESHOLD_MS,
            // then AUDIO_DELAY_HOLD_FAST_STEP_MS after AUDIO_DELAY_HOLD_FAST_THRESHOLD_MS.
            delay(AUDIO_DELAY_HOLD_THRESHOLD_MS)
            var heldMs = AUDIO_DELAY_HOLD_THRESHOLD_MS
            while (isActive) {
                val step = if (heldMs >= AUDIO_DELAY_HOLD_FAST_THRESHOLD_MS) {
                    AUDIO_DELAY_HOLD_FAST_STEP_MS
                } else {
                    AUDIO_DELAY_HOLD_STEP_MS
                }
                latestOnHoldTick(step)
                delay(AUDIO_DELAY_HOLD_REPEAT_INTERVAL_MS)
                heldMs += AUDIO_DELAY_HOLD_REPEAT_INTERVAL_MS
            }
        }
    }

    Card(
        onClick = {
            if (enabled) {
                onClick()
            }
        },
        interactionSource = interactionSource,
        modifier = Modifier
            .width(NuvioTheme.spacing.huge)
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (enabled) {
                    Modifier.audioControl(focused, shape, on = false, restEdge = true)
                } else {
                    Modifier.background(arcControlRestFill(Color.White.copy(alpha = 0.06f)), shape)
                        .then(if (arcLook() == ArcLook.PURE_BLACK) Modifier.border(1.dp, arcControlLine(Color.Transparent), shape) else Modifier)
                }
            )
            .focusRequester(focusRequester)
            .focusProperties {
                canFocus = enabled
                start = leftFocusRequester
                end = rightFocusRequester
                upFocusRequester?.let { up = it }
                downFocusRequester?.let { down = it }
            },
        colors = CardDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
        shape = CardDefaults.shape(shape),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = when {
                    !enabled -> Color.White.copy(alpha = 0.35f)
                    focused -> arcControlFocusContent(Color.White)
                    else -> Color.White
                }
            )
        }
    }
}

internal fun nightModeLabelRes(level: NightModeLevel): Int = when (level) {
    NightModeLevel.OFF -> R.string.audio_night_mode_off
    NightModeLevel.LIGHT -> R.string.audio_night_mode_light
    NightModeLevel.MEDIUM -> R.string.audio_night_mode_medium
    NightModeLevel.STRONG -> R.string.audio_night_mode_strong
}

private enum class AudioControlFocusTarget {
    DelayMinus,
    DelayPlus,
    AmpMinus,
    AmpPlus,
    CenterMinus,
    CenterPlus,
    Persist
}

private fun formatAudioDelay(delayMs: Int): String {
    return if (delayMs == 0) {
        String.format(Locale.US, "%.3fs", 0f)
    } else {
        String.format(Locale.US, "%+.3fs", delayMs / 1000f)
    }
}

/** Nuvio Original's Standard Look keeps the panel's own white edge and ring; every other look draws its control. */
@Composable
private fun keepsOwnLook(): Boolean = LocalV2Appearance.current == null && arcLook() == ArcLook.STANDARD

/**
 * The body of the Audio panel's step buttons and keep-volume switch. In Standard: the white edge ([restEdge]) and
 * ring, and the switch's light fill while [on]. Elsewhere the look's control; the switch's toggle shows on and off in both.
 */
@Composable
private fun Modifier.audioControl(focused: Boolean, shape: androidx.compose.ui.graphics.Shape, on: Boolean, restEdge: Boolean): Modifier {
    if (!keepsOwnLook()) {
        val edge = if (restEdge) BorderStroke(NuvioTheme.spacing.xxs, arcControlLine(Color.White.copy(alpha = 0.18f))) else null
        return arcControlSurface(focused, shape, Color.Transparent, restBorder = edge)
    }
    val filled = if (on) background(Color.White.copy(alpha = 0.16f), shape) else this
    val edge = when {
        focused -> Color.White
        restEdge -> Color.White.copy(alpha = 0.18f)
        else -> null
    }
    return if (edge != null) filled.border(NuvioTheme.spacing.xxs, edge, shape) else filled
}
