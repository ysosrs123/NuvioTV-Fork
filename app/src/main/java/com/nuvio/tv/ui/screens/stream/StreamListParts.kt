package com.nuvio.tv.ui.screens.stream

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.ListSort
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.fileSizeBadgeNumber
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.screens.settings.SettingsPickerOption
import com.nuvio.tv.ui.screens.settings.SettingsSingleChoiceDialog
import com.nuvio.tv.ui.screens.settings.settingsPickerRow
import com.nuvio.tv.ui.screens.settings.settingsPickerRowBorder
import com.nuvio.tv.ui.screens.settings.settingsPickerRowColors
import com.nuvio.tv.ui.screens.settings.settingsPickerText
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.streamchoice.ReasonText
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.onMenuKey
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcLook

@Composable
internal fun tierTitle(tier: Tier, view: StreamListView): String = when {
    view.addonOrder -> stringResource(R.string.stream_list_tier_addon_order)
    view.sort != ListSort.BEST_MATCH -> sortTitle(view.sort)
    view.ownOrder -> stringResource(R.string.stream_list_tier_addon_order)
    else -> ReasonText.tier(LocalContext.current.resources, tier)
}

@Composable
internal fun sortTitle(sort: ListSort): String = stringResource(
    when (sort) {
        ListSort.BEST_MATCH -> R.string.stream_list_sort_best
        ListSort.SOURCE_ORDER -> R.string.stream_list_sort_addons
        ListSort.RESOLUTION_THEN_SIZE -> R.string.stream_list_sort_resolution
        ListSort.QUICKEST -> R.string.stream_list_sort_quickest
    }
)

/** "31 streams · Best match", or "9 of 31 · Best match" while a filter is on. */
@Composable
internal fun headingEnd(view: StreamListView, index: Int): String? {
    val section = view.rows.getOrNull(index)?.section
    val part = view.parts.firstOrNull { it.section == section }
    // The count goes on the first heading; beside add-ons with their own heading, on each of those and on the first group.
    if (index > 0 && (part == null || section == null && view.rows[index - 1].section == null)) return null
    if (index > 0 && part?.total == 0) return null
    val matched = part?.matched ?: view.matched
    val total = part?.total ?: view.total
    val count = if (view.filterCount > 0) stringResource(R.string.stream_list_count_filtered, matched, total)
        else pluralStringResource(R.plurals.stream_list_count, total, total)
    val how = if (section != null || view.sort == ListSort.BEST_MATCH && view.ownOrder) sortTitle(ListSort.SOURCE_ORDER)
        else if (view.style != ViewingStyle.CUSTOM && view.sort == ListSort.BEST_MATCH) ReasonText.sortedFor(LocalContext.current.resources, view.style)
        else sortTitle(view.sort)
    return stringResource(R.string.stream_list_heading_end, count, how)
}

@Composable
internal fun StreamTierHeading(title: String, end: String?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = NuvioTheme.spacing.xs, end = NuvioTheme.spacing.xs, top = NuvioTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, textDirection = title.contentTextDirection()),
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (!end.isNullOrBlank()) {
            Text(
                text = end,
                style = MaterialTheme.typography.labelSmall.copy(textDirection = end.contentTextDirection()),
                color = NuvioTheme.extendedColors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** The reason line under a card: "Why this one · 4K remux · Dolby Vision", or a warning for a stream that may buffer. */
@Composable
internal fun StreamReasonLine(info: StreamRowInfo?, focused: Boolean) {
    info ?: return
    val res = LocalContext.current.resources
    when (info.tier) {
        Tier.BEST -> {
            val words = remember(info.reasons, res) { ReasonText.line(res, info.reasons.filter { it.kind != ReasonKind.MAY_BUFFER }) }
            if (words.isNotBlank()) Text(
                text = "${ReasonText.whyLabel(res)} · $words",
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.extendedColors.textSecondary,
                maxLines = if (focused) 3 else 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Tier.HIDDEN_BY_STYLE, Tier.HIDDEN_FOR_TV -> {
            val words = remember(info.reasons, res) { ReasonText.line(res, info.reasons) }
            if (words.isNotBlank()) Text(
                text = words,
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.extendedColors.textSecondary
            )
        }
        else -> Unit
    }
    if (info.warnsOfSpeed) Text(
        text = ReasonText.reason(res, com.nuvio.tv.core.streamrules.Reason(ReasonKind.MAY_BUFFER)).orEmpty(),
        style = MaterialTheme.typography.bodySmall,
        color = NuvioTheme.colors.Warning
    )
    if (info.alsoOn > 0) Text(
        text = pluralStringResource(R.plurals.stream_list_also_on, info.alsoOn, info.alsoOn),
        style = MaterialTheme.typography.labelSmall,
        color = NuvioTheme.extendedColors.textTertiary
    )
}

@Composable
internal fun PlayBestRow(
    best: PlayBest,
    showSize: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onUpKey: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val res = LocalContext.current.resources
    val title = best.addonFirstPick?.let { stringResource(R.string.stream_list_play_addon_pick, it) }
        ?: stringResource(R.string.stream_list_play_best)
    val reasons = remember(best, showSize, res) {
        val size = best.stream.behaviorHints?.videoSize?.takeIf { showSize && it > 0 }?.let {
            val (number, inGb) = fileSizeBadgeNumber(it, com.nuvio.tv.core.debrid.StreamTextSizeParser.writesDecimalSize(best.stream, it))
            res.getString(if (inGb) R.string.unit_size_gb else R.string.unit_size_mb).format(number)
        }
        listOfNotNull(ReasonText.line(res, best.reasons).ifBlank { null }, size).joinToString(" · ")
    }
    StreamResultSurface(
        onClick = onClick,
        focused = focused,
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused; onFocusChanged(it.isFocused) }
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN && event.key == Key.DirectionUp) { onUpKey(); true } else false
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            Box(
                modifier = Modifier.size(NuvioTheme.spacing.xxl).background(NuvioTheme.colors.TextPrimary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = NuvioTheme.colors.Background,
                    modifier = Modifier.size(NuvioTheme.spacing.xl)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, textDirection = title.contentTextDirection()),
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (reasons.isNotBlank()) Text(
                    text = reasons,
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.extendedColors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun HiddenStreamsRow(
    title: String,
    reasons: String,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    toggleLabel: Boolean = true
) {
    var focused by remember { mutableStateOf(false) }
    StreamResultSurface(
        onClick = onClick,
        focused = focused,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = title.contentTextDirection()),
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (reasons.isNotBlank()) Text(
                    text = reasons,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = reasons.contentTextDirection()),
                    color = NuvioTheme.extendedColors.textSecondary,
                    maxLines = if (focused) 3 else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (toggleLabel) Text(
                text = stringResource(if (expanded) R.string.stream_list_hide else R.string.stream_list_show),
                style = MaterialTheme.typography.labelMedium,
                color = NuvioTheme.extendedColors.textSecondary,
                maxLines = 1
            )
            Icon(
                imageVector = if (expanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = NuvioTheme.extendedColors.textSecondary,
                modifier = Modifier.size(NuvioTheme.spacing.lg)
            )
        }
    }
}

/** The resolution and kind of release pairs a "Show more" row holds, for its second line. */
internal fun morePairsText(res: android.content.res.Resources, more: MoreInTier): String =
    more.pairs.take(4).joinToString(" · ") { pairText(res, it) }

internal fun pairText(res: android.content.res.Resources, pair: StreamPair): String {
    val resolution = when (pair.resolution) {
        2160 -> res.getString(R.string.stream_list_res_4k)
        1080 -> "1080p"
        720 -> "720p"
        480 -> res.getString(R.string.stream_list_res_sd)
        else -> null
    }
    val source = when (pair.source) {
        SourceType.REMUX -> res.getString(R.string.stream_list_key_remux)
        SourceType.BLURAY -> res.getString(R.string.stream_list_key_bluray)
        SourceType.WEB_DL -> res.getString(R.string.stream_list_key_web_dl)
        SourceType.WEBRIP -> res.getString(R.string.stream_list_source_webrip)
        SourceType.HDTV -> res.getString(R.string.stream_list_source_hdtv)
        SourceType.DVD -> res.getString(R.string.stream_list_source_dvd)
        SourceType.CAM, SourceType.TELESYNC, SourceType.SCREENER -> res.getString(R.string.stream_list_source_cinema)
        SourceType.UNKNOWN -> null
    }
    return when {
        resolution != null && source != null -> res.getString(R.string.stream_list_pair, resolution, source)
        else -> resolution ?: source ?: res.getString(R.string.stream_list_pair_other)
    }
}

/** Distinct reasons of the hidden streams, most common first, for the folded row's second line. */
internal fun hiddenSummary(res: android.content.res.Resources, rows: List<StreamRowInfo>): String =
    rows.flatMap { it.reasons.take(1) }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        .mapNotNull { ReasonText.reason(res, it.key) }
        .distinct().take(3).joinToString(" · ")

/**
 * A long press on a card, kept apart from OK: the click never fires after it. Used by the card's
 * "Prefer or never this group" menu.
 */
@Composable
internal fun Modifier.streamLongPress(onLongPress: (() -> Unit)?): Modifier {
    if (onLongPress == null) return this
    var fired by remember { mutableStateOf(false) }
    return onMenuKey(onLongPress).onFocusChanged { if (!it.isFocused) fired = false }.onPreviewKeyEvent { event ->
        val native = event.nativeKeyEvent
        val select = native.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || native.keyCode == KeyEvent.KEYCODE_ENTER ||
            native.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (!select) return@onPreviewKeyEvent false
        when {
            native.action == KeyEvent.ACTION_DOWN && native.repeatCount == 0 -> { fired = false; false }
            native.action == KeyEvent.ACTION_DOWN -> {
                if (!fired) { fired = true; onLongPress() }
                true
            }
            native.action == KeyEvent.ACTION_UP && fired -> { fired = false; true }
            else -> false
        }
    }
}

@Composable
internal fun StreamSortDialog(
    view: StreamListView,
    styled: Boolean,
    onSelected: (ListSort) -> Unit,
    onDismiss: () -> Unit
) {
    val options = buildList {
        add(SettingsPickerOption(ListSort.BEST_MATCH, stringResource(R.string.stream_list_sort_best),
            stringResource(if (styled) R.string.stream_list_sort_best_style else R.string.stream_list_sort_best_rules)))
        add(SettingsPickerOption(ListSort.SOURCE_ORDER, stringResource(R.string.stream_list_sort_addons), stringResource(R.string.stream_list_sort_addons_desc)))
        add(SettingsPickerOption(ListSort.RESOLUTION_THEN_SIZE, stringResource(R.string.stream_list_sort_resolution), stringResource(R.string.stream_list_sort_resolution_desc)))
        add(SettingsPickerOption(ListSort.QUICKEST, stringResource(R.string.stream_list_sort_quickest), stringResource(R.string.stream_list_sort_quickest_desc)))
    }
    SettingsSingleChoiceDialog(
        title = stringResource(R.string.stream_list_sort_title),
        subtitle = stringResource(R.string.stream_list_sort_subtitle),
        options = options,
        selectedValue = view.sort,
        onOptionSelected = { onSelected(it); onDismiss() },
        onDismiss = onDismiss,
        width = 520.dp,
        maxHeight = 420.dp
    )
}

@Composable
private fun groupTitle(group: FilterGroup): String = stringResource(
    when (group) {
        FilterGroup.QUICK -> R.string.stream_list_group_quick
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
private fun FilterRowItem(row: FilterRow, onClick: () -> Unit, focusRequester: FocusRequester?) {
    var focused by remember { mutableStateOf(false) }
    val title = keyTitle(row.key)
    val value = stringResource(
        when {
            row.hiddenForTv -> R.string.stream_list_filter_tv
            row.state == FilterState.ONLY -> R.string.stream_list_filter_only
            row.state == FilterState.HIDE -> R.string.stream_list_filter_hide
            else -> R.string.stream_list_filter_show
        }
    )
    val set = row.state != FilterState.SHOW
    Card(
        onClick = { if (!row.hiddenForTv) onClick() },
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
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
            val rest = if (row.hiddenForTv) NuvioTheme.colors.TextSecondary else NuvioTheme.colors.TextPrimary
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = title.contentTextDirection()),
                    color = settingsPickerText(rest, focused),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = row.count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = settingsPickerText(NuvioTheme.colors.TextSecondary, focused)
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (set) FontWeight.SemiBold else FontWeight.Medium),
                color = settingsPickerText(if (set) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextSecondary, focused, if (set && arcLook() != ArcLook.PURE_BLACK) NuvioTheme.colors.Secondary else null),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp)
            )
        }
    }
}

@Composable
internal fun StreamFilterDialog(
    view: StreamListView,
    onCycle: (FilterKey) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    val byGroup = view.filterRows.groupBy { it.key.group }
    val left = listOf(FilterGroup.QUICK, FilterGroup.PICTURE, FilterGroup.SOURCE).filter { it in byGroup }
    val right = listOf(FilterGroup.SOUND, FilterGroup.VIDEO).filter { it in byGroup }
    val firstKey = view.filterRows.firstOrNull { !it.hiddenForTv }?.key
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.stream_list_filter_title),
        subtitle = if (view.filterCount > 0) stringResource(R.string.stream_list_filter_subtitle, view.matched, view.total)
            else pluralStringResource(R.plurals.stream_list_count, view.total, view.total),
        width = 760.dp,
        suppressFirstKeyUp = false,
        usePlatformDefaultWidth = false,
        contentSpacing = NuvioTheme.spacing.md
    ) {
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
                        item(key = "g-$group") {
                            Text(
                                text = groupTitle(group).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = NuvioTheme.extendedColors.textTertiary,
                                modifier = Modifier.padding(start = NuvioTheme.spacing.md, end = NuvioTheme.spacing.md, top = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.xxs)
                            )
                        }
                        items(byGroup.getValue(group), key = { it.key }) { row ->
                            FilterRowItem(row, onClick = { onCycle(row.key) }, focusRequester = if (row.key == firstKey) firstFocus else null)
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
            SettingsDialogActionButton(text = stringResource(R.string.stream_list_filter_clear), onClick = onClear, enabled = view.filterCount > 0)
            SettingsDialogActionButton(text = stringResource(R.string.stream_list_filter_done), onClick = onDismiss, primary = true)
        }
    }
}

/** The panel's reason line for a row: why the top one won, a buffering warning, or why a stream is hidden. */
internal fun streamReasonText(res: android.content.res.Resources, info: StreamRowInfo?): String? {
    info ?: return null
    val text = when (info.tier) {
        Tier.BEST -> ReasonText.line(res, info.reasons.filter { it.kind != ReasonKind.MAY_BUFFER }).takeIf { it.isNotBlank() }?.let { "${ReasonText.whyLabel(res)} · $it" }
        Tier.HIDDEN_BY_STYLE, Tier.HIDDEN_FOR_TV -> ReasonText.line(res, info.reasons).takeIf { it.isNotBlank() }
        else -> null
    }
    val also = if (info.alsoOn > 0) res.getQuantityString(R.plurals.stream_list_also_on, info.alsoOn, info.alsoOn) else null
    val slow = if (info.warnsOfSpeed) ReasonText.reason(res, com.nuvio.tv.core.streamrules.Reason(ReasonKind.MAY_BUFFER)) else null
    return listOfNotNull(text, slow, also).joinToString(" · ").ifBlank { null }
}

/** A heading goes above the first row and wherever the group changes; in add-on order only the hidden groups get one,
 * and in the plain list nothing else does. */
internal fun headingAt(view: StreamListView, index: Int): Tier? {
    if (!view.ranked) return null
    val info = view.rows.getOrNull(index) ?: return null
    val hidden = info.tier == Tier.HIDDEN_BY_STYLE || info.tier == Tier.HIDDEN_FOR_TV
    if (view.plain && !hidden) return null
    if (index == 0) return info.tier
    val previous = view.rows[index - 1]
    if (previous.section == info.section && (info.section != null || previous.tier == info.tier)) return null
    return if (!view.flat || hidden) info.tier else null
}

@Composable
internal fun headingTitle(view: StreamListView, index: Int, tier: Tier): String {
    view.rows.getOrNull(index)?.section?.let { return it }
    val res = LocalContext.current.resources
    return when (tier) {
        Tier.HIDDEN_BY_STYLE -> if (view.style == ViewingStyle.CUSTOM) stringResource(R.string.stream_list_hidden_rules, view.hiddenByStyle.size)
            else ReasonText.tier(res, tier, view.hiddenByStyle.size)
        Tier.HIDDEN_FOR_TV -> ReasonText.tier(res, tier, view.hiddenForTv.size)
        else -> tierTitle(tier, view)
    }
}
