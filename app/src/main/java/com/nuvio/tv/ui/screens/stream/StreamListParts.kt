package com.nuvio.tv.ui.screens.stream

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.ListSort
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.ui.components.fileSizeBadgeNumber
import com.nuvio.tv.ui.screens.settings.SettingsPickerOption
import com.nuvio.tv.ui.screens.settings.SettingsSingleChoiceDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.streamchoice.ReasonText
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.onMenuKey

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
    val words = remember(info, res) { rowReason(res, info) }
    val hidden = info.tier == Tier.HIDDEN_BY_STYLE || info.tier == Tier.HIDDEN_FOR_TV
    if (words != null) Text(
        text = words,
        style = MaterialTheme.typography.bodySmall,
        color = NuvioTheme.extendedColors.textSecondary,
        maxLines = if (hidden) Int.MAX_VALUE else if (focused) 3 else 1,
        overflow = TextOverflow.Ellipsis
    )
    if (info.warnsOfSpeed) WarningLine(mayBufferText())
    if (info.alsoOn > 0) Text(
        text = pluralStringResource(R.plurals.stream_list_also_on, info.alsoOn, info.alsoOn),
        style = MaterialTheme.typography.labelSmall,
        color = NuvioTheme.extendedColors.textTertiary
    )
}

/** The first of [facts], longest first, that fits on one line; where none does, the longest on two. */
@Composable
private fun PlayBestFacts(setIn: String?, facts: List<String>) {
    val style = MaterialTheme.typography.bodySmall
    val strong = NuvioTheme.colors.TextPrimary
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val lines = remember(setIn, facts, strong) {
        facts.map { fact ->
            buildAnnotatedString {
                if (setIn != null) withStyle(SpanStyle(color = strong, fontWeight = FontWeight.SemiBold)) { append(setIn) }
                if (setIn != null && fact.isNotEmpty()) append(" · ")
                append(fact)
            }
        }
    }
    BoxWithConstraints {
        val width = constraints.maxWidth
        val text = remember(lines, style, width) {
            lines.firstOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width <= width } ?: lines.first()
        }
        if (text.isNotEmpty()) Text(
            text = text,
            style = style,
            color = NuvioTheme.extendedColors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun PlayBestRow(
    best: PlayBest,
    showSize: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onUpKey: () -> Unit,
    modifier: Modifier = Modifier,
    nameAddon: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    val res = LocalContext.current.resources
    val words = remember(best) { PlayBestWords.of(best.reasons) }
    val byOrder = words.byOrder && best.addonFirstPick == null
    val title = when {
        best.addonFirstPick != null -> stringResource(R.string.stream_list_play_addon_pick, best.addonFirstPick)
        byOrder -> stringResource(R.string.stream_list_play_from, best.stream.addonName)
        else -> stringResource(R.string.stream_list_play_best)
    }
    val setIn = if (byOrder) stringResource(R.string.stream_list_set_in, stringResource(R.string.source_priority_title)) else null
    val size = remember(best, showSize, res) {
        best.stream.behaviorHints?.videoSize?.takeIf { showSize && it > 0 }?.let {
            val (number, inGb) = fileSizeBadgeNumber(it, com.nuvio.tv.core.debrid.StreamTextSizeParser.writesDecimalSize(best.stream, it))
            res.getString(if (inGb) R.string.unit_size_gb else R.string.unit_size_mb).format(number)
        }
    }
    // Without the block beside the list the button is the only place for the rest.
    val lines = remember(best, res, nameAddon, size) {
        val rest = if (nameAddon) null else ReasonText.line(res, words.beside)
        (0..PlayBestWords.SHORTEST).map { shorter -> listOfNotNull(words.facts(res, shorter), rest, size).filter { it.isNotBlank() }.joinToString(" · ") }
    }
    // Said once: not when the title or the reasons name the add-on already.
    val addon = best.stream.addonName.takeIf {
        nameAddon && it.isNotBlank() && best.addonFirstPick == null && best.reasons.none { r -> r.kind == ReasonKind.SOURCE_PRIORITY || r.kind == ReasonKind.ADDON_ORDER }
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
                PlayBestFacts(setIn, lines)
            }
            if (addon != null) Text(
                text = addon,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = addon.contentTextDirection()),
                color = NuvioTheme.extendedColors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp)
            )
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

/** Why a stream is hidden or belongs to another title, else why the top one won. */
private fun rowReason(res: android.content.res.Resources, info: StreamRowInfo): String? {
    val own = info.ownReasons
    if (own.isNotEmpty()) return ReasonText.line(res, own).ifBlank { null }
    if (info.tier != Tier.BEST) return null
    return ReasonText.line(res, info.reasons.filter { it.kind != ReasonKind.MAY_BUFFER }).ifBlank { null }?.let { "${ReasonText.whyLabel(res)} · $it" }
}

/** The panel's reason line for a row, with a buffering warning and the other add-ons that have it. */
internal fun streamReasonText(res: android.content.res.Resources, info: StreamRowInfo?): String? {
    info ?: return null
    val text = rowReason(res, info)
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
