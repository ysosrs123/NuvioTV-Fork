@file:OptIn(
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)

package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.util.isRtlLayout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.ui.components.StreamBadgeChips
import com.nuvio.tv.core.usenet.BuiltInUsenet
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.PlayerPanelRow
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.components.SourceStatusFilterChip
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamVisualTag
import com.nuvio.tv.domain.model.DebridStreamAudioTag
import com.nuvio.tv.domain.model.DebridStreamAudioChannel
import com.nuvio.tv.domain.model.DebridStreamEncode
import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.core.debrid.StreamTextSizeParser
import com.nuvio.tv.ui.components.fileSizeBadgeNumber
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import com.nuvio.tv.ui.v2.components.playerPanelGrey
import kotlinx.coroutines.launch as coroutineLaunch
import com.nuvio.tv.ui.components.RefreshFilterChip
import com.nuvio.tv.R

@Composable
internal fun StreamItem(
    stream: Stream,
    focusRequester: FocusRequester? = null,
    requestInitialFocus: Boolean = true,
    isCurrentStream: Boolean = false,
    isDeadSource: Boolean = false,
    showFileSizeBadges: Boolean = true,
    showAddonLogo: Boolean = true,
    badgePlacement: StreamBadgePlacement = StreamBadgePlacement.BOTTOM,
    reserveBadgeSpace: Boolean = false,
    showBadges: Boolean = true,
    onClick: () -> Unit,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onUpKey: (() -> Unit)? = null,
    reasonLine: String? = null
) {
    val releaseGroup = remember(stream) {
        DirectDebridStreamFilter.releaseGroupOf(stream)
    }
    val unknownStreamLabel = stringResource(R.string.stream_unknown)
    val fallbackTitle = listOfNotNull(
        stream.addonName.takeIf { it.isNotBlank() },
        releaseGroup.takeIf { it.isNotBlank() }
    ).joinToString(" - ").ifBlank { unknownStreamLabel }

    // factsFor's classification fields do not depend on preferences, so defaults give correct facts.
    val facts = remember(stream) {
        DirectDebridStreamFilter.factsFor(stream, DebridStreamPreferences())
    }
    val rowText = remember(stream, facts, fallbackTitle) {
        streamRowText(
            displayName = stream.getDisplayNameOrNull(),
            displayDescription = stream.getDisplayDescription(),
            factsLine = streamFactsLine(facts),
            fallbackTitle = fallbackTitle
        )
    }
    val size = if (showFileSizeBadges) remember(stream, facts.size) {
        facts.size?.let { fileSizeBadgeNumber(it, StreamTextSizeParser.writesDecimalSize(stream, it)) }
    } else null
    val sizeLabel = size?.let { (number, inGb) ->
        stringResource(if (inGb) R.string.unit_size_gb else R.string.unit_size_mb, number)
    }
    val badgesShown = remember(stream.badges, showBadges) {
        streamRowShowsBadges(showBadges, stream.badges, BuiltInUsenet.available)
    }
    val badgePosition = streamRowBadgePosition(badgesShown, showBadges && reserveBadgeSpace, badgePlacement)
    val hadBadgesOnFirstComposition = remember { stream.badges.isNotEmpty() }
    val animateBadges = badgesShown && !hadBadgesOnFirstComposition
    val badgeRow: @Composable (Boolean, Modifier) -> Unit = remember(stream.badges, badgesShown, animateBadges) {
        { focused, rowModifier ->
            StreamRowBadgeStrip(
                badges = if (badgesShown) stream.badges else null,
                animate = animateBadges,
                focused = focused,
                modifier = rowModifier
            )
        }
    }

    PlayerPanelRow(
        title = rowText.title,
        titleEnd = sizeLabel,
        subtitle = rowText.subtitle,
        titleMaxLines = STREAM_ROW_TITLE_MAX_LINES,
        subtitleMaxLines = STREAM_ROW_SUBTITLE_MAX_LINES,
        selected = isCurrentStream,
        onClick = onClick,
        focusRequester = if (requestInitialFocus) focusRequester else null,
        modifier = Modifier
            .then(if (isDeadSource) Modifier.alpha(0.45f) else Modifier)
            .onFocusChanged {
                onFocusChanged?.invoke(it.isFocused)
            }
            .then(if (onUpKey != null) Modifier.onKeyEvent { event ->
                if (event.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN &&
                    event.key == Key.DirectionUp) {
                    onUpKey(); true
                } else false
            } else Modifier),
        above = if (badgePosition == StreamBadgePlacement.TOP) {
            { focused -> badgeRow(focused, Modifier.padding(bottom = NuvioTheme.spacing.xs)) }
        } else null,
        below = if (badgePosition == StreamBadgePlacement.BOTTOM || reasonLine != null) {
            { focused ->
                if (badgePosition == StreamBadgePlacement.BOTTOM) badgeRow(focused, Modifier.padding(top = NuvioTheme.spacing.xs))
                if (reasonLine != null) StreamRowReason(reasonLine, focused)
            }
        } else null,
        trailing = null
    )
}

/** The source rows in the player follow the "Show in player" badge switch, like the badges under the title. */
internal fun streamRowShowsBadges(showInPlayer: Boolean, badges: List<StreamBadge>, usenetLabels: Boolean): Boolean =
    showInPlayer && streamRowHasBadges(badges, usenetLabels)

/** True when [StreamBadgeChips] would draw at least one of [badges]. */
internal fun streamRowHasBadges(badges: List<StreamBadge>, usenetLabels: Boolean): Boolean =
    badges.any { badge ->
        badge.imageURL.isNotBlank() ||
            (usenetLabels && badge.name.isNotBlank() && badge.tagStyle == StreamBadge.STYLE_LABEL)
    }

/** Where a source row in the player draws or holds its badge row, or null when it has none. */
internal fun streamRowBadgePosition(
    badgesShown: Boolean,
    reserveSpace: Boolean,
    placement: StreamBadgePlacement
): StreamBadgePlacement? = placement.takeIf { badgesShown || reserveSpace }

/**
 * The badge row of a player source row, or the space it will take while badges are still being
 * matched. On a focused row in the Original look the row turns white, so the badges get a dark
 * ground, no wider than they are: many imported ones are white with nothing behind.
 */
@Composable
private fun StreamRowBadgeStrip(
    badges: List<StreamBadge>?,
    animate: Boolean,
    focused: Boolean,
    modifier: Modifier = Modifier
) {
    val backed = focused && badges != null && LocalV2Appearance.current == null
    val shape = RoundedCornerShape(NuvioTheme.radii.sm)
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Box(
            modifier = Modifier
                .then(if (backed) Modifier.background(NuvioTheme.colors.Background, shape) else Modifier)
                .padding(NuvioTheme.spacing.xxs)
        ) {
            if (badges == null) {
                Spacer(modifier = Modifier.height(BADGE_STRIP_CHIP_HEIGHT))
            } else {
                StreamBadgeChips(badges = badges, animate = animate, focused = focused, fillWidth = false)
            }
        }
    }
}

private val BADGE_STRIP_CHIP_HEIGHT = 20.dp

private const val STREAM_ROW_TITLE_MAX_LINES = 3
private const val STREAM_ROW_SUBTITLE_MAX_LINES = 8

internal data class StreamRowText(val title: String, val subtitle: String?)

/**
 * Text for a source row in the player: the addon's own name and description, as on the
 * Sources page. The facts line stands in only when the addon gives no description.
 */
internal fun streamRowText(
    displayName: String?,
    displayDescription: String?,
    factsLine: String,
    fallbackTitle: String
): StreamRowText {
    val title = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackTitle
    val description = displayDescription?.trim()?.takeIf { it.isNotEmpty() && it != title }
    return StreamRowText(
        title = title,
        subtitle = description ?: factsLine.takeIf { it.isNotBlank() }
    )
}

/**
 * Builds the single facts line shown beneath a stream's title, e.g.
 * "4K · BluRay REMUX · DV · HDR10 · HEVC · 10-bit · TrueHD · Atmos · 7.1".
 * The classifier's tag lists are additive and redundant (a DV+HDR10 file emits
 * HDR+DV, HDR10, DV, HDR, 10-bit), so this collapses them: DV once, the single
 * most-specific HDR flavour, and a lossless-first primary audio codec plus the
 * object-audio flag. Empty/unknown fields are dropped, so sparse sources degrade
 * cleanly rather than showing "Unknown".
 */
private fun streamFactsLine(facts: DirectDebridStreamFilter.StreamFacts): String {
    val parts = mutableListOf<String>()

    if (facts.resolution != DebridStreamResolution.UNKNOWN) {
        parts += if (facts.resolution == DebridStreamResolution.P2160) "4K" else facts.resolution.label
    }
    if (facts.quality != DebridStreamQuality.UNKNOWN) parts += facts.quality.label

    val vt = facts.visualTags
    if (vt.contains(DebridStreamVisualTag.DV)) parts += "DV"
    val hdrFlavour = when {
        vt.contains(DebridStreamVisualTag.HDR10_PLUS) -> "HDR10+"
        vt.contains(DebridStreamVisualTag.HDR10) -> "HDR10"
        vt.contains(DebridStreamVisualTag.HLG) -> "HLG"
        vt.contains(DebridStreamVisualTag.HDR) -> "HDR"
        else -> null
    }
    if (hdrFlavour != null) parts += hdrFlavour
    if (vt.contains(DebridStreamVisualTag.IMAX)) parts += "IMAX"

    if (facts.encode != DebridStreamEncode.UNKNOWN) parts += facts.encode.label
    if (vt.contains(DebridStreamVisualTag.TEN_BIT)) parts += "10-bit"

    val at = facts.audioTags
    val atmos = at.contains(DebridStreamAudioTag.ATMOS)
    val dtsx = at.contains(DebridStreamAudioTag.DTS_X)
    val dtsFamily = setOf(
        DebridStreamAudioTag.DTS_HD_MA, DebridStreamAudioTag.DTS_HD,
        DebridStreamAudioTag.DTS_ES, DebridStreamAudioTag.DTS
    )
    // Lossless-first so a TrueHD+DD compat pairing shows TrueHD, not DD.
    val basePriority = listOf(
        DebridStreamAudioTag.TRUEHD, DebridStreamAudioTag.DTS_HD_MA, DebridStreamAudioTag.DTS_HD,
        DebridStreamAudioTag.DTS_ES, DebridStreamAudioTag.DTS, DebridStreamAudioTag.FLAC,
        DebridStreamAudioTag.DD_PLUS, DebridStreamAudioTag.DD, DebridStreamAudioTag.OPUS,
        DebridStreamAudioTag.AAC
    )
    val base = basePriority.firstOrNull { at.contains(it) }
    if (dtsx) {
        parts += "DTS:X"
        if (base != null && base !in dtsFamily) parts += base.label
    } else if (base != null) {
        parts += base.label
    }
    if (atmos) parts += "Atmos"

    facts.audioChannels.firstOrNull { it != DebridStreamAudioChannel.UNKNOWN }?.let {
        parts += it.label
    }

    return parts.joinToString(" · ")
}

/** Where chip [index] (0 is Refresh) sits in the row, past the [buttons] between Refresh and All. */
internal fun chipRowItem(index: Int, buttons: Int): Int = if (index == 0) 0 else index + buttons

/**
 * Chips sit in a LazyRow, so a chip scrolled out of view has no focus node and
 * requestFocus() on it fails without moving focus. Scroll it into the row first.
 */
internal suspend fun LazyListState.focusChip(index: Int, chipFocusRequesters: List<FocusRequester>, buttons: Int = 0): Boolean {
    val requester = chipFocusRequesters.getOrNull(index) ?: return false
    val item = chipRowItem(index, buttons)
    if (layoutInfo.visibleItemsInfo.none { it.index == item }) {
        scrollToItem(item)
        withFrameNanos {}
    }
    return runCatching { requester.requestFocus() }.getOrDefault(false)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun AddonFilterChips(
    addons: List<String>,
    sourceChips: List<SourceChipItem> = emptyList(),
    selectedAddon: String?,
    isStillFetching: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onAddonSelected: (String?) -> Unit,
    externalFocusRequesters: List<FocusRequester>? = null,
    externalOrderedNames: List<String>? = null,
    onUpKey: (() -> Unit)? = null,
    onFocusIndexChanged: (Int) -> Unit = {},
    chipListState: LazyListState = rememberLazyListState(),
    debugTag: String = "AddonFilterChips",
    /** Shown between Refresh and All, so only in a row that has Refresh. */
    buttons: List<TabRowButton> = emptyList()
) {
    val isRtl = isRtlLayout()
    val chipMap = sourceChips.associateBy { it.name }
    val orderedNames = externalOrderedNames ?: remember(addons, sourceChips) {
        buildList {
            addAll(addons)
            sourceChips.forEach { chip -> if (chip.name !in this) add(chip.name) }
        }
    }
    val hasRefresh = onRefresh != null
    val refreshFocusRequester = remember { FocusRequester() }
    val allFocusRequester = remember { FocusRequester() }
    val addonFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val focusRequesters = externalFocusRequesters ?: remember(orderedNames) {
        buildList {
            if (hasRefresh) add(refreshFocusRequester)
            add(allFocusRequester)
            orderedNames.forEach { addon ->
                add(addonFocusRequesters.getOrPut(addon) { FocusRequester() })
            }
        }
    }

    var chipRowHasFocus by remember { mutableStateOf(false) }
    var refreshHasFocus by remember { mutableStateOf(false) }
    var focusedChipIndex by remember { mutableStateOf(
        if (hasRefresh) {
            if (selectedAddon == null) 1 else (orderedNames.indexOf(selectedAddon) + 2).coerceAtLeast(1)
        } else {
            if (selectedAddon == null) 0 else (orderedNames.indexOf(selectedAddon) + 1).coerceAtLeast(0)
        }
    ) }
    LaunchedEffect(selectedAddon, orderedNames) {
        if (refreshHasFocus || focusedChipIndex == 0) return@LaunchedEffect
        val maxIndex = if (hasRefresh) orderedNames.size + 1 else orderedNames.size
        if (focusedChipIndex > maxIndex) {
            focusedChipIndex = maxIndex.coerceAtLeast(if (hasRefresh) 1 else 0)
        }
        val currentAddonAtFocus = if (hasRefresh) {
            if (focusedChipIndex == 1) null else orderedNames.getOrNull(focusedChipIndex - 2)
        } else {
            if (focusedChipIndex == 0) null else orderedNames.getOrNull(focusedChipIndex - 1)
        }
        if (currentAddonAtFocus == selectedAddon) return@LaunchedEffect
        val idx = if (hasRefresh) {
            if (selectedAddon == null) 1 else (orderedNames.indexOf(selectedAddon) + 2).coerceAtLeast(1)
        } else {
            if (selectedAddon == null) 0 else (orderedNames.indexOf(selectedAddon) + 1).coerceAtLeast(0)
        }
        focusedChipIndex = idx.coerceIn(0, maxIndex)
        // When orderedNames changed (new addon arrived) and chip row has focus,
        // move actual focus to the correct chip so highlight doesn't stick on the wrong one.
        if (chipRowHasFocus) {
            withFrameNanos {}
            chipListState.focusChip(idx, focusRequesters, buttons.size)
        }
    }
    val scope = rememberCoroutineScope()
    val lastKeyRepeatDispatchRef = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    val buttonRequesters = remember(buttons.size) { List(buttons.size) { FocusRequester() } }
    var focusedButton by remember { mutableStateOf(-1) }
    fun focusButton(index: Int) {
        val requester = buttonRequesters.getOrNull(index) ?: return
        val item = 1 + index
        scope.coroutineLaunch {
            if (chipListState.layoutInfo.visibleItemsInfo.none { it.index == item }) {
                chipListState.scrollToItem(item)
                withFrameNanos {}
            }
            runCatching { requester.requestFocus() }
        }
    }
    fun moveFocusTo(targetIndex: Int) {
        focusedChipIndex = targetIndex
        if (hasRefresh && targetIndex == 0) {
            refreshHasFocus = true
            scope.coroutineLaunch {
                withFrameNanos {}
                chipListState.focusChip(0, focusRequesters)
            }
            return
        }

        refreshHasFocus = false
        val selectedFilter = if (hasRefresh) {
            if (targetIndex == 1) null else orderedNames.getOrNull(targetIndex - 2)
        } else {
            if (targetIndex == 0) null else orderedNames.getOrNull(targetIndex - 1)
        }
        onAddonSelected(selectedFilter)
        scope.coroutineLaunch {
            withFrameNanos {}
            chipListState.focusChip(targetIndex, focusRequesters, buttons.size)
        }
    }

    // While focus is in the results, keep the selected chip in view so the row
    // shows it and it can take focus again.
    LaunchedEffect(focusedChipIndex) {
        val visibleItems = chipListState.layoutInfo.visibleItemsInfo
        if (focusedChipIndex >= 0 && !chipRowHasFocus &&
            visibleItems.isNotEmpty() && visibleItems.none { it.index == chipRowItem(focusedChipIndex, buttons.size) }
        ) {
            chipListState.scrollToItem(chipRowItem(focusedChipIndex, buttons.size))
        }
    }

    // When the selected addon is removed, switch filter to the last available addon
    LaunchedEffect(selectedAddon, orderedNames) {
        if (selectedAddon != null && selectedAddon !in orderedNames) {
            val lastIndex = if (hasRefresh) orderedNames.size + 1 else orderedNames.size
            moveFocusTo(lastIndex.coerceAtLeast(if (hasRefresh) 1 else 0))
        }
    }

    LazyRow(
        state = chipListState,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
        contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xs),
        modifier = Modifier
            .onFocusChanged { focusState ->
                val hasFocus = focusState.hasFocus
                if (hasFocus && !chipRowHasFocus && isRtl) {
                    scope.coroutineLaunch {
                        withFrameNanos {}
                        chipListState.focusChip(focusedChipIndex, focusRequesters, buttons.size)
                    }
                }
                chipRowHasFocus = hasFocus
            }
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action != android.view.KeyEvent.ACTION_DOWN) return@onKeyEvent false

                // Throttle rapid key repeats (long-press)
                if (event.nativeKeyEvent.repeatCount > 0) {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastKeyRepeatDispatchRef.get() < 112L) return@onKeyEvent true
                    lastKeyRepeatDispatchRef.set(now)
                }

                if (event.key == androidx.compose.ui.input.key.Key.DirectionUp && onUpKey != null) {
                    onUpKey()
                    return@onKeyEvent true
                }

                val lastIndex = if (hasRefresh) orderedNames.size + 1 else orderedNames.size
                val currentIdx = focusedChipIndex.coerceIn(0, lastIndex)
                val forward = if (isRtl) androidx.compose.ui.input.key.Key.DirectionLeft else androidx.compose.ui.input.key.Key.DirectionRight
                val back = if (isRtl) androidx.compose.ui.input.key.Key.DirectionRight else androidx.compose.ui.input.key.Key.DirectionLeft
                val button = focusedButton
                when (event.key) {
                    forward -> {
                        when {
                            button >= 0 -> if (button < buttons.lastIndex) focusButton(button + 1) else moveFocusTo(1)
                            currentIdx == 0 && buttons.isNotEmpty() -> focusButton(0)
                            currentIdx < lastIndex -> moveFocusTo(currentIdx + 1)
                        }
                        true
                    }
                    back -> {
                        when {
                            button >= 0 -> if (button > 0) focusButton(button - 1) else moveFocusTo(0)
                            currentIdx == 1 && buttons.isNotEmpty() -> focusButton(buttons.lastIndex)
                            currentIdx > 0 -> moveFocusTo(currentIdx - 1)
                        }
                        true
                    }
                    else -> false
                }
            }
    ) {
        // Keyed, so focus stays on its chip when the buttons arrive in front of it.
        if (onRefresh != null) {
            item(key = "refresh") {
                RefreshFilterChip(
                    onClick = onRefresh,
                    isLoading = isStillFetching,
                    onFocusChanged = { isFocused ->
                        refreshHasFocus = isFocused
                        if (isFocused) {
                            focusedChipIndex = 0
                            onFocusIndexChanged(0)
                        }
                    },
                    modifier = Modifier
                        .focusRequester(focusRequesters[0])
                        .focusProperties { canFocus = focusedChipIndex == 0 }
                )
            }
        }

        items(buttons.size, key = { "button_$it" }) { i ->
            val button = buttons[i]
            SourceStatusFilterChip(
                name = button.label,
                icon = button.icon,
                isSelected = button.active,
                onClick = button.onClick,
                modifier = Modifier
                    .focusRequester(buttonRequesters[i])
                    .then(button.focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                    .onFocusChanged {
                        if (it.isFocused) {
                            focusedButton = i
                            refreshHasFocus = false
                            // Coming back to the row lands on the selected tab, not on a button.
                            focusedChipIndex = if (selectedAddon == null) 1 else (orderedNames.indexOf(selectedAddon) + 2).coerceAtLeast(1)
                        } else if (focusedButton == i) focusedButton = -1
                    }
            )
        }

        item(key = "all") {
            val isAllSelected = selectedAddon == null && !refreshHasFocus
            val allChipIndex = if (hasRefresh) 1 else 0
            SourceStatusFilterChip(
                name = stringResource(R.string.stream_filter_all),
                isSelected = isAllSelected,
                status = SourceChipStatus.SUCCESS,
                isSelectable = true,
                onClick = { onAddonSelected(null) },
                modifier = Modifier
                    .focusRequester(focusRequesters[allChipIndex])
                    .onFocusChanged {
                        if (it.isFocused) {
                            focusedChipIndex = allChipIndex
                            refreshHasFocus = false
                            onFocusIndexChanged(allChipIndex)
                        }
                    }
            )
        }

        items(orderedNames.size, key = { "tab_$it" }) { i ->
            val addon = orderedNames[i]
            val chipStatus = chipMap[addon]?.status ?: SourceChipStatus.SUCCESS
            val isSelectable = addon in addons && chipStatus == SourceChipStatus.SUCCESS
            val requesterIdx = if (hasRefresh) i + 2 else i + 1
            SourceStatusFilterChip(
                name = addon,
                isSelected = selectedAddon == addon,
                status = chipStatus,
                isSelectable = isSelectable,
                onClick = { if (isSelectable) onAddonSelected(addon) },
                modifier = Modifier
                    .focusRequester(focusRequesters[requesterIdx])
                    .onFocusChanged {
                        if (it.isFocused) {
                            focusedChipIndex = requesterIdx
                            refreshHasFocus = false
                            onFocusIndexChanged(requesterIdx)
                        }
                    }
            )
        }
    }
}

/** A button before the tabs (Sort, Filter), drawn with the same tab component; it opens something rather than selecting a source. */
internal data class TabRowButton(
    val label: String,
    val active: Boolean,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val onClick: () -> Unit,
    /** For a page that gives this button the focus itself. */
    val focusRequester: FocusRequester? = null
)

@Composable
private fun StreamRowReason(text: String, focused: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = com.nuvio.tv.ui.components.LocalPanelRowSubtitleColor.current
            .takeOrElse { playerPanelGrey(NuvioTheme.extendedColors.textSecondary) },
        maxLines = if (focused) 3 else 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = NuvioTheme.spacing.xxs)
    )
}
