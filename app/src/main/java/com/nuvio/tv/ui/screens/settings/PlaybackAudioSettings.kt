package com.nuvio.tv.ui.screens.settings

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.data.local.AVAILABLE_SUBTITLE_LANGUAGES
import com.nuvio.tv.data.local.AudioLanguageOption
import com.nuvio.tv.data.local.AudioOutputChannels
import com.nuvio.tv.data.local.DeniedCodecHandling
import com.nuvio.tv.data.local.NightModeLevel
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.SurroundChannelTarget
import com.nuvio.tv.data.local.SurroundFormatMode
import com.nuvio.tv.data.local.displayName
import com.nuvio.tv.data.local.nightScheduleTimeChoices
import com.nuvio.tv.ui.screens.player.PlayerTunnelAvSyncPolicy
import com.nuvio.tv.ui.screens.player.TvArcAudioOutput
import com.nuvio.tv.ui.screens.player.nightModeLabelRes
import com.nuvio.tv.ui.screens.player.rememberNightScheduleTimeFormatter

/** Format names in learned rejection entries ("route::GROUP"), in passthrough settings order. */
internal fun learnedRejectionFormatLabels(entries: Set<String>): String {
    val groups = entries.mapNotNull { it.substringAfterLast("::", "").takeIf { group -> group.isNotEmpty() } }.toSet()
    return listOf("AC3" to "AC-3", "EAC3" to "E-AC-3", "TRUEHD" to "TrueHD", "DTS" to "DTS", "DTS_HD" to "DTS-HD")
        .filter { (group, _) -> group in groups }
        .joinToString(", ") { (_, label) -> label }
}

/** Sound types the player plays without the video tunnel: stored for this profile plus any found this run. */
internal fun rememberedTunnelStallClasses(settings: PlayerSettings): Set<String> =
    settings.tunnelDeadAudioClasses + PlayerTunnelAvSyncPolicy.deadAudioClasses

internal fun tunnelStallSubtitle(
    classes: Set<String>,
    remembered: (String) -> String,
    nothingRemembered: String
): String {
    val labels = PlayerTunnelAvSyncPolicy.memoLabels(classes)
    return if (labels.isEmpty()) nothingRemembered else remembered(labels.joinToString(", "))
}

@Composable
internal fun PlaybackAudioSection(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate,
    onOpenDialog: (PlaybackDialog) -> Unit
) {
    val enabled = settings.playerPreference != PlayerPreference.EXTERNAL
    val isExoEngine = settings.usesExoPlayerEngine
    val formatTime = rememberNightScheduleTimeFormatter()
    val schedule = settings.nightSchedule
    SettingsActionRow(
        title = stringResource(R.string.audio_night_mode_label),
        subtitle = stringResource(R.string.audio_night_mode_settings_sub),
        value = nightModeSummary(settings, formatTime),
        valueMaxLines = 2,
        enabled = enabled,
        onClick = { onOpenDialog(PlaybackDialog.NIGHT_MODE) }
    )
    if (schedule.enabled) {
        SettingsActionRow(
            title = stringResource(R.string.audio_night_schedule_level),
            subtitle = null,
            value = stringResource(nightModeLabelRes(schedule.level)),
            enabled = enabled,
            onClick = { onOpenDialog(PlaybackDialog.NIGHT_SCHEDULE_LEVEL) }
        )
        SettingsActionRow(
            title = stringResource(R.string.audio_night_schedule_from),
            subtitle = null,
            value = formatTime(schedule.fromMinute),
            enabled = enabled,
            onClick = { onOpenDialog(PlaybackDialog.NIGHT_SCHEDULE_FROM) }
        )
        SettingsActionRow(
            title = stringResource(R.string.audio_night_schedule_until),
            subtitle = null,
            value = formatTime(schedule.untilMinute),
            enabled = enabled,
            onClick = { onOpenDialog(PlaybackDialog.NIGHT_SCHEDULE_UNTIL) }
        )
    }
    SettingsActionRow(
        title = stringResource(R.string.audio_preferred_lang),
        subtitle = null,
        value = audioLanguageLabel(settings.preferredAudioLanguage),
        enabled = enabled,
        onClick = { onOpenDialog(PlaybackDialog.AUDIO_LANGUAGE) }
    )
    SettingsActionRow(
        title = stringResource(R.string.sub_secondary_lang),
        subtitle = null,
        value = secondaryAudioLanguageLabel(settings.secondaryPreferredAudioLanguage),
        enabled = enabled,
        onClick = { onOpenDialog(PlaybackDialog.SECONDARY_AUDIO_LANGUAGE) }
    )
    if (isExoEngine) {
        SettingsToggleRow(
            title = stringResource(R.string.audio_surround_tv_arc_soundbar),
            subtitle = stringResource(R.string.audio_surround_tv_arc_soundbar_sub),
            checked = settings.surroundTvArcSoundbar,
            onToggle = { onUpdate { setSurroundTvArcSoundbar(!settings.surroundTvArcSoundbar) } },
            enabled = enabled && settings.decoderPriority != 0
        )
    }
    SettingsActionRow(
        title = stringResource(R.string.sync_test_title),
        subtitle = stringResource(R.string.sync_test_row_sub),
        enabled = enabled,
        onClick = com.nuvio.tv.core.synctest.SyncTest::open
    )
    SettingsFoldRow(SettingsFold.MORE_AUDIO, changed = audioExtrasChanged(settings)) {
        SettingsNote(text = stringResource(R.string.audio_passthrough_info))
        if (isExoEngine) {
            SettingsToggleRow(
                title = stringResource(R.string.audio_skip_silence),
                subtitle = if (settings.effectiveTunnelingEnabled) {
                    stringResource(R.string.player_aspect_tunneling_unavailable)
                } else {
                    stringResource(R.string.audio_skip_silence_sub)
                },
                checked = settings.skipSilence,
                onToggle = { onUpdate { setSkipSilence(!settings.skipSilence) } },
                enabled = enabled && !settings.effectiveTunnelingEnabled
            )
        }
        if (isExoEngine) {
            SettingsNote(text = stringResource(R.string.audio_advanced_warning), tone = SettingsNoteTone.Warning)
            SettingsActionRow(
                title = stringResource(R.string.audio_decoder_priority),
                subtitle = null,
                value = decoderPriorityLabel(settings.decoderPriority),
                enabled = enabled,
                onClick = { onOpenDialog(PlaybackDialog.DECODER_PRIORITY) }
            )
            SettingsFoldRow(SettingsFold.FEWER_SPEAKERS, state = fewerSpeakersLabel(settings)) {
                SettingsToggleRow(
                    title = stringResource(R.string.audio_enable_downmix_title),
                    subtitle = stringResource(R.string.audio_enable_downmix_subtitle),
                    checked = settings.effectiveDownmixEnabled,
                    onToggle = { onUpdate { setDownmixEnabled(!settings.effectiveDownmixEnabled) } },
                    enabled = enabled && settings.decoderPriority != 0
                )
                if (settings.effectiveDownmixEnabled) {
                    SettingsActionRow(
                        title = stringResource(R.string.audio_number_of_channels),
                        subtitle = null,
                        value = settings.audioOutputChannels.displayLabel,
                        enabled = enabled,
                        onClick = { onOpenDialog(PlaybackDialog.AUDIO_OUTPUT_CHANNELS) }
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.audio_maintain_original_audio_on_downmix_title),
                        subtitle = stringResource(R.string.audio_maintain_original_audio_on_downmix_subtitle),
                        checked = settings.maintainOriginalAudioOnDownmix,
                        onToggle = { onUpdate { setMaintainOriginalAudioOnDownmix(!settings.maintainOriginalAudioOnDownmix) } },
                        enabled = enabled
                    )
                }
            }
            SettingsFoldRow(SettingsFold.SOUND_FORMATS, state = surroundFormatModeLabel(settings.surroundFormatMode)) {
                SettingsActionRow(
                    title = stringResource(R.string.audio_surround_format_mode),
                    subtitle = null,
                    value = surroundFormatModeLabel(settings.surroundFormatMode),
                    enabled = enabled,
                    onClick = { onOpenDialog(PlaybackDialog.SURROUND_FORMAT_MODE) }
                )
                if (settings.surroundFormatMode == SurroundFormatMode.MANUAL) {
                    val deviceOnly = settings.decoderPriority == 0
                    val switchesEnabled = enabled && !deviceOnly
                    SettingsToggleRow(
                        title = stringResource(R.string.audio_surround_allow_ac3),
                        subtitle = stringResource(R.string.audio_surround_allow_ac3_sub),
                        checked = settings.allowAc3Passthrough || deviceOnly,
                        onToggle = { onUpdate { setAllowAc3Passthrough(!settings.allowAc3Passthrough) } },
                        enabled = switchesEnabled
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.audio_surround_allow_eac3),
                        subtitle = stringResource(R.string.audio_surround_allow_eac3_sub),
                        checked = settings.allowEac3Passthrough || deviceOnly,
                        onToggle = { onUpdate { setAllowEac3Passthrough(!settings.allowEac3Passthrough) } },
                        enabled = switchesEnabled
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.audio_surround_allow_truehd),
                        subtitle = stringResource(R.string.audio_surround_allow_truehd_sub),
                        checked = settings.allowTruehdPassthrough || deviceOnly,
                        onToggle = { onUpdate { setAllowTruehdPassthrough(!settings.allowTruehdPassthrough) } },
                        enabled = switchesEnabled
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.audio_surround_allow_dts),
                        subtitle = stringResource(R.string.audio_surround_allow_dts_sub),
                        checked = settings.allowDtsPassthrough || deviceOnly,
                        onToggle = { onUpdate { setAllowDtsPassthrough(!settings.allowDtsPassthrough) } },
                        enabled = switchesEnabled
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.audio_surround_allow_dtshd),
                        subtitle = stringResource(R.string.audio_surround_allow_dtshd_sub),
                        checked = settings.allowDtshdPassthrough || deviceOnly,
                        onToggle = { onUpdate { setAllowDtshdPassthrough(!settings.allowDtshdPassthrough) } },
                        enabled = switchesEnabled
                    )
                    val transcodeDenied = settings.deniedCodecHandling == DeniedCodecHandling.TRANSCODE_AC3
                    SettingsToggleRow(
                        title = stringResource(R.string.audio_surround_transcode_denied),
                        subtitle = stringResource(R.string.audio_surround_transcode_denied_sub),
                        checked = transcodeDenied && !deviceOnly,
                        onToggle = { onUpdate { setTranscodeDeniedToAc3(!transcodeDenied) } },
                        enabled = switchesEnabled
                    )
                }
                SettingsActionRow(
                    title = stringResource(R.string.audio_surround_channel_target),
                    subtitle = null,
                    value = surroundChannelTargetLabel(settings.surroundChannelTarget),
                    enabled = enabled && settings.decoderPriority != 0,
                    onClick = { onOpenDialog(PlaybackDialog.SURROUND_CHANNEL_TARGET) }
                )
            }
            SettingsToggleRow(
                title = stringResource(R.string.audio_force_optical_passthrough),
                subtitle = stringResource(R.string.audio_force_optical_passthrough_sub),
                checked = settings.forceOpticalPassthrough && settings.decoderPriority != 0,
                onToggle = { onUpdate { setForceOpticalPassthrough(!settings.forceOpticalPassthrough) } },
                enabled = enabled && settings.decoderPriority != 0
            )
            TestSoundAgainFold(settings, enabled, onUpdate)
        }
    }
}

@Composable
private fun TestSoundAgainFold(settings: PlayerSettings, enabled: Boolean, onUpdate: PlaybackSettingsUpdate) =
    SettingsFoldRow(SettingsFold.TEST_SOUND_AGAIN) {
        val context = LocalContext.current
        val clearedMessage = stringResource(R.string.audio_forget_rejections_done)
        val nothingLearned = stringResource(R.string.audio_forget_rejections_none)
        val learnedFormats = learnedRejectionFormatLabels(settings.audioRejectionsConfirmed)
        val stallsClearedMessage = stringResource(R.string.audio_forget_tunnel_stalls_done)
        val nothingRemembered = stringResource(R.string.audio_forget_tunnel_stalls_none)
        var stallMemoCleared by remember { mutableStateOf(false) }
        val stallClasses = if (stallMemoCleared) settings.tunnelDeadAudioClasses else rememberedTunnelStallClasses(settings)
        SettingsActionRow(
            title = stringResource(R.string.audio_surround_reset_iec_probe),
            subtitle = stringResource(R.string.audio_surround_reset_iec_probe_sub),
            enabled = enabled && !settings.useSystemPassthrough,
            onClick = { onUpdate { resetIecPassthroughProbe() } }
        )
        SettingsActionRow(
            title = stringResource(R.string.audio_forget_rejections_title),
            subtitle = stringResource(R.string.audio_forget_rejections_sub),
            value = learnedFormats.ifEmpty { nothingLearned },
            trailingIcon = null,
            enabled = enabled && learnedFormats.isNotEmpty(),
            onClick = {
                onUpdate { forgetLearnedAudioRejections() }
                com.nuvio.tv.ui.components.ArcNotice.makeText(context, clearedMessage, Toast.LENGTH_SHORT).show()
            }
        )
        SettingsActionRow(
            title = stringResource(R.string.audio_forget_tunnel_stalls_title),
            subtitle = tunnelStallSubtitle(
                stallClasses,
                remembered = { formats -> context.getString(R.string.audio_forget_tunnel_stalls_sub, formats) },
                nothingRemembered = nothingRemembered
            ),
            trailingIcon = null,
            enabled = enabled && stallClasses.isNotEmpty(),
            onClick = {
                stallMemoCleared = true
                onUpdate { forgetTunnelStalls() }
                com.nuvio.tv.ui.components.ArcNotice.makeText(context, stallsClearedMessage, Toast.LENGTH_SHORT).show()
            }
        )
    }


@Composable
internal fun audioLanguageLabel(code: String): String = when (code) {
    AudioLanguageOption.DEFAULT -> stringResource(R.string.audio_lang_default)
    AudioLanguageOption.DEVICE -> stringResource(R.string.audio_lang_device)
    AudioLanguageOption.ORIGINAL -> stringResource(R.string.audio_lang_original)
    else -> AVAILABLE_SUBTITLE_LANGUAGES.find { it.code == code }?.displayName ?: code
}

@Composable
private fun secondaryAudioLanguageLabel(code: String?): String = when {
    code == null -> stringResource(R.string.sub_not_set)
    code.equals(AudioLanguageOption.ORIGINAL, ignoreCase = true) -> stringResource(R.string.audio_lang_original)
    else -> AVAILABLE_SUBTITLE_LANGUAGES.find { it.code == code }?.displayName ?: code
}

@Composable
internal fun decoderPriorityLabel(priority: Int): String = when (priority) {
    0 -> stringResource(R.string.audio_decoder_device_only)
    2 -> stringResource(R.string.audio_decoder_prefer_app)
    else -> stringResource(R.string.audio_decoder_prefer_device)
}

@Composable
internal fun surroundFormatModeLabel(mode: SurroundFormatMode): String = when (mode) {
    SurroundFormatMode.AUTO -> stringResource(R.string.audio_surround_mode_auto)
    SurroundFormatMode.MANUAL -> stringResource(R.string.audio_surround_mode_manual)
}

@Composable
internal fun dtsHdTvPassthroughLabel(tvPassthrough: Boolean): String = stringResource(
    if (tvPassthrough) R.string.audio_dtshd_tv_passthrough_tv else R.string.audio_dtshd_tv_passthrough_standard
)

@Composable
private fun surroundChannelTargetLabel(target: SurroundChannelTarget): String = when (target) {
    SurroundChannelTarget.AUTO -> stringResource(R.string.audio_surround_channel_auto)
    SurroundChannelTarget.CH_2_0 -> stringResource(R.string.audio_surround_channel_2_0)
    SurroundChannelTarget.CH_5_1 -> stringResource(R.string.audio_surround_channel_5_1)
    SurroundChannelTarget.CH_7_1 -> stringResource(R.string.audio_surround_channel_7_1)
}

@Composable
internal fun AudioSettingsDialogs(
    dialog: PlaybackDialog?,
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate,
    onDismiss: () -> Unit
) {
    when (dialog) {
        PlaybackDialog.AUDIO_LANGUAGE -> AudioLanguageSelectionDialog(
            selectedLanguage = settings.preferredAudioLanguage,
            onLanguageSelected = { language ->
                onUpdate { setPreferredAudioLanguage(language) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SECONDARY_AUDIO_LANGUAGE -> LanguageSelectionDialog(
            title = stringResource(R.string.sub_secondary_lang),
            selectedLanguage = settings.secondaryPreferredAudioLanguage,
            showNoneOption = true,
            extraOptions = listOf(
                AudioLanguageOption.ORIGINAL to stringResource(R.string.audio_lang_original)
            ),
            onLanguageSelected = { language ->
                onUpdate { setSecondaryPreferredAudioLanguage(language) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.NIGHT_MODE -> NightModeDialog(
            selectedLevel = settings.nightMode.takeUnless { settings.nightSchedule.enabled },
            onLevelSelected = { level ->
                onUpdate {
                    setNightScheduleEnabled(false)
                    setNightMode(level)
                }
                onDismiss()
            },
            onBetweenTimes = {
                if (!settings.nightSchedule.enabled) onUpdate {
                    setNightMode(NightModeLevel.OFF)
                    setNightScheduleEnabled(true)
                }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.NIGHT_SCHEDULE_LEVEL -> NightModeDialog(
            selectedLevel = settings.nightSchedule.level,
            includeOff = false,
            onLevelSelected = { level ->
                onUpdate { setNightScheduleLevel(level) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.NIGHT_SCHEDULE_FROM -> NightScheduleTimeDialog(
            title = stringResource(R.string.audio_night_schedule_from_title),
            selectedMinute = settings.nightSchedule.fromMinute,
            onMinuteSelected = { minute ->
                onUpdate { setNightScheduleFrom(minute) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.NIGHT_SCHEDULE_UNTIL -> NightScheduleTimeDialog(
            title = stringResource(R.string.audio_night_schedule_until_title),
            selectedMinute = settings.nightSchedule.untilMinute,
            onMinuteSelected = { minute ->
                onUpdate { setNightScheduleUntil(minute) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.AUDIO_OUTPUT_CHANNELS -> AudioOutputChannelsDialog(
            selectedChannels = settings.audioOutputChannels,
            onChannelsSelected = { channels ->
                onUpdate { setAudioOutputChannels(channels) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.DECODER_PRIORITY -> DecoderPriorityDialog(
            selectedPriority = settings.decoderPriority,
            onPrioritySelected = { priority ->
                onUpdate { setDecoderPriority(priority) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SURROUND_FORMAT_MODE -> SurroundFormatModeDialog(
            selectedMode = settings.surroundFormatMode,
            onModeSelected = { mode ->
                onUpdate { setSurroundFormatMode(mode) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SURROUND_CHANNEL_TARGET -> SurroundChannelTargetDialog(
            selectedTarget = settings.surroundChannelTarget,
            onTargetSelected = { target ->
                onUpdate { setSurroundChannelTarget(target) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.DTS_HD_TV_PASSTHROUGH -> SettingsSingleChoiceDialog(
            title = stringResource(R.string.audio_dtshd_tv_passthrough),
            subtitle = stringResource(R.string.audio_dtshd_tv_passthrough_sub),
            options = listOf(false, true).map { SettingsPickerOption(it, dtsHdTvPassthroughLabel(it)) },
            selectedValue = settings.dtsHdTvPassthrough,
            onOptionSelected = { tvPassthrough ->
                onUpdate { setDtsHdTvPassthrough(tvPassthrough) }
                onDismiss()
            },
            onDismiss = onDismiss,
            width = 460.dp,
            maxHeight = 320.dp
        )
        else -> Unit
    }
}

@Composable
private fun AudioOutputChannelsDialog(
    selectedChannels: AudioOutputChannels,
    onChannelsSelected: (AudioOutputChannels) -> Unit,
    onDismiss: () -> Unit
) {
    SettingsSingleChoiceDialog(
        title = stringResource(R.string.audio_number_of_channels),
        subtitle = stringResource(R.string.audio_number_of_channels_desc),
        options = AudioOutputChannels.entries.map { SettingsPickerOption(it, it.displayLabel) },
        selectedValue = selectedChannels,
        onOptionSelected = onChannelsSelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 420.dp
    )
}

@Composable
private fun AudioLanguageSelectionDialog(
    selectedLanguage: String,
    onLanguageSelected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val specialOptions = listOf(
        AudioLanguageOption.DEFAULT to stringResource(R.string.audio_lang_default),
        AudioLanguageOption.DEVICE to stringResource(R.string.audio_lang_device),
        AudioLanguageOption.ORIGINAL to stringResource(R.string.audio_lang_original)
    )
    val originalHint = stringResource(R.string.audio_lang_original_hint)
    val allOptions = specialOptions.map { (code, name) ->
        SettingsPickerOption(
            value = code,
            title = name,
            description = if (code == AudioLanguageOption.ORIGINAL) originalHint else null
        )
    } + AVAILABLE_SUBTITLE_LANGUAGES.sortedBy { it.displayName.lowercase() }.map {
        SettingsPickerOption(
            value = it.code,
            title = it.displayName,
            trailing = it.code.uppercase()
        )
    }

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.audio_preferred_lang),
        options = allOptions,
        selectedValue = selectedLanguage,
        onOptionSelected = onLanguageSelected,
        onDismiss = onDismiss,
        width = 400.dp,
        maxHeight = 320.dp
    )
}

@Composable
private fun SurroundFormatModeDialog(
    selectedMode: SurroundFormatMode,
    onModeSelected: (SurroundFormatMode) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        SettingsPickerOption(
            SurroundFormatMode.AUTO,
            stringResource(R.string.audio_surround_mode_auto),
            stringResource(R.string.audio_surround_mode_auto_desc)
        ),
        SettingsPickerOption(
            SurroundFormatMode.MANUAL,
            stringResource(R.string.audio_surround_mode_manual),
            stringResource(R.string.audio_surround_mode_manual_desc)
        )
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.audio_surround_format_mode),
        subtitle = stringResource(R.string.audio_surround_format_dialog_subtitle),
        options = options,
        selectedValue = selectedMode,
        onOptionSelected = onModeSelected,
        onDismiss = onDismiss,
        width = 460.dp,
        maxHeight = 320.dp
    )
}

@Composable
private fun NightModeDialog(
    selectedLevel: NightModeLevel?,
    onLevelSelected: (NightModeLevel) -> Unit,
    onDismiss: () -> Unit,
    includeOff: Boolean = true,
    /** Offers the two times as a choice of its own; null where only a level is asked for. */
    onBetweenTimes: (() -> Unit)? = null
) {
    val off = SettingsPickerOption<NightModeLevel?>(
        NightModeLevel.OFF,
        stringResource(R.string.audio_night_mode_off),
        stringResource(R.string.audio_night_mode_off_desc)
    )
    val levels = listOf(
        SettingsPickerOption<NightModeLevel?>(
            NightModeLevel.LIGHT,
            stringResource(R.string.audio_night_mode_light),
            stringResource(R.string.audio_night_mode_light_desc)
        ),
        SettingsPickerOption<NightModeLevel?>(
            NightModeLevel.MEDIUM,
            stringResource(R.string.audio_night_mode_medium),
            stringResource(R.string.audio_night_mode_medium_desc)
        ),
        SettingsPickerOption<NightModeLevel?>(
            NightModeLevel.STRONG,
            stringResource(R.string.audio_night_mode_strong),
            stringResource(R.string.audio_night_mode_strong_desc)
        )
    )
    val between = SettingsPickerOption<NightModeLevel?>(
        null, stringResource(R.string.settings_night_between), stringResource(R.string.settings_night_between_sub)
    )
    val options = listOfNotNull(off.takeIf { includeOff }) + levels + listOfNotNull(between.takeIf { onBetweenTimes != null })

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.audio_night_mode_label),
        subtitle = stringResource(R.string.audio_night_mode_dialog_subtitle),
        options = options,
        selectedValue = selectedLevel,
        onOptionSelected = { level -> if (level == null) onBetweenTimes?.invoke() else onLevelSelected(level) },
        onDismiss = onDismiss,
        width = 460.dp,
        maxHeight = 420.dp
    )
}

@Composable
private fun NightScheduleTimeDialog(
    title: String,
    selectedMinute: Int,
    onMinuteSelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val formatTime = rememberNightScheduleTimeFormatter()
    SettingsSingleChoiceDialog(
        title = title,
        subtitle = stringResource(R.string.audio_night_schedule_picker_sub),
        options = nightScheduleTimeChoices().map { SettingsPickerOption(it, formatTime(it)) },
        selectedValue = selectedMinute,
        onOptionSelected = onMinuteSelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 420.dp
    )
}

@Composable
private fun SurroundChannelTargetDialog(
    selectedTarget: SurroundChannelTarget,
    onTargetSelected: (SurroundChannelTarget) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        SettingsPickerOption(
            SurroundChannelTarget.AUTO,
            stringResource(R.string.audio_surround_channel_auto),
            stringResource(R.string.audio_surround_channel_auto_desc)
        ),
        SettingsPickerOption(
            SurroundChannelTarget.CH_2_0,
            stringResource(R.string.audio_surround_channel_2_0),
            stringResource(R.string.audio_surround_channel_2_0_desc)
        ),
        SettingsPickerOption(
            SurroundChannelTarget.CH_5_1,
            stringResource(R.string.audio_surround_channel_5_1),
            stringResource(R.string.audio_surround_channel_5_1_desc)
        ),
        SettingsPickerOption(
            SurroundChannelTarget.CH_7_1,
            stringResource(R.string.audio_surround_channel_7_1),
            stringResource(R.string.audio_surround_channel_7_1_desc)
        )
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.audio_surround_channel_target),
        subtitle = stringResource(R.string.audio_surround_channel_target_dialog_subtitle),
        options = options,
        selectedValue = selectedTarget,
        onOptionSelected = onTargetSelected,
        onDismiss = onDismiss,
        width = 460.dp,
        maxHeight = 420.dp
    )
}

@Composable
internal fun DecoderPriorityDialog(
    selectedPriority: Int,
    onPrioritySelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        SettingsPickerOption(0, stringResource(R.string.audio_decoder_device_only), stringResource(R.string.audio_decoder_device_only_desc)),
        SettingsPickerOption(1, stringResource(R.string.audio_decoder_prefer_device), stringResource(R.string.audio_decoder_prefer_device_desc)),
        SettingsPickerOption(2, stringResource(R.string.audio_decoder_prefer_app), stringResource(R.string.audio_decoder_prefer_app_desc))
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.audio_decoder_priority),
        subtitle = stringResource(R.string.audio_decoder_controls),
        options = options,
        selectedValue = selectedPriority,
        onOptionSelected = onPrioritySelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 320.dp
    )
}
