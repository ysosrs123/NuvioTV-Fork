package com.nuvio.tv.ui.screens.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.scout.ask.MicButton
import com.nuvio.tv.ui.screens.scout.ask.rememberAskVoice
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.screens.settings.settingsPickerRow
import com.nuvio.tv.ui.screens.settings.settingsPickerRowBorder
import com.nuvio.tv.ui.screens.settings.settingsPickerRowColors
import com.nuvio.tv.ui.screens.settings.settingsPickerText
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcLook

@Composable
private fun groupTitle(group: FilterGroup): String = stringResource(
    when (group) {
        FilterGroup.QUICK -> R.string.stream_list_group_quick
        FilterGroup.LANGUAGE -> R.string.stream_choice_audio_language
        FilterGroup.PICTURE -> R.string.stream_list_group_picture
        FilterGroup.SOURCE -> R.string.stream_list_group_source
        FilterGroup.SOUND -> R.string.stream_list_group_sound
        FilterGroup.VIDEO -> R.string.stream_list_group_video
    }
)

@Composable
private fun keyTitle(key: FilterKey): String = stringResource(
    when (key) {
        FilterKey.READY -> R.string.stream_list_key_ready
        FilterKey.IMAX -> R.string.stream_filter_imax
        FilterKey.MULTI_AUDIO -> R.string.stream_filter_multi_audio
        FilterKey.DUBBED -> R.string.stream_filter_dubbed
        FilterKey.DV_ONLY -> R.string.stream_list_key_dv_only
        FilterKey.DV_HDR10 -> R.string.stream_list_key_dv_hdr10
        FilterKey.HDR10_PLUS -> R.string.stream_list_key_hdr10_plus
        FilterKey.HDR10 -> R.string.stream_list_key_hdr10
        FilterKey.SDR -> R.string.stream_list_key_sdr
        FilterKey.REMUX -> R.string.stream_list_key_remux
        FilterKey.BLURAY -> R.string.stream_list_key_bluray
        FilterKey.WEB_DL -> R.string.stream_list_key_web_dl
        FilterKey.ATMOS -> R.string.stream_list_key_atmos
        FilterKey.TRUEHD -> R.string.stream_list_key_truehd
        FilterKey.DTS_X -> R.string.stream_list_key_dts_x
        FilterKey.DTS_HD_MA -> R.string.stream_list_key_dts_hd_ma
        FilterKey.DTS -> R.string.stream_list_key_dts
        FilterKey.DOLBY_DIGITAL -> R.string.stream_list_key_dolby_digital
        FilterKey.HEVC -> R.string.stream_list_key_hevc
        FilterKey.H264 -> R.string.stream_list_key_h264
        FilterKey.AV1 -> R.string.stream_list_key_av1
        FilterKey.VC1 -> R.string.stream_list_key_vc1
        FilterKey.VP9 -> R.string.stream_list_key_vp9
        FilterKey.HI10P -> R.string.stream_list_key_hi10p
    }
)

@Composable
private fun stateText(state: FilterState): String = stringResource(
    when (state) {
        FilterState.SHOW -> R.string.stream_list_filter_show
        FilterState.ONLY -> R.string.stream_list_filter_only
        FilterState.HIDE -> R.string.stream_list_filter_hide
    }
)

/** One line of the panel and its pop-ups. [set] draws it as chosen, [opens] with an arrow for a pop-up of its own. */
@Composable
private fun PanelRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    set: Boolean = false,
    dim: Boolean = false,
    opens: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .settingsPickerRow(focused, set)
            .semantics { role = Role.Button },
        colors = settingsPickerRowColors(set),
        border = settingsPickerRowBorder(),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        scale = CardDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = title.contentTextDirection()),
                    color = settingsPickerText(if (dim) NuvioTheme.colors.TextSecondary else NuvioTheme.colors.TextPrimary, focused),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (count != null) Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = settingsPickerText(NuvioTheme.colors.TextSecondary, focused)
                )
            }
            if (value.isNotEmpty()) Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (set) FontWeight.SemiBold else FontWeight.Medium,
                    textDirection = value.contentTextDirection()
                ),
                color = settingsPickerText(if (set) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextSecondary, focused, if (set && arcLook() != ArcLook.PURE_BLACK) NuvioTheme.colors.Secondary else null),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp)
            )
            if (opens) Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = settingsPickerText(NuvioTheme.colors.TextSecondary, focused),
                modifier = Modifier.size(NuvioTheme.spacing.lg)
            )
        }
    }
}

@Composable
private fun PanelLabel(text: String) = Text(
    text = text.uppercase(),
    style = MaterialTheme.typography.labelSmall,
    color = NuvioTheme.extendedColors.textTertiary,
    modifier = Modifier.padding(start = NuvioTheme.spacing.md, end = NuvioTheme.spacing.md, top = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.xxs)
)

@Composable
private fun shownOfTotal(view: StreamListView): String = stringResource(R.string.stream_list_filter_subtitle, view.matched, view.total)

private enum class FilterPopup { GROUPS, WORD }

internal class StreamFilterActions(
    val cycle: (FilterKey) -> Unit,
    val cycleGroup: (String) -> Unit,
    val clearGroups: () -> Unit,
    val findWord: (String) -> Unit,
    val rememberWord: (String) -> Unit,
    val clear: () -> Unit
)

@Composable
internal fun StreamFilterDialog(
    view: StreamListView,
    wordsUsed: List<String>,
    actions: StreamFilterActions,
    onDismiss: () -> Unit
) {
    val firstFocus = remember { FocusRequester() }
    var popup by remember { mutableStateOf<FilterPopup?>(null) }
    LaunchedEffect(Unit) { firstFocus.requestFocusAfterFrames() }
    val byGroup = view.filterRows.groupBy { it.key.group }
    val left = listOf(FilterGroup.QUICK, FilterGroup.LANGUAGE, FilterGroup.PICTURE).filter { it in byGroup }
    val right = listOf(FilterGroup.SOUND, FilterGroup.VIDEO, FilterGroup.SOURCE).filter { it in byGroup }
    val firstKey = view.filterRows.firstOrNull { !it.hiddenForTv }?.key
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.stream_list_filter_title),
        subtitle = if (view.filterCount > 0) shownOfTotal(view) else pluralStringResource(R.plurals.stream_list_count, view.total, view.total),
        width = 760.dp,
        suppressFirstKeyUp = false,
        usePlatformDefaultWidth = false,
        contentSpacing = NuvioTheme.spacing.md,
        covered = popup != null
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)) {
            if (view.groupRows.any { it.name != null }) PanelRow(
                title = stringResource(R.string.stream_filter_group),
                value = groupsValue(view.groupRows),
                set = view.names.groups.isNotEmpty(),
                opens = true,
                onClick = { popup = FilterPopup.GROUPS },
                modifier = Modifier.weight(1f)
            )
            PanelRow(
                title = stringResource(R.string.stream_filter_word),
                value = if (view.names.hasWord) stringResource(R.string.stream_filter_word_set, view.names.word.trim()) else stringResource(R.string.stream_filter_word_none),
                set = view.names.hasWord,
                opens = true,
                onClick = { popup = FilterPopup.WORD },
                modifier = Modifier.weight(1f).then(if (firstKey == null) Modifier.focusRequester(firstFocus) else Modifier)
            )
        }
        Row(
            // The notes and buttons are measured first, so they stay on screen however short the window is.
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            for (column in listOf(left, right)) {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)
                ) {
                    for (group in column) {
                        item(key = "g-$group") { PanelLabel(groupTitle(group)) }
                        items(byGroup.getValue(group), key = { it.key }) { row ->
                            PanelRow(
                                title = keyTitle(row.key),
                                count = row.count,
                                value = if (row.hiddenForTv) stringResource(R.string.stream_list_filter_tv) else stateText(row.state),
                                set = row.state != FilterState.SHOW,
                                dim = row.hiddenForTv,
                                onClick = { if (!row.hiddenForTv) actions.cycle(row.key) },
                                modifier = if (row.key == firstKey) Modifier.focusRequester(firstFocus) else Modifier
                            )
                        }
                    }
                }
            }
        }
        if (FilterGroup.SOUND in byGroup) Text(
            text = stringResource(R.string.stream_list_filter_note),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextSecondary
        )
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.stream_list_filter_clear), onClick = actions.clear, enabled = view.filterCount > 0)
            SettingsDialogActionButton(text = stringResource(R.string.stream_list_filter_done), onClick = onDismiss, primary = true)
        }
    }
    when (popup) {
        FilterPopup.GROUPS -> ReleaseGroupsDialog(view, actions, onDismiss = { popup = null })
        FilterPopup.WORD -> FindWordDialog(view, wordsUsed, actions, onDismiss = { popup = null })
        null -> Unit
    }
}

@Composable
private fun groupName(row: ReleaseGroupRow): String = row.name ?: stringResource(R.string.stream_filter_group_unnamed)

/** The groups on Only, else the hidden ones. */
@Composable
private fun groupsValue(rows: List<ReleaseGroupRow>): String {
    val only = rows.filter { it.state == FilterState.ONLY }
    if (only.isNotEmpty()) return only.map { groupName(it) }.joinToString(", ")
    val hidden = rows.filter { it.state == FilterState.HIDE }
    if (hidden.isEmpty()) return stringResource(R.string.stream_filter_group_any)
    return "${stateText(FilterState.HIDE)} · ${hidden.map { groupName(it) }.joinToString(", ")}"
}

@Composable
private fun ReleaseGroupsDialog(view: StreamListView, actions: StreamFilterActions, onDismiss: () -> Unit) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocusAfterFrames() }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.stream_filter_group),
        subtitle = if (view.filterCount > 0) shownOfTotal(view) else stringResource(R.string.stream_filter_group_sub),
        width = 520.dp,
        suppressFirstKeyUp = false,
        usePlatformDefaultWidth = false,
        contentSpacing = NuvioTheme.spacing.md
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)
        ) {
            itemsIndexed(view.groupRows, key = { _, row -> row.key }) { index, row ->
                PanelRow(
                    title = groupName(row),
                    count = row.count,
                    value = stateText(row.state),
                    set = row.state != FilterState.SHOW,
                    onClick = { actions.cycleGroup(row.key) },
                    modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier
                )
            }
        }
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.stream_list_filter_clear), onClick = actions.clearGroups, enabled = view.names.groups.isNotEmpty())
            SettingsDialogActionButton(text = stringResource(R.string.stream_list_filter_done), onClick = onDismiss, primary = true)
        }
    }
}

@Composable
private fun FindWordDialog(view: StreamListView, wordsUsed: List<String>, actions: StreamFilterActions, onDismiss: () -> Unit) {
    var typed by remember { mutableStateOf(view.names.word) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocusAfterFrames() }
    // As they were on opening, so the list stays still under the remote.
    val before = remember(wordsUsed.isEmpty()) { wordsUsed }
    val use = { word: String ->
        typed = word
        actions.findWord(word)
    }
    val voice = rememberAskVoice(onHeard = use)
    LaunchedEffect(voice.words) {
        if (voice.listening && voice.words.isNotBlank()) use(voice.words)
    }
    val hits = view.wordHits
    val close = {
        if (hits != null && hits.count > 0) actions.rememberWord(view.names.word)
        onDismiss()
    }
    NuvioDialog(
        onDismiss = close,
        title = stringResource(R.string.stream_filter_word),
        subtitle = stringResource(R.string.stream_filter_word_sub),
        width = 520.dp,
        suppressFirstKeyUp = false,
        // With the system's own width a text field in Original's pop-up is measured again and again without end.
        usePlatformDefaultWidth = false,
        contentSpacing = NuvioTheme.spacing.md
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            InputField(
                value = typed,
                onValueChange = use,
                placeholder = stringResource(R.string.stream_filter_word_hint),
                modifier = Modifier.weight(1f).focusRequester(firstFocus)
            )
            if (voice.available) MicButton(voice.listening, voice.start, Modifier.size(48.dp))
        }
        voice.problem?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.Error)
        }
        if (hits != null) Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)) {
            Text(
                text = if (hits.count > 0) stringResource(R.string.stream_filter_word_found, hits.count, view.total) else stringResource(R.string.stream_filter_word_not_found),
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextPrimary
            )
            for (name in hits.examples) Text(
                text = name,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = name.contentTextDirection()),
                color = NuvioTheme.colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (before.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)) {
            PanelLabel(stringResource(R.string.stream_filter_word_used))
            for (word in before) PanelRow(title = word, value = "", onClick = { use(word) })
        }
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.stream_list_filter_clear), onClick = { use("") }, enabled = typed.isNotEmpty())
            SettingsDialogActionButton(text = stringResource(R.string.stream_list_filter_done), onClick = close, primary = true)
        }
    }
}
