@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.TrustedGroupEntry
import com.nuvio.tv.core.streamrules.TrustedLine
import com.nuvio.tv.core.streamrules.TrustedLines
import com.nuvio.tv.core.streamrules.TrustedSettings
import com.nuvio.tv.core.streamrules.Trait
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsDetailHeader
import com.nuvio.tv.ui.screens.settings.SettingsNote
import com.nuvio.tv.ui.screens.settings.SettingsPickerOption
import com.nuvio.tv.ui.screens.settings.SettingsSectionLabel
import com.nuvio.tv.ui.screens.settings.SettingsSingleChoiceDialog
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import com.nuvio.tv.ui.streamchoice.ReasonText
import com.nuvio.tv.ui.theme.NuvioTheme

/** Stream choice, Formats, Trusted release groups: which ready-made lists judge release groups, and the groups in them. */
@Composable
internal fun TrustedGroupsPage(
    style: ViewingStyle,
    settings: TrustedSettings,
    ownChoices: Map<Trait, Choice>,
    onEnabled: (Boolean) -> Unit,
    onTopGroupsFirst: (Boolean) -> Unit,
    onLineOff: (TrustedLine, Boolean) -> Unit,
    onLowQuality: (Choice?) -> Unit,
    onGroupChoice: (String, Choice?) -> Unit,
    initialFocusRequester: FocusRequester? = null
) {
    val states = TrustedLines.states(style, settings)
    var seeGroups by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<TrustedGroupEntry?>(null) }
    val ownFocus = remember { FocusRequester() }
    val firstFocus = initialFocusRequester ?: ownFocus
    LaunchedEffect(Unit) { firstFocus.requestFocusAfterFrames() }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsDetailHeader(title = stringResource(R.string.trusted_title), subtitle = stringResource(R.string.trusted_sub))
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = NuvioTheme.spacing.lg),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (style == ViewingStyle.CUSTOM) {
                item(key = "custom") { SettingsNote(text = stringResource(R.string.trusted_custom_note)) }
            }
            item(key = "lists") {
                FormatsPair(
                    start = {
                        SettingsToggleRow(
                            title = stringResource(R.string.trusted_title),
                            subtitle = stringResource(R.string.formats_trusted_groups_sub),
                            checked = settings.enabled,
                            onToggle = { onEnabled(!settings.enabled) },
                            modifier = Modifier.focusRequester(firstFocus),
                            titleMaxLines = 2
                        )
                        SettingsToggleRow(
                            title = stringResource(R.string.top_groups_first),
                            subtitle = stringResource(R.string.top_groups_first_sub),
                            checked = settings.topGroupsFirst,
                            onToggle = { onTopGroupsFirst(!settings.topGroupsFirst) },
                            enabled = settings.enabled && style != ViewingStyle.CUSTOM,
                            expandSubtitleOnFocus = true,
                            titleMaxLines = 2
                        )
                        SettingsSectionLabel(text = stringResource(R.string.trusted_lists_label))
                        val styleName = stringResource(ReasonText.styleNameRes(style))
                        states.forEach { state ->
                            val about = when (state.line) {
                                TrustedLine.ASIAN -> stringResource(R.string.trusted_asian_sub)
                                TrustedLine.ANIME -> stringResource(R.string.trusted_anime_sub)
                                TrustedLine.GOOD_SMALL_FILES -> stringResource(R.string.trusted_small_sub)
                                else -> stringResource(R.string.trusted_from_style, styleName)
                            }
                            SettingsActionRow(
                                title = stringResource(state.line.titleRes()),
                                subtitle = when {
                                    state.usedByStyle -> about
                                    state.line == TrustedLine.GOOD_SMALL_FILES -> stringResource(R.string.trusted_not_used, about)
                                    else -> stringResource(R.string.trusted_not_used_plain)
                                },
                                value = stringResource(if (state.on) R.string.trusted_on else R.string.trusted_off),
                                trailingIcon = null,
                                subtitleMaxLines = 2,
                                enabled = state.usedByStyle && settings.enabled,
                                onClick = { onLineOff(state.line, state.on) }
                            )
                        }
                    },
                    end = {
                        SettingsSectionLabel(text = stringResource(R.string.trusted_low_label))
                        SettingsActionRow(
                            title = stringResource(R.string.trusted_low),
                            subtitle = stringResource(R.string.trusted_low_sub),
                            value = stringResource(lowQualityRes(settings.lowQuality)),
                            trailingIcon = null,
                            titleMaxLines = 2,
                            enabled = settings.enabled,
                            onClick = { onLowQuality(TrustedLines.nextLowQuality(settings.lowQuality)) }
                        )
                        SettingsActionRow(
                            title = stringResource(R.string.trusted_see),
                            subtitle = stringResource(R.string.trusted_see_sub),
                            onClick = { seeGroups = true }
                        )
                        Text(
                            text = stringResource(R.string.trusted_footer),
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.TextTertiary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                )
            }
        }
    }

    if (seeGroups) {
        val entries = TrustedLines.groups(states)
        val low = TrustedLines.LOW_QUALITY_GROUPS
        val options = entries.map { entry ->
            SettingsPickerOption(
                value = entry.name,
                title = entry.name,
                description = tierText(entry),
                trailing = ownChoices[Trait.Group(entry.name)]?.let { stringResource(it.labelRes()) }
            )
        } + low.map { name ->
            SettingsPickerOption(
                value = name,
                title = name,
                description = stringResource(R.string.trusted_low_group),
                trailing = ownChoices[Trait.Group(name)]?.let { stringResource(it.labelRes()) }
            )
        }
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.trusted_see_title),
            subtitle = stringResource(R.string.trusted_see_dialog_sub),
            options = options,
            selectedValue = "",
            onOptionSelected = { name ->
                picked = entries.firstOrNull { it.name == name } ?: TrustedGroupEntry(name, TrustedLine.WEB, com.nuvio.tv.core.streamrules.TrustedList.WEB, 0)
                seeGroups = false
            },
            onDismiss = { seeGroups = false },
            width = 560.dp,
            maxHeight = 440.dp
        )
    }
    picked?.let { entry ->
        val current = ownChoices[Trait.Group(entry.name)]
        val options = listOf(
            SettingsPickerOption<Choice?>(Choice.PREFER, stringResource(R.string.formats_choice_prefer)),
            SettingsPickerOption<Choice?>(Choice.NEVER, stringResource(R.string.formats_choice_never)),
            SettingsPickerOption<Choice?>(null, stringResource(R.string.trusted_group_back))
        )
        SettingsSingleChoiceDialog(
            title = entry.name,
            subtitle = if (entry.tier > 0) tierText(entry) else stringResource(R.string.trusted_low_group),
            options = options,
            selectedValue = current,
            onOptionSelected = { choice ->
                onGroupChoice(entry.name, choice)
                picked = null
                seeGroups = true
            },
            onDismiss = { picked = null; seeGroups = true },
            width = 480.dp
        )
    }
}

@StringRes
private fun TrustedLine.titleRes(): Int = when (this) {
    TrustedLine.REMUX -> R.string.trusted_line_remux
    TrustedLine.UHD_BLURAY -> R.string.trusted_line_uhd
    TrustedLine.HD_BLURAY -> R.string.trusted_line_hd
    TrustedLine.WEB -> R.string.trusted_line_web
    TrustedLine.ASIAN -> R.string.trusted_line_asian
    TrustedLine.ANIME -> R.string.trusted_line_anime
    TrustedLine.GOOD_SMALL_FILES -> R.string.trusted_line_small
}

@Composable
private fun tierText(entry: TrustedGroupEntry): String =
    ReasonText.trustedListText(LocalContext.current.resources, entry.list, entry.tier)
        .replaceFirstChar { it.titlecase(java.util.Locale.getDefault()) }

@StringRes
private fun lowQualityRes(choice: Choice?): Int = when (choice) {
    Choice.NEVER -> R.string.trusted_low_hide
    Choice.DONT_MIND -> R.string.trusted_low_dont_mind
    else -> R.string.trusted_low_push
}
