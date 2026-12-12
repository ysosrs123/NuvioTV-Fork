package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.data.local.AutoSkipSegmentType
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.PlayerControlsHide
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StatsPanelCorner
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun PlaybackPlayerSection(
    settings: PlayerSettings,
    releaseDecoderOnBackground: Boolean,
    onUpdate: PlaybackSettingsUpdate,
    onOpenDialog: (PlaybackDialog) -> Unit
) {
    val usesExternalPlayer = settings.playerPreference == PlayerPreference.EXTERNAL

    SettingsActionRow(
        title = "Modo Castellano", // [CASTELLANO-HOOK]
        subtitle = "Filtra y prioriza fuentes en Castellano (España)", // [CASTELLANO-HOOK]
        value = settings.castellanoMode.label, // [CASTELLANO-HOOK]
        onClick = { onUpdate { setCastellanoMode(settings.castellanoMode.next()) } } // [CASTELLANO-HOOK]
    ) // [CASTELLANO-HOOK]
    SettingsActionRow(
        title = stringResource(R.string.playback_default_player),
        subtitle = null,
        value = playerPreferenceLabel(settings.playerPreference),
        onClick = { onOpenDialog(PlaybackDialog.PLAYER_PREFERENCE) }
    )
    SettingsActionRow(
        title = stringResource(R.string.playback_internal_player_engine),
        subtitle = null,
        value = internalEngineLabel(settings.internalPlayerEngine),
        enabled = !usesExternalPlayer,
        onClick = { onOpenDialog(PlaybackDialog.INTERNAL_ENGINE) }
    )
    // Excludes falling back to the next source: both react to the same failure. Only the switch
    // that is off is locked, so both stay reachable if both ended up on.
    val blockedBySourceFallback = settings.streamAutoPlayFallbackActive && !settings.autoSwitchInternalPlayerOnError
    SettingsToggleRow(
        title = stringResource(R.string.playback_auto_switch_internal_player_on_error),
        subtitle = stringResource(
            if (blockedBySourceFallback) {
                R.string.playback_auto_switch_internal_player_blocked_by_fallback
            } else {
                R.string.playback_auto_switch_internal_player_on_error_sub
            }
        ),
        checked = settings.autoSwitchInternalPlayerOnError,
        onToggle = { onUpdate { setAutoSwitchInternalPlayerOnError(!settings.autoSwitchInternalPlayerOnError) } },
        enabled = !usesExternalPlayer && !blockedBySourceFallback
    )
    if (!usesExternalPlayer) {
        SettingsToggleRow(
            title = stringResource(R.string.playback_release_decoder_on_background),
            subtitle = stringResource(R.string.playback_release_decoder_on_background_sub),
            checked = releaseDecoderOnBackground,
            onToggle = { onUpdate { setReleaseDecoderOnBackground(!releaseDecoderOnBackground) } }
        )
    }

    if (settings.playerPreference != PlayerPreference.INTERNAL) {
        SettingsSectionLabel(text = stringResource(R.string.playback_external_player_label))
        SettingsToggleRow(
            title = stringResource(R.string.playback_external_forward_subtitles),
            subtitle = stringResource(R.string.playback_external_forward_subtitles_sub),
            checked = settings.externalPlayerForwardSubtitles,
            onToggle = { onUpdate { setExternalPlayerForwardSubtitles(!settings.externalPlayerForwardSubtitles) } }
        )
        SettingsToggleRow(
            title = stringResource(R.string.playback_external_send_skip_segments),
            subtitle = stringResource(R.string.playback_external_send_skip_segments_sub),
            checked = settings.externalPlayerSendSkipSegments,
            onToggle = { onUpdate { setExternalPlayerSendSkipSegments(!settings.externalPlayerSendSkipSegments) } }
        )
    }
}

@Composable
internal fun PlaybackSkipSegmentsSection(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate
) {
    val internalPlayer = settings.playerPreference != PlayerPreference.EXTERNAL
    val autoSkipEnabled = internalPlayer && settings.skipIntroEnabled

    SettingsToggleRow(
        title = stringResource(R.string.playback_skip_intro),
        subtitle = stringResource(R.string.playback_skip_intro_sub),
        checked = settings.skipIntroEnabled,
        onToggle = { onUpdate { setSkipIntroEnabled(!settings.skipIntroEnabled) } },
        enabled = internalPlayer
    )

    SettingsSectionLabel(
        text = stringResource(R.string.playback_auto_skip_segments),
        description = stringResource(R.string.playback_auto_skip_segments_sub)
    )
    AutoSkipToggle(
        segment = AutoSkipSegmentType.INTRO,
        title = stringResource(R.string.auto_skip_intro),
        subtitle = stringResource(R.string.auto_skip_intro_sub),
        settings = settings,
        enabled = autoSkipEnabled,
        onUpdate = onUpdate
    )
    AutoSkipToggle(
        segment = AutoSkipSegmentType.RECAP,
        title = stringResource(R.string.auto_skip_recap),
        subtitle = stringResource(R.string.auto_skip_recap_sub),
        settings = settings,
        enabled = autoSkipEnabled,
        onUpdate = onUpdate
    )
    AutoSkipToggle(
        segment = AutoSkipSegmentType.OUTRO,
        title = stringResource(R.string.auto_skip_outro),
        subtitle = stringResource(R.string.auto_skip_outro_sub),
        settings = settings,
        enabled = autoSkipEnabled,
        onUpdate = onUpdate
    )
    AutoSkipToggle(
        segment = AutoSkipSegmentType.MOVIE_CREDITS,
        title = stringResource(R.string.auto_skip_movie_credits),
        subtitle = stringResource(R.string.auto_skip_movie_credits_sub),
        settings = settings,
        enabled = autoSkipEnabled,
        onUpdate = onUpdate
    )
}

@Composable
private fun AutoSkipToggle(
    segment: AutoSkipSegmentType,
    title: String,
    subtitle: String,
    settings: PlayerSettings,
    enabled: Boolean,
    onUpdate: PlaybackSettingsUpdate
) {
    val checked = segment in settings.autoSkipSegmentTypes
    SettingsToggleRow(
        title = title,
        subtitle = subtitle,
        checked = checked,
        onToggle = { onUpdate { setAutoSkipSegmentTypeEnabled(segment, !checked) } },
        enabled = enabled
    )
}

@Composable
internal fun PlaybackPlayerInterfaceSection(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate
) {
    val internalPlayer = settings.playerPreference != PlayerPreference.EXTERNAL

    SettingsToggleRow(
        title = stringResource(R.string.playback_chapters),
        subtitle = stringResource(R.string.playback_chapters_sub),
        checked = settings.chaptersEnabled,
        onToggle = { onUpdate { setChaptersEnabled(!settings.chaptersEnabled) } },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_loading_overlay),
        subtitle = stringResource(R.string.playback_loading_overlay_sub),
        checked = settings.loadingOverlayEnabled,
        onToggle = { onUpdate { setLoadingOverlayEnabled(!settings.loadingOverlayEnabled) } },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_show_loading_status),
        subtitle = stringResource(R.string.playback_show_loading_status_sub),
        checked = settings.showPlayerLoadingStatus,
        onToggle = { onUpdate { setShowPlayerLoadingStatus(!settings.showPlayerLoadingStatus) } }
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_show_loading_source),
        subtitle = stringResource(R.string.playback_show_loading_source_sub),
        checked = settings.showPlayerLoadingSource,
        onToggle = { onUpdate { setShowPlayerLoadingSource(!settings.showPlayerLoadingSource) } }
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_pause_overlay),
        subtitle = stringResource(R.string.playback_pause_overlay_sub),
        checked = settings.pauseOverlayEnabled,
        onToggle = { onUpdate { setPauseOverlayEnabled(!settings.pauseOverlayEnabled) } },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_osd_clock),
        subtitle = stringResource(R.string.playback_show_clock_sub),
        checked = settings.osdClockEnabled,
        onToggle = { onUpdate { setOsdClockEnabled(!settings.osdClockEnabled) } },
        enabled = internalPlayer
    )
    var showControlsHidePicker by remember { mutableStateOf(false) }
    SettingsActionRow(
        title = stringResource(R.string.playback_controls_hide),
        subtitle = stringResource(R.string.playback_controls_hide_sub),
        value = controlsHideLabel(settings.controlsHideSeconds),
        onClick = { showControlsHidePicker = true },
        enabled = internalPlayer
    )
    if (showControlsHidePicker && internalPlayer) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.playback_controls_hide),
            options = PlayerControlsHide.choicesSeconds.map { SettingsPickerOption(it, controlsHideLabel(it)) },
            selectedValue = PlayerControlsHide.sanitize(settings.controlsHideSeconds),
            onOptionSelected = { seconds ->
                onUpdate { setControlsHideSeconds(seconds) }
                showControlsHidePicker = false
            },
            onDismiss = { showControlsHidePicker = false }
        )
    }
    var showStatsCornerPicker by remember { mutableStateOf(false) }
    SettingsActionRow(
        title = stringResource(R.string.playback_stats_corner),
        subtitle = stringResource(R.string.playback_stats_corner_sub),
        value = statsCornerLabel(settings.statsPanelCorner),
        onClick = { showStatsCornerPicker = true },
        enabled = internalPlayer
    )
    if (showStatsCornerPicker && internalPlayer) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.playback_stats_corner),
            subtitle = stringResource(R.string.playback_stats_corner_sub),
            options = StatsPanelCorner.entries.map { corner ->
                SettingsPickerOption(corner, statsCornerLabel(corner), leading = { StatsCornerSketch(corner) })
            },
            selectedValue = settings.statsPanelCorner,
            maxHeight = 400.dp,
            onOptionSelected = { corner ->
                onUpdate { setStatsPanelCorner(corner) }
                showStatsCornerPicker = false
            },
            onDismiss = { showStatsCornerPicker = false }
        )
    }
    SettingsToggleRow(
        title = stringResource(R.string.playback_skip_bar),
        subtitle = stringResource(R.string.playback_skip_bar_sub),
        checked = settings.skipBarEnabled,
        onToggle = { onUpdate { setSkipBarEnabled(!settings.skipBarEnabled) } },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_parental_guide),
        subtitle = stringResource(R.string.playback_parental_guide_sub),
        checked = settings.parentalGuideEnabled,
        onToggle = { onUpdate { setParentalGuideEnabled(!settings.parentalGuideEnabled) } },
        enabled = internalPlayer
    )
}

@Composable
private fun statsCornerLabel(corner: StatsPanelCorner): String {
    val left = corner.isOnLeft(LocalLayoutDirection.current == LayoutDirection.Rtl)
    return stringResource(
        when {
            corner.isStrip -> R.string.playback_stats_corner_across_top
            corner.isTop && left -> R.string.playback_stats_corner_top_left
            corner.isTop -> R.string.playback_stats_corner_top_right
            left -> R.string.playback_stats_corner_bottom_left
            else -> R.string.playback_stats_corner_bottom_right
        }
    )
}

@Composable
private fun StatsCornerSketch(corner: StatsPanelCorner) {
    val shape = RoundedCornerShape(NuvioTheme.radii.xs)
    Box(
        modifier = Modifier
            .size(width = 36.dp, height = 21.dp)
            .background(NuvioTheme.colors.TextSecondary.copy(alpha = 0.25f), shape)
            .padding(NuvioTheme.spacing.xxs)
    ) {
        Box(
            modifier = Modifier
                .size(width = if (corner.isStrip) 32.dp else 11.dp, height = if (corner.isStrip) 6.dp else 13.dp)
                .align(
                    when (corner) {
                        StatsPanelCorner.TOP_END -> Alignment.TopEnd
                        StatsPanelCorner.TOP_START -> Alignment.TopStart
                        StatsPanelCorner.BOTTOM_END -> Alignment.BottomEnd
                        StatsPanelCorner.BOTTOM_START -> Alignment.BottomStart
                        StatsPanelCorner.ACROSS_TOP -> Alignment.TopCenter
                    }
                )
                .background(NuvioTheme.colors.TextPrimary.copy(alpha = 0.8f), shape)
        )
    }
}

@Composable
private fun controlsHideLabel(seconds: Int): String =
    stringResource(R.string.playback_controls_hide_seconds, PlayerControlsHide.sanitize(seconds))

@Composable
private fun playerPreferenceLabel(preference: PlayerPreference): String = when (preference) {
    PlayerPreference.INTERNAL -> stringResource(R.string.playback_player_internal)
    PlayerPreference.EXTERNAL -> stringResource(R.string.playback_player_external)
    PlayerPreference.ASK_EVERY_TIME -> stringResource(R.string.playback_player_ask)
}

@Composable
private fun internalEngineLabel(engine: InternalPlayerEngine): String = when (engine) {
    InternalPlayerEngine.EXOPLAYER -> stringResource(R.string.playback_engine_exoplayer)
    InternalPlayerEngine.MVP_PLAYER -> stringResource(R.string.playback_engine_mvplayer)
    InternalPlayerEngine.AUTO -> stringResource(R.string.playback_player_auto)
}

@Composable
internal fun PlayerPreferenceDialog(
    currentPreference: PlayerPreference,
    onPreferenceSelected: (PlayerPreference) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        SettingsPickerOption(PlayerPreference.INTERNAL, stringResource(R.string.playback_player_internal), stringResource(R.string.playback_player_internal_desc)),
        SettingsPickerOption(PlayerPreference.EXTERNAL, stringResource(R.string.playback_player_external), stringResource(R.string.playback_player_external_desc)),
        SettingsPickerOption(PlayerPreference.ASK_EVERY_TIME, stringResource(R.string.playback_player_ask), stringResource(R.string.playback_player_ask_desc))
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.playback_default_player),
        options = options,
        selectedValue = currentPreference,
        onOptionSelected = onPreferenceSelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 320.dp
    )
}

@Composable
internal fun InternalPlayerEngineDialog(
    currentEngine: InternalPlayerEngine,
    onEngineSelected: (InternalPlayerEngine) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        SettingsPickerOption(
            InternalPlayerEngine.EXOPLAYER,
            stringResource(R.string.playback_engine_exoplayer),
            stringResource(R.string.playback_engine_exoplayer_desc)
        ),
        SettingsPickerOption(
            InternalPlayerEngine.MVP_PLAYER,
            stringResource(R.string.playback_engine_mvplayer),
            stringResource(R.string.playback_engine_mvplayer_desc)
        ),
        SettingsPickerOption(
            InternalPlayerEngine.AUTO,
            stringResource(R.string.playback_player_auto),
            stringResource(R.string.playback_player_auto_desc)
        )
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.playback_internal_player_engine),
        options = options,
        selectedValue = currentEngine,
        onOptionSelected = onEngineSelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 320.dp
    )
}
