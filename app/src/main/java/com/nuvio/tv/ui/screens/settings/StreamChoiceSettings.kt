package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.formatcheck.FormatCheckSession
import com.nuvio.tv.core.streamrules.DeviceFacts
import com.nuvio.tv.core.streamrules.SoundSystem
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.data.local.AudioLanguageOption
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamChoiceSettings
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.streamchoice.ReasonText
import com.nuvio.tv.ui.streamchoice.SpeedCheck
import com.nuvio.tv.ui.streamchoice.StreamChoiceSettingsViewModel
import com.nuvio.tv.ui.streamchoice.TvFactsText
import com.nuvio.tv.ui.theme.NuvioTheme
import java.util.concurrent.TimeUnit

private enum class StreamChoiceDialog { STYLE, SOUND, START, CHECK_TV }

@Composable
internal fun listExtrasOff(viewModel: StreamChoiceSettingsViewModel = hiltViewModel()): Boolean {
    val choice by viewModel.settings.collectAsState()
    return choice.listExtras == false
}

@Composable
internal fun StreamListExtrasRow(viewModel: StreamChoiceSettingsViewModel = hiltViewModel()) {
    val choice by viewModel.settings.collectAsState()
    val on = choice.listExtras != false
    SettingsToggleRow(
        title = stringResource(R.string.stream_list_extras),
        subtitle = stringResource(R.string.stream_list_extras_sub),
        checked = on,
        onToggle = { viewModel.setListExtras(!on) }
    )
}

/** Under a viewing style, Best quality plays the top of the list; under Custom it keeps its own ranking. */
@Composable
internal fun bestQualityUnderStyle(viewModel: StreamChoiceSettingsViewModel = hiltViewModel()): String? {
    val choice by viewModel.settings.collectAsState()
    return if (choice.isCustomStyle()) null else stringResource(R.string.stream_choice_best_quality_sub)
}

/** "Your style" and the top of "Playing" on the Stream choice section. */
@Composable
internal fun StreamChoiceStyleRows(
    settings: PlayerSettings,
    onOpenDialog: (PlaybackDialog) -> Unit,
    viewModel: StreamChoiceSettingsViewModel = hiltViewModel()
) {
    val res = LocalContext.current.resources
    val choice by viewModel.settings.collectAsState()
    val facts by viewModel.facts.collectAsState()
    val checkedAt by viewModel.formatCheckAtMs.collectAsState()
    var dialog by rememberSaveable { mutableStateOf<StreamChoiceDialog?>(null) }
    val style = choice.style ?: ViewingStyle.CUSTOM

    SettingsSectionLabel(text = stringResource(R.string.stream_choice_section_style))
    SettingsActionRow(
        title = stringResource(R.string.stream_choice_style),
        subtitle = ReasonText.styleDescription(res, style),
        value = ReasonText.styleName(res, style),
        onClick = { dialog = StreamChoiceDialog.STYLE }
    )
    SettingsActionRow(
        title = stringResource(R.string.stream_choice_sound),
        subtitle = stringResource(R.string.stream_choice_sound_subtitle),
        value = soundValue(choice.sound, facts),
        valueMaxLines = 2,
        onClick = { dialog = StreamChoiceDialog.SOUND }
    )
    SettingsActionRow(
        title = stringResource(R.string.stream_choice_tv),
        subtitle = TvFactsText.rowSubtitle(res, facts, formatsChecked = checkedAt != null),
        value = checkedValue(checkedAt, speedTested = facts?.speedMbps != null),
        onClick = { dialog = StreamChoiceDialog.CHECK_TV }
    )
    if (style != ViewingStyle.CUSTOM) SettingsToggleRow(
        title = stringResource(R.string.stream_choice_within_speed),
        subtitle = stringResource(R.string.stream_choice_within_speed_sub),
        checked = choice.stayWithinSpeed,
        onToggle = { viewModel.setStayWithinSpeed(!choice.stayWithinSpeed) }
    )

    SettingsActionRow(
        title = stringResource(R.string.stream_choice_audio_language),
        subtitle = null,
        value = audioLanguageValue(settings),
        onClick = { onOpenDialog(PlaybackDialog.AUDIO_LANGUAGE) }
    )

    SettingsSectionLabel(text = stringResource(R.string.stream_choice_section_playing))

    when (dialog) {
        StreamChoiceDialog.STYLE -> ViewingStyleDialog(style, onChosen = { viewModel.setStyle(it); dialog = null }, onDismiss = { dialog = null })
        StreamChoiceDialog.SOUND -> SoundSystemDialog(choice.sound, facts, onChosen = { viewModel.setSound(it); dialog = null }, onDismiss = { dialog = null })
        StreamChoiceDialog.CHECK_TV -> CheckThisTvDialog(
            viewModel = viewModel,
            currentStyle = style,
            onUseStyle = { viewModel.setStyle(it); dialog = null },
            onChooseStyle = { dialog = StreamChoiceDialog.STYLE },
            onDismiss = { dialog = null }
        )
        else -> Unit
    }
}

/**
 * "Your add-ons". Today it holds Advanced rules (today's Quality rules); the add-on modes, Source priority and
 * Formats rows join it here.
 */
@Composable
internal fun StreamChoiceAddonRows(
    onOpenAdvancedRules: (() -> Unit)?,
    advancedRulesFocusRequester: FocusRequester?,
    viewModel: StreamChoiceSettingsViewModel = hiltViewModel()
) {
    val choice by viewModel.settings.collectAsState()
    if (onOpenAdvancedRules == null) return

    SettingsSectionLabel(text = stringResource(R.string.stream_choice_section_addons))
    val customOnly = choice.style != null && choice.style != ViewingStyle.CUSTOM
    val subtitle = stringResource(R.string.stream_choice_advanced_rules_subtitle).let {
        if (customOnly) it + " " + stringResource(R.string.stream_choice_advanced_rules_custom_only) else it
    }
    val pages = com.nuvio.tv.ui.screens.settings.streamchoice.LocalStreamChoicePages.current
    com.nuvio.tv.ui.screens.settings.streamchoice.SourcePriorityRow()
    com.nuvio.tv.ui.screens.settings.streamchoice.AggregatorModeRows()
    pages.openFormats?.let { openFormats ->
        com.nuvio.tv.ui.screens.settings.streamchoice.FormatsRow(
            onOpen = openFormats,
            modifier = if (pages.backFromFormats && advancedRulesFocusRequester != null) Modifier.focusRequester(advancedRulesFocusRequester) else Modifier
        )
    }
    SettingsActionRow(
        title = stringResource(R.string.stream_choice_advanced_rules),
        subtitle = subtitle,
        onClick = onOpenAdvancedRules,
        modifier = if (advancedRulesFocusRequester != null && !pages.backFromFormats) Modifier.focusRequester(advancedRulesFocusRequester) else Modifier
    )
}

@Composable
private fun ViewingStyleDialog(current: ViewingStyle, onChosen: (ViewingStyle) -> Unit, onDismiss: () -> Unit) {
    val res = LocalContext.current.resources
    SettingsSingleChoiceDialog(
        title = stringResource(R.string.stream_choice_style),
        subtitle = stringResource(R.string.stream_choice_style_dialog_subtitle),
        options = ReasonText.STYLES.map {
            SettingsPickerOption(
                it,
                stringResource(ReasonText.styleNameRes(it)),
                stringResource(ReasonText.styleDescriptionRes(it)),
                trailing = ReasonText.styleSize(res, it)
            )
        },
        selectedValue = current,
        onOptionSelected = onChosen,
        onDismiss = onDismiss,
        width = 560.dp,
        maxHeight = 420.dp
    )
}

@Composable
private fun SoundSystemDialog(current: SoundSystem, facts: DeviceFacts?, onChosen: (SoundSystem) -> Unit, onDismiss: () -> Unit) {
    val res = LocalContext.current.resources
    // The text under Automatic stays as it was on opening, also when the box reports its sound again meanwhile.
    val shown = remember { facts }
    SettingsSingleChoiceDialog(
        title = stringResource(R.string.stream_choice_sound),
        subtitle = stringResource(R.string.stream_choice_sound_dialog_subtitle),
        options = SoundSystem.entries.map {
            val description = if (it == SoundSystem.AUTOMATIC && shown?.known == true) {
                ReasonText.soundName(res, TvFactsText.automaticSound(shown))
            } else {
                stringResource(ReasonText.soundDescriptionRes(it))
            }
            SettingsPickerOption(it, stringResource(ReasonText.soundNameRes(it)), description)
        },
        selectedValue = current,
        onOptionSelected = onChosen,
        onDismiss = onDismiss,
        width = 520.dp,
        maxHeight = 400.dp
    )
}

/**
 * Check this TV: the five lines from the Format check, the screen and audio reports and a fresh speed test, then a
 * suggested style. It never changes auto play; only "Use" sets the style.
 */
@Composable
private fun CheckThisTvDialog(
    viewModel: StreamChoiceSettingsViewModel,
    currentStyle: ViewingStyle,
    onUseStyle: (ViewingStyle) -> Unit,
    onChooseStyle: () -> Unit,
    onDismiss: () -> Unit
) {
    val res = LocalContext.current.resources
    val facts by viewModel.facts.collectAsState()
    val probe by viewModel.probe.collectAsState()
    val checkedAt by viewModel.formatCheckAtMs.collectAsState()
    val speed by viewModel.speed.collectAsState()
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (speed == SpeedCheck.Idle) viewModel.runSpeedTest()
        primaryFocus.requestFocusAfterFrames()
    }
    val suggestion = TvFactsText.suggest(facts)
    val styleName = ReasonText.styleName(res, suggestion.style)
    val title = if (checkedAt != null || speed is SpeedCheck.Done) R.string.stream_check_result_title else R.string.stream_check_title
    val subtitle = when (speed) {
        SpeedCheck.Running -> stringResource(R.string.stream_check_running_speed)
        SpeedCheck.Failed -> stringResource(if (checkedAt != null) R.string.stream_check_speed_failed else R.string.stream_check_speed_failed_unchecked)
        else -> if (checkedAt != null) stringResource(R.string.stream_check_from_saved) else stringResource(R.string.stream_check_speed_intro)
    }
    NuvioDialog(onDismiss = onDismiss, title = stringResource(title), subtitle = subtitle, width = 620.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            TvFactsText.lines(res, facts, probe?.routeKey).forEach { line ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                    Text(
                        text = line.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary,
                        modifier = Modifier.width(150.dp)
                    )
                    Text(
                        text = line.value,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (facts?.lowMemory == true) {
                Text(
                    text = stringResource(R.string.stream_check_low_memory),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
        }
        Text(
            text = stringResource(
                if (suggestion.largeFilesMayBuffer) R.string.stream_check_suggested_buffer else R.string.stream_check_suggested,
                styleName
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.colors.TextPrimary
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            SettingsDialogActionButton(
                text = stringResource(
                    if (suggestion.style == currentStyle) R.string.stream_check_keep else R.string.stream_check_use,
                    styleName
                ),
                onClick = { onUseStyle(suggestion.style) },
                primary = true,
                modifier = Modifier.focusRequester(primaryFocus)
            )
            SettingsDialogActionButton(text = stringResource(R.string.stream_check_other), onClick = onChooseStyle)
            if (checkedAt == null) {
                SettingsDialogActionButton(
                    text = stringResource(R.string.stream_check_open_format_check),
                    onClick = { onDismiss(); FormatCheckSession.requestOpen() }
                )
            }
        }
    }
}

/** A profile that never picked a style is on Custom. */
internal fun StreamChoiceSettings.isCustomStyle(): Boolean = (style ?: ViewingStyle.CUSTOM) == ViewingStyle.CUSTOM

/** Sort sources belongs to the Custom style: with any other style the style itself orders the list. */
@Composable
internal fun SortSourcesRow(value: String, onClick: () -> Unit, viewModel: StreamChoiceSettingsViewModel = hiltViewModel()) {
    val choice by viewModel.settings.collectAsState()
    if (!choice.isCustomStyle()) return
    SettingsActionRow(
        title = stringResource(R.string.stream_sort_sources),
        subtitle = stringResource(R.string.stream_choice_sort_custom_subtitle),
        value = value,
        onClick = onClick
    )
}

@Composable
private fun soundValue(sound: SoundSystem, facts: DeviceFacts?): String {
    val res = LocalContext.current.resources
    if (sound != SoundSystem.AUTOMATIC || facts?.known != true) return ReasonText.soundName(res, sound)
    return stringResource(R.string.stream_choice_sound_automatic_value, ReasonText.soundName(res, TvFactsText.automaticSound(facts)))
}

@Composable
private fun checkedValue(atMs: Long?, speedTested: Boolean): String {
    atMs ?: return stringResource(if (speedTested) R.string.stream_choice_tv_formats_not_checked else R.string.stream_choice_tv_not_checked)
    val days = TimeUnit.MILLISECONDS.toDays((System.currentTimeMillis() - atMs).coerceAtLeast(0L)).toInt()
    return if (days == 0) stringResource(R.string.stream_choice_tv_checked_today)
    else pluralStringResource(R.plurals.stream_choice_tv_checked_days, days, days)
}

@Composable
private fun audioLanguageValue(settings: PlayerSettings): String {
    val first = audioLanguageLabel(settings.preferredAudioLanguage)
    val second = settings.secondaryPreferredAudioLanguage
        ?.takeIf { it.isNotBlank() && it != settings.preferredAudioLanguage }
        ?.let { audioLanguageLabel(it) }
    if (settings.preferredAudioLanguage == AudioLanguageOption.DEFAULT && second == null) {
        return stringResource(R.string.stream_choice_audio_language_none)
    }
    return if (second == null) first else stringResource(R.string.stream_choice_audio_language_then, first, second)
}
