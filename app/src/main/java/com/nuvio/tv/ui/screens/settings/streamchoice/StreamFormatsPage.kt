@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.FormatChoices
import com.nuvio.tv.core.streamrules.FormatLine
import com.nuvio.tv.core.streamrules.FormatSection
import com.nuvio.tv.core.streamrules.FormatVerdicts
import com.nuvio.tv.core.streamrules.FormatsCompiler
import com.nuvio.tv.core.streamrules.GroupsAndWords
import com.nuvio.tv.core.streamrules.Trait
import com.nuvio.tv.core.streamrules.TvHandling
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsDetailHeader
import com.nuvio.tv.ui.screens.settings.SettingsGroupCard
import com.nuvio.tv.ui.screens.settings.SettingsNote
import com.nuvio.tv.ui.screens.settings.SettingsSectionLabel
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance

/** Stream choice, Formats: video, sound, picture, file, release groups and words, two groups side by side in Arc, one column in Original. */
@Composable
fun StreamFormatsPage(
    initialFocusRequester: FocusRequester? = null,
    /** The rows are about to be swapped for another page's: the settings frame carries the focus over. */
    onPageSwap: () -> Unit = {},
    viewModel: StreamFormatsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var dialog by rememberSaveable { mutableStateOf<FormatsDialog?>(null) }
    var removing by remember { mutableStateOf<Trait?>(null) }
    var trustedOpen by rememberSaveable { mutableStateOf(false) }
    var backFromTrusted by remember { mutableStateOf(false) }
    val trustedRowFocus = remember { FocusRequester() }
    var trustedRowHadFocus by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    if (trustedOpen) {
        BackHandler {
            backFromTrusted = true
            trustedRowHadFocus = false
            trustedOpen = false
            onPageSwap()
        }
        TrustedGroupsPage(
            style = state.style,
            settings = state.trusted,
            ownChoices = state.formats.choices,
            onEnabled = viewModel::setTrustedEnabled,
            onTopGroupsFirst = viewModel::setTopGroupsFirst,
            onLineOff = viewModel::setTrustedLineOff,
            onLowQuality = viewModel::setLowQualityGroups,
            onGroupChoice = viewModel::setGroupChoice,
            initialFocusRequester = initialFocusRequester
        )
        return
    }

    LaunchedEffect(initialFocusRequester) {
        if (!backFromTrusted) {
            initialFocusRequester?.let { runCatching { it.requestFocus() } }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsDetailHeader(
            title = stringResource(R.string.formats_title),
            subtitle = stringResource(R.string.formats_sub)
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = NuvioTheme.spacing.lg),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (state.style == ViewingStyle.CUSTOM) {
                item(key = "custom_note") { SettingsNote(text = stringResource(R.string.formats_custom_note)) }
            }
            item(key = "video_sound") {
                FormatsPair(
                    start = { FormatSectionLines(FormatSection.VIDEO, state, viewModel, initialFocusRequester.takeIf { !backFromTrusted }) },
                    end = { FormatSectionLines(FormatSection.SOUND, state, viewModel, null) }
                )
            }
            item(key = "picture_file") {
                FormatsPair(
                    start = { FormatSectionLines(FormatSection.PICTURE, state, viewModel, null) },
                    end = {
                        FormatSectionLines(FormatSection.FILE, state, viewModel, null)
                        SettingsToggleRow(
                            title = stringResource(R.string.formats_safety),
                            subtitle = stringResource(R.string.formats_safety_sub),
                            checked = state.formats.safetyNever,
                            onToggle = { viewModel.setSafetyNever(!state.formats.safetyNever) },
                            titleMaxLines = 2
                        )
                    }
                )
            }
            item(key = "groups_words") {
                FormatsPair(
                    start = {
                        GroupLines(
                            state = state,
                            viewModel = viewModel,
                            onTrusted = {
                                trustedOpen = true
                                onPageSwap()
                            },
                            // Back from its page the row takes the frame's focus, until the viewer moves on.
                            trustedFocus = initialFocusRequester.takeIf { backFromTrusted } ?: trustedRowFocus,
                            onTrustedFocus = { focused ->
                                if (focused) trustedRowHadFocus = true
                                else if (trustedRowHadFocus) backFromTrusted = false
                            },
                            onAdd = { dialog = FormatsDialog.ADD_GROUP },
                            onRemove = { removing = it }
                        )
                    },
                    end = {
                        WordLines(
                            state = state,
                            viewModel = viewModel,
                            onAdd = { dialog = FormatsDialog.ADD_WORD },
                            onExpert = { dialog = FormatsDialog.EXPERT },
                            onRemove = { removing = it }
                        )
                    }
                )
            }
        }
    }

    when (dialog) {
        FormatsDialog.ADD_GROUP -> AddGroupDialog(
            groups = GroupsAndWords.groupsToAdd(state.recent, state.formats),
            onPick = { group -> viewModel.addTrait(Trait.Group(group), Choice.PREFER); dialog = null },
            onDismiss = { dialog = null }
        )
        FormatsDialog.ADD_WORD -> AddWordDialog(
            onAdd = { word -> viewModel.addTrait(Trait.Word(word), Choice.PREFER); dialog = null },
            onDismiss = { dialog = null }
        )
        FormatsDialog.EXPERT -> ExpertPatternsDialog(
            patterns = state.formats.expertPatterns,
            onChange = viewModel::setExpertPatterns,
            onDismiss = { dialog = null }
        )
        null -> Unit
    }
    removing?.let { trait ->
        RemoveTraitDialog(
            name = (trait as? Trait.Group)?.name ?: (trait as? Trait.Word)?.text.orEmpty(),
            onRemove = { viewModel.removeTrait(trait); removing = null },
            onDismiss = { removing = null }
        )
    }
}

internal enum class FormatsDialog { ADD_GROUP, ADD_WORD, EXPERT }

@Composable
internal fun FormatsPair(start: @Composable ColumnScope.() -> Unit, end: @Composable ColumnScope.() -> Unit) {
    if (LocalV2Appearance.current == null) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SettingsGroupCard(content = start)
            SettingsGroupCard(content = end)
        }
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(Modifier.weight(1f)) { SettingsGroupCard(content = start) }
        Box(Modifier.weight(1f)) { SettingsGroupCard(content = end) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    SettingsSectionLabel(text = text)
}

@Composable
private fun ColumnScope.FormatSectionLines(
    section: FormatSection,
    state: StreamFormatsUiState,
    viewModel: StreamFormatsViewModel,
    firstRowFocus: FocusRequester?
) {
    SectionLabel(stringResource(section.titleRes()))
    FormatLine.of(section).forEachIndexed { index, line ->
        val verdict = FormatVerdicts.of(line, state.device)
        val locked = line.isSafety && state.formats.safetyNever && state.style != ViewingStyle.CUSTOM
        val choice = FormatChoices.lineChoice(line, state.style, state.formats)
        val allowed = if (locked) emptyList() else verdict.allowed
        val own = line.traits.any { it in state.formats.choices } && !locked
        SettingsActionRow(
            title = stringResource(line.titleRes()),
            subtitle = if (own && state.style != ViewingStyle.CUSTOM) stringResource(R.string.formats_back_to_style) else formatLineSubtitle(line, verdict),
            value = stringResource(lineValueRes(choice, verdict)),
            valueColor = if (choice == Choice.NEVER || choice == Choice.MUST) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            trailingIcon = null,
            titleMaxLines = 2,
            subtitleMaxLines = 2,
            enabled = verdict.handling != TvHandling.HIDDEN_FOR_TV,
            onClick = {
                FormatChoices.next(choice, allowed)?.let { viewModel.setChoice(line.traits, it) }
            },
            modifier = (if (index == 0 && firstRowFocus != null) Modifier.focusRequester(firstRowFocus) else Modifier)
                .then(if (own) Modifier.onLongPressOk { viewModel.backToStyle(line.traits) } else Modifier)
        )
    }
}

@Composable
private fun ColumnScope.GroupLines(
    state: StreamFormatsUiState,
    viewModel: StreamFormatsViewModel,
    onTrusted: () -> Unit,
    trustedFocus: FocusRequester,
    onTrustedFocus: (Boolean) -> Unit,
    onAdd: () -> Unit,
    onRemove: (Trait) -> Unit
) {
    SectionLabel(stringResource(R.string.formats_section_groups))
    SettingsActionRow(
        title = stringResource(R.string.formats_trusted_groups),
        subtitle = stringResource(R.string.formats_trusted_groups_sub),
        value = stringResource(if (state.trusted.enabled) R.string.trusted_on else R.string.trusted_off),
        onClick = onTrusted,
        titleMaxLines = 2,
        modifier = Modifier.focusRequester(trustedFocus).onFocusChanged { onTrustedFocus(it.isFocused) }
    )
    val seen = state.recent.groups.associate { it.first.lowercase() to it.second }
    GroupsAndWords.ownGroups(state.formats).forEach { group ->
        val trait = Trait.Group(group)
        val choice = FormatChoices.traitsChoice(listOf(trait), state.style, state.formats)
        val count = seen[group.lowercase()]
        TraitLine(
            title = group,
            subtitle = if (count != null) pluralStringResource(R.plurals.formats_group_seen, count, count)
                else stringResource(R.string.formats_group_own_sub),
            choice = choice,
            onStep = { viewModel.addTrait(trait, it) },
            onRemove = { onRemove(trait) }
        )
    }
    val unknown = FormatChoices.traitsChoice(listOf(Trait.UnknownGroup), state.style, state.formats)
    TraitLine(
        title = stringResource(R.string.formats_unknown_groups),
        subtitle = stringResource(R.string.formats_unknown_groups_sub),
        choice = unknown,
        onStep = { viewModel.setChoice(listOf(Trait.UnknownGroup), it) },
        onRemove = null
    )
    SettingsActionRow(
        title = stringResource(R.string.formats_add_group),
        subtitle = stringResource(R.string.formats_add_group_sub),
        onClick = onAdd
    )
}

@Composable
private fun ColumnScope.WordLines(
    state: StreamFormatsUiState,
    viewModel: StreamFormatsViewModel,
    onAdd: () -> Unit,
    onExpert: () -> Unit,
    onRemove: (Trait) -> Unit
) {
    SectionLabel(stringResource(R.string.formats_section_words))
    val names = state.recent.lastNames
    SUGGESTED_WORD_TEXT.forEach { (words, text) ->
        val traits = words.map { Trait.Word(it) }
        WordLine(
            title = stringResource(text.first),
            about = stringResource(text.second),
            words = words,
            names = names,
            choice = FormatChoices.traitsChoice(traits, state.style, state.formats),
            onStep = { viewModel.setChoice(traits, it) },
            onRemove = null
        )
    }
    GroupsAndWords.ownWords(state.formats).forEach { word ->
        val trait = Trait.Word(word)
        WordLine(
            title = word,
            about = null,
            words = listOf(word),
            names = names,
            choice = FormatChoices.traitsChoice(listOf(trait), state.style, state.formats),
            onStep = { viewModel.addTrait(trait, it) },
            onRemove = { onRemove(trait) }
        )
    }
    SettingsActionRow(
        title = stringResource(R.string.formats_add_word),
        subtitle = stringResource(R.string.formats_add_word_sub),
        onClick = onAdd
    )
    SettingsActionRow(
        title = stringResource(R.string.formats_expert),
        subtitle = if (state.formats.expertPatterns.isEmpty()) stringResource(R.string.formats_expert_sub)
            else state.formats.expertPatterns.keys.joinToString("  ·  "),
        subtitleMaxLines = 1,
        onClick = onExpert
    )
}

private val SUGGESTED_WORD_TEXT: List<Pair<List<String>, Pair<Int, Int>>> = GroupsAndWords.SUGGESTED_WORDS.map { words ->
    words to when (words.first()) {
        "REPACK" -> R.string.formats_word_repack to R.string.formats_word_repack_sub
        "DUBBED" -> R.string.formats_word_dubbed to R.string.formats_word_dubbed_sub
        "MULTi" -> R.string.formats_word_multi to R.string.formats_word_multi_sub
        "Criterion" -> R.string.formats_word_criterion to R.string.formats_word_criterion_sub
        "Remastered" -> R.string.formats_word_remastered to R.string.formats_word_remastered_sub
        "Open Matte" -> R.string.formats_word_open_matte to R.string.formats_word_open_matte_sub
        else -> R.string.formats_word_lq to R.string.formats_word_lq_sub
    }
}

@Composable
private fun WordLine(
    title: String,
    about: String?,
    words: List<String>,
    names: List<String>,
    choice: Choice,
    onStep: (Choice) -> Unit,
    onRemove: (() -> Unit)?
) {
    val matches = if (names.isEmpty()) null
        else stringResource(R.string.formats_word_matches, GroupsAndWords.matchCount(words, names), names.size)
    TraitLine(
        title = title,
        subtitle = when {
            about != null && matches != null -> stringResource(R.string.formats_note_join, about, matches)
            else -> about ?: matches ?: stringResource(R.string.formats_word_no_list)
        },
        choice = choice,
        onStep = onStep,
        onRemove = onRemove
    )
}

/** A group or word line: OK steps through the four choices, long press offers to remove it. */
@Composable
private fun TraitLine(
    title: String,
    subtitle: String,
    choice: Choice,
    onStep: (Choice) -> Unit,
    onRemove: (() -> Unit)?
) {
    SettingsActionRow(
        title = title,
        subtitle = subtitle,
        value = stringResource(choice.labelRes()),
        valueColor = if (choice == Choice.NEVER || choice == Choice.MUST) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
        trailingIcon = null,
        titleMaxLines = 2,
        subtitleMaxLines = 2,
        onClick = { FormatChoices.next(choice)?.let(onStep) },
        modifier = if (onRemove != null) Modifier.onLongPressOk(onRemove) else Modifier
    )
}
