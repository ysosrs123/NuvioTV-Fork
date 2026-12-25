package com.nuvio.tv.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.PlayerPanelRow
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncDetails
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncPreferences
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncState
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncStatusIndicator
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncStatusMark
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncSyncedSubtitle
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncVia
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.keepLtr
import com.nuvio.tv.ui.v2.components.arcInset
import com.nuvio.tv.ui.v2.components.playerPanelGrey
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay

private const val SYNC_MARKER_HOLD_MS = 4_000L
private const val SYNC_MARKER_MAX_MS = 120_000L

/** What the "Subtitle sync" row says; [delayAsEnd] when there is no auto sync result to show. */
internal data class SubtitleSyncRowInfo(
    val state: AutoSyncState?,
    val source: AutoSyncVia?,
    val shiftMs: Long?,
    val delayMs: Int,
    val delayAsEnd: Boolean,
)

private fun AutoSyncState.matched() =
    this == AutoSyncState.SYNCED || this == AutoSyncState.PARTIAL || this == AutoSyncState.NOT_NEEDED

internal fun subtitleSyncRowInfo(
    addonUrl: String?,
    autoSyncOn: Boolean,
    state: AutoSyncState?,
    via: AutoSyncVia?,
    details: AutoSyncDetails?,
    positionMs: Long,
    delayMs: Int,
): SubtitleSyncRowInfo {
    if (addonUrl == null || !autoSyncOn || state == null) {
        return SubtitleSyncRowInfo(null, null, null, delayMs, delayAsEnd = true)
    }
    val source = via?.takeIf { state.matched() }
    val shift = details
        ?.takeIf { source != null && it.applied && it.url == addonUrl && it.via == source }
        ?.offsetMsAt(positionMs)
    return SubtitleSyncRowInfo(state, source, shift, delayMs, delayAsEnd = false)
}

/** The sync choices the page offers: none for built-in subtitles or with auto sync off in settings. */
internal fun subtitleSyncPageChoices(
    addonUrl: String?,
    panel: SubtitleSyncPanelState?,
    state: AutoSyncState?,
    via: AutoSyncVia?,
    embeddedSynced: Boolean,
): List<SubtitleSyncAction> {
    val current = panel?.takeIf { addonUrl != null && it.subtitleUrl == addonUrl } ?: return emptyList()
    return subtitleSyncActions(current, state, via, embeddedSynced)
}

internal enum class SubtitleSyncStatKind { SOURCE, OFFSET, OFFSET_KEPT, SPEED, SEGMENTS, COVERAGE, USER_DELAY }

internal data class SubtitleSyncStat(val kind: SubtitleSyncStatKind, val value: String, val via: AutoSyncVia? = null)

internal fun subtitleSyncStats(
    via: AutoSyncVia?,
    details: AutoSyncDetails?,
    positionMs: Long,
    delayMs: Int,
    locale: Locale = Locale.getDefault(),
): List<SubtitleSyncStat> = buildList {
    via?.let { add(SubtitleSyncStat(SubtitleSyncStatKind.SOURCE, "", it)) }
    details?.let { info ->
        add(
            SubtitleSyncStat(
                if (info.applied) SubtitleSyncStatKind.OFFSET else SubtitleSyncStatKind.OFFSET_KEPT,
                formatSyncOffset(info.offsetMsAt(positionMs), locale),
            )
        )
        val speedPercent = (info.scaleAt(positionMs) - 1.0) * 100.0
        if (abs(speedPercent) >= 0.05) {
            add(SubtitleSyncStat(SubtitleSyncStatKind.SPEED, String.format(locale, "%+.2f%%", speedPercent)))
        }
        if (info.segments.size > 1) {
            add(SubtitleSyncStat(SubtitleSyncStatKind.SEGMENTS, info.segments.size.toString()))
        }
        info.coveragePercent?.let { add(SubtitleSyncStat(SubtitleSyncStatKind.COVERAGE, "$it%")) }
    }
    if (delayMs != 0) add(SubtitleSyncStat(SubtitleSyncStatKind.USER_DELAY, formatSyncOffset(delayMs.toLong(), locale)))
}

internal fun formatSyncOffset(offsetMs: Long, locale: Locale = Locale.getDefault()): String =
    if (abs(offsetMs) < 1_000L) {
        String.format(locale, "%+d ms", offsetMs)
    } else {
        String.format(locale, "%+.2f s", offsetMs / 1_000.0)
    }

internal fun subtitleDelayText(delayMs: Int): String = when {
    delayMs > 0 -> "+${delayMs}ms"
    delayMs < 0 -> "${delayMs}ms"
    else -> "0ms"
}

@Composable
private fun sourceLabel(via: AutoSyncVia): String = stringResource(
    if (via == AutoSyncVia.AUDIO) R.string.subtitle_sync_source_audio else R.string.subtitle_sync_source_embedded
)

@Composable
internal fun SubtitleSyncRow(
    addonUrl: String?,
    delayMs: Int,
    positionMs: () -> Long,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    val status by AutoSyncSyncedSubtitle.status.collectAsState()
    val details by AutoSyncSyncedSubtitle.details.collectAsState()
    val autoSyncOn by AutoSyncPreferences.enabled.collectAsState()
    val current = status?.takeIf { addonUrl != null && it.url == addonUrl }
    val position = remember(current, details) { positionMs() }
    val info = subtitleSyncRowInfo(addonUrl, autoSyncOn, current?.state, current?.via, details, position, delayMs)
    val state = info.state
    val end = if (state == null) subtitleDelayText(info.delayMs).keepLtr() else stringResource(autoSyncLabel(state))
    val parts = buildList {
        info.source?.let { source ->
            add(listOfNotNull(sourceLabel(source), info.shiftMs?.let { formatSyncOffset(it).keepLtr() }).joinToString(" \u00b7 "))
        }
        if (!info.delayAsEnd && info.delayMs != 0) {
            add("${stringResource(R.string.subtitle_sync_stat_user_delay)} ${formatSyncOffset(info.delayMs.toLong()).keepLtr()}")
        }
    }
    PlayerPanelRow(
        title = stringResource(R.string.subtitle_sync_panel_title),
        titleEnd = end,
        subtitle = parts.joinToString(" \u00b7 ").ifEmpty { null },
        selected = false,
        onClick = onClick,
        focusRequester = focusRequester,
        trailing = state?.let { @Composable { _: Boolean -> AutoSyncStatusMark(it) } }
    )
}

private fun autoSyncLabel(state: AutoSyncState): Int = when (state) {
    AutoSyncState.SYNCED -> R.string.autosync_status_synced
    AutoSyncState.PARTIAL -> R.string.autosync_status_partial
    AutoSyncState.NOT_NEEDED -> R.string.autosync_status_not_needed
    AutoSyncState.IN_PROGRESS -> R.string.autosync_status_in_progress
    AutoSyncState.NO_FIT -> R.string.autosync_status_no_fit
    AutoSyncState.NO_REFERENCE -> R.string.autosync_status_no_reference
    AutoSyncState.FAILED -> R.string.autosync_status_failed
    AutoSyncState.DISABLED -> R.string.autosync_status_disabled
}

/** The sync page's rows, inside the subtitle panel's list. */
internal fun LazyListScope.subtitleSyncPage(
    addonUrl: String?,
    panel: SubtitleSyncPanelState?,
    delayMs: Int,
    positionMs: () -> Long,
    firstRowFocus: FocusRequester,
    onChoice: (SubtitleSyncAction) -> Unit,
    onAdjustDelay: () -> Unit,
    onSyncLine: () -> Unit,
) {
    item(key = "sync_status") {
        SubtitleSyncStatusBlock(addonUrl = addonUrl, panel = panel, delayMs = delayMs, positionMs = positionMs)
    }
    item(key = "sync_choices") {
        val status by AutoSyncSyncedSubtitle.status.collectAsState()
        val embeddedSyncedUrls by AutoSyncSyncedSubtitle.embeddedSyncedUrls.collectAsState()
        val current = status?.takeIf { addonUrl != null && it.url == addonUrl }
        val choices = subtitleSyncPageChoices(
            addonUrl = addonUrl,
            panel = panel,
            state = current?.state,
            via = current?.via,
            embeddedSynced = addonUrl != null && addonUrl in embeddedSyncedUrls,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEachIndexed { index, action ->
                val (title, description) = when (action) {
                    SubtitleSyncAction.FORCE_AUDIO -> R.string.subtitle_sync_force_audio to R.string.subtitle_sync_force_audio_desc
                    SubtitleSyncAction.USE_EMBEDDED -> R.string.subtitle_sync_use_embedded to R.string.subtitle_sync_use_embedded_desc
                    SubtitleSyncAction.DISABLE -> R.string.subtitle_sync_disable to R.string.subtitle_sync_disable_desc
                    SubtitleSyncAction.ENABLE -> R.string.subtitle_sync_enable to R.string.subtitle_sync_enable_desc
                }
                PlayerPanelRow(
                    title = stringResource(title),
                    subtitle = stringResource(description),
                    titleMaxLines = 2,
                    subtitleMaxLines = 2,
                    selected = false,
                    onClick = { onChoice(action) },
                    focusRequester = if (index == 0) firstRowFocus else null
                )
            }
            PlayerPanelRow(
                title = stringResource(R.string.subtitle_sync_adjust_delay),
                titleEnd = subtitleDelayText(delayMs).keepLtr(),
                selected = false,
                onClick = onAdjustDelay,
                focusRequester = if (choices.isEmpty()) firstRowFocus else null
            )
            PlayerPanelRow(
                title = stringResource(R.string.player_sync_line),
                subtitle = stringResource(R.string.subtitle_timing_press_sync),
                subtitleMaxLines = 2,
                selected = false,
                onClick = onSyncLine
            )
        }
    }
}

@Composable
private fun SubtitleSyncStatusBlock(
    addonUrl: String?,
    panel: SubtitleSyncPanelState?,
    delayMs: Int,
    positionMs: () -> Long,
) {
    if (addonUrl == null) {
        Text(
            text = stringResource(R.string.subtitle_auto_sync_select_addon_track),
            style = MaterialTheme.typography.bodySmall,
            color = playerPanelGrey(Color.White.copy(alpha = 0.6f)),
            modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 10.dp)
        )
        return
    }
    val status by AutoSyncSyncedSubtitle.status.collectAsState()
    val details by AutoSyncSyncedSubtitle.details.collectAsState()
    val current = status?.takeIf { it.url == addonUrl }
    val turnedOff = panel?.override == AutoSyncOverride.DISABLED
    val position = remember(current, details) { positionMs() }
    val stats = subtitleSyncStats(
        via = current?.via?.takeIf { !turnedOff },
        details = details?.takeIf { !turnedOff && it.url == addonUrl && it.via == current?.via },
        positionMs = position,
        delayMs = delayMs,
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        current?.let {
            AutoSyncStatusIndicator(it.state, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp))
        }
        if (stats.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .fillMaxWidth()
                    .arcInset(RoundedCornerShape(NuvioTheme.radii.md), Color.White.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                stats.forEach { stat ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(statLabel(stat.kind)),
                            style = MaterialTheme.typography.bodySmall,
                            color = playerPanelGrey(Color.White.copy(alpha = 0.6f)),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = stat.via?.let { sourceLabel(it) } ?: stat.value.keepLtr(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

private fun statLabel(kind: SubtitleSyncStatKind): Int = when (kind) {
    SubtitleSyncStatKind.SOURCE -> R.string.subtitle_sync_stat_source
    SubtitleSyncStatKind.OFFSET -> R.string.subtitle_sync_stat_offset
    SubtitleSyncStatKind.OFFSET_KEPT -> R.string.subtitle_sync_stat_offset_kept
    SubtitleSyncStatKind.SPEED -> R.string.subtitle_sync_stat_speed
    SubtitleSyncStatKind.SEGMENTS -> R.string.subtitle_sync_stat_segments
    SubtitleSyncStatKind.COVERAGE -> R.string.subtitle_sync_stat_coverage
    SubtitleSyncStatKind.USER_DELAY -> R.string.subtitle_sync_stat_user_delay
}

/** The status mark on the film after a sync choice: shown while the sync runs, then the result for a few seconds. */
@Composable
internal fun SubtitleSyncStatusMarker(
    subtitleUrl: String?,
    visible: Boolean,
    onHidden: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status by AutoSyncSyncedSubtitle.status.collectAsState()
    val state = status?.takeIf { subtitleUrl != null && it.url == subtitleUrl }?.state
    LaunchedEffect(subtitleUrl, state) {
        if (subtitleUrl == null) return@LaunchedEffect
        delay(if (state == AutoSyncState.IN_PROGRESS) SYNC_MARKER_MAX_MS else SYNC_MARKER_HOLD_MS)
        onHidden()
    }
    AnimatedVisibility(
        visible = visible && subtitleUrl != null && state != null,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(400)),
        modifier = modifier
    ) {
        state?.let { AutoSyncStatusIndicator(it) }
    }
}
