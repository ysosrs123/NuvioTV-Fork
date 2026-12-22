package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.AggregatorMode
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.FormatChoices
import com.nuvio.tv.core.streamrules.FormatLine
import com.nuvio.tv.core.streamrules.FormatsCompiler
import com.nuvio.tv.core.streamrules.SourcePriorityOrder
import com.nuvio.tv.core.streamrules.StartSpeed
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsPickerOption
import com.nuvio.tv.ui.screens.settings.SettingsSingleChoiceDialog

/*
 * Rows for the Stream choice page. Each opens its own dialog, except Formats, which is a page of its own and
 * opens through the caller.
 */

@Composable
fun FormatsRow(onOpen: () -> Unit, modifier: Modifier = Modifier, viewModel: StreamFormatsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val never = FormatLine.entries
        .filter { FormatChoices.lineChoice(it, state.style, state.formats) == Choice.NEVER }
        .take(2)
        .map { stringResource(it.titleRes()) }
    SettingsActionRow(
        title = stringResource(R.string.formats_row),
        subtitle = stringResource(R.string.formats_row_sub),
        value = if (never.isEmpty()) stringResource(R.string.formats_row_value_none)
            else stringResource(R.string.formats_row_value_never, never.joinToString(", ")),
        onClick = onOpen,
        modifier = modifier
    )
}

@Composable
fun StartSpeedRow(modifier: Modifier = Modifier, viewModel: StreamFormatsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsActionRow(
        title = stringResource(R.string.start_row),
        subtitle = stringResource(state.start.descriptionRes()),
        value = stringResource(state.start.titleRes()),
        onClick = { open = true },
        modifier = modifier
    )
    if (open) {
        val options = StartSpeed.entries.map {
            SettingsPickerOption<StartSpeed?>(value = it, title = stringResource(it.titleRes()), description = stringResource(it.descriptionRes()))
        }
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.start_title),
            subtitle = stringResource(R.string.start_dialog_sub),
            options = options,
            selectedValue = state.start,
            onOptionSelected = { speed -> speed?.let(viewModel::setStart); open = false },
            onDismiss = { open = false },
            width = 560.dp
        )
    }
}

/** One row per add-on that sorts for itself, named after the add-on. */
@Composable
fun AggregatorModeRows(viewModel: StreamFormatsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var openFor by rememberSaveable { mutableStateOf<String?>(null) }
    state.aggregatorAddons.forEach { addon ->
        val mode = FormatsCompiler.aggregatorMode(addon, addon in state.recognised, state.formats.aggregators)
        SettingsActionRow(
            title = addon,
            subtitle = stringResource(mode.descriptionRes()),
            value = stringResource(mode.titleRes()),
            onClick = { openFor = addon }
        )
    }
    val addon = state.aggregatorAddons.firstOrNull { it == openFor } ?: return
    val options = AggregatorMode.entries.map {
        SettingsPickerOption(value = it, title = stringResource(it.titleRes()), description = stringResource(it.descriptionRes()))
    }
    SettingsSingleChoiceDialog(
        title = addon,
        subtitle = stringResource(R.string.addon_mode_dialog_sub, addon),
        options = options,
        selectedValue = FormatsCompiler.aggregatorMode(addon, addon in state.recognised, state.formats.aggregators),
        onOptionSelected = { viewModel.setAggregatorMode(addon, it); openFor = null },
        onDismiss = { openFor = null },
        width = 560.dp
    )
}

@Composable
fun SourcePriorityRow(modifier: Modifier = Modifier, viewModel: StreamFormatsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    val saved = state.formats.sourcePriority
    val value = when {
        saved == null -> stringResource(R.string.source_priority_today)
        saved.byKind -> stringResource(R.string.source_priority_first, stringResource(SourcePriorityOrder.kindLines(saved).first().groupRes()))
        else -> {
            val first = SourcePriorityOrder.lines(saved, state.sources.map { it.key }).firstOrNull()
            val label = state.sources.firstOrNull { it.key == first }?.label
            if (label != null) stringResource(R.string.source_priority_first, label) else stringResource(R.string.source_priority_today)
        }
    }
    SettingsActionRow(
        title = stringResource(R.string.source_priority_row),
        subtitle = stringResource(R.string.source_priority_row_sub),
        value = value,
        onClick = { open = true },
        modifier = modifier
    )
    if (open) {
        SourcePriorityDialog(
            sources = state.sources,
            saved = saved,
            onSave = viewModel::setSourcePriority,
            onDismiss = { open = false }
        )
    }
}

/** How the Stream choice rows reach their own pages: Settings fills this in where it shows Playback. */
class StreamChoicePages(val openFormats: (() -> Unit)? = null, val backFromFormats: Boolean = false)

val LocalStreamChoicePages = staticCompositionLocalOf { StreamChoicePages() }
