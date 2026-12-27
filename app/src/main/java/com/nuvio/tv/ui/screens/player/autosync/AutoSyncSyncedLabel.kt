package com.nuvio.tv.ui.screens.player.autosync

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncDisabled
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioPrimitives
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.smallText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal enum class AutoSyncState { IN_PROGRESS, SYNCED, PARTIAL, NOT_NEEDED, NO_FIT, NO_REFERENCE, FAILED, DISABLED }

internal enum class AutoSyncVia { EMBEDDED, AUDIO }

internal data class AutoSyncSegment(val fromMediaMs: Long, val scale: Double, val shiftMs: Double)

internal data class AutoSyncDetails(
    val url: String,
    val via: AutoSyncVia,
    val segments: List<AutoSyncSegment>,
    val applied: Boolean = true,
    val coveragePercent: Int? = null,
) {
    fun offsetMsAt(positionMs: Long): Long {
        val segment = segments.lastOrNull { it.fromMediaMs <= positionMs } ?: segments.first()
        val subtitleMs = (positionMs - segment.shiftMs) / segment.scale
        return (positionMs - subtitleMs).roundToLong()
    }

    fun scaleAt(positionMs: Long): Double =
        (segments.lastOrNull { it.fromMediaMs <= positionMs } ?: segments.first()).scale
}

internal fun AutoSyncTimelineRetimeResult.toAutoSyncDetails(url: String, applied: Boolean) = AutoSyncDetails(
    url = url,
    via = AutoSyncVia.EMBEDDED,
    segments = buildList {
        add(AutoSyncSegment(fromMediaMs = 0L, scale = alignmentScale, shiftMs = alignmentInterceptMs))
        for (edit in edits) {
            val totalShift = alignmentInterceptMs + edit.shiftMs
            val mediaMs = (edit.startMs.toDouble() * alignmentScale + totalShift)
                .roundToLong()
                .coerceAtLeast(0L)
            add(AutoSyncSegment(fromMediaMs = mediaMs, scale = alignmentScale, shiftMs = totalShift))
        }
    },
    applied = applied,
    coveragePercent = (targetCoverage * 100).roundToInt().coerceIn(0, 100),
)

/**
 * Where AutoSync, or the audio sync after it, stands with the add-on subtitle it last handled.
 * Cleared whenever the sidecar starts or stops a subtitle, since that renders the original timing again.
 */
internal object AutoSyncSyncedSubtitle {
    class Status(val url: String, val state: AutoSyncState, val via: AutoSyncVia = AutoSyncVia.EMBEDDED)

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status.asStateFlow()

    private val _embeddedSyncedUrls = MutableStateFlow<Set<String>>(emptySet())

    private val _details = MutableStateFlow<AutoSyncDetails?>(null)
    val details: StateFlow<AutoSyncDetails?> = _details.asStateFlow()

    fun publish(details: AutoSyncDetails?) {
        _details.value = details
    }

    val embeddedSyncedUrls: StateFlow<Set<String>> = _embeddedSyncedUrls.asStateFlow()

    fun start(subtitleUrl: String, via: AutoSyncVia = AutoSyncVia.EMBEDDED): Status {
        _details.value = null
        return Status(subtitleUrl, AutoSyncState.IN_PROGRESS, via).also { _status.value = it }
    }

    fun mark(
        subtitleUrl: String,
        state: AutoSyncState = AutoSyncState.SYNCED,
        via: AutoSyncVia = AutoSyncVia.EMBEDDED,
    ): Status {
        val next = Status(subtitleUrl, state, via)
        _status.value = next
        if (
            via == AutoSyncVia.EMBEDDED &&
            (state == AutoSyncState.SYNCED || state == AutoSyncState.PARTIAL || state == AutoSyncState.NOT_NEEDED)
        ) {
            _embeddedSyncedUrls.value = _embeddedSyncedUrls.value + subtitleUrl
        }
        return next
    }

    fun fail(run: Status?) {
        if (run != null) _status.compareAndSet(run, Status(run.url, AutoSyncState.FAILED, run.via))
    }

    fun end(run: Status?) {
        if (run != null) _status.compareAndSet(run, null)
    }

    fun clear() {
        _status.value = null
        _details.value = null
    }
}

internal class AutoSyncStatusLook(val icon: ImageVector, val color: Color, val label: Int)

@Composable
internal fun autoSyncStatusLook(state: AutoSyncState): AutoSyncStatusLook {
    val colors = NuvioTheme.colors
    return when (state) {
        AutoSyncState.SYNCED -> AutoSyncStatusLook(Icons.Default.Check, colors.Success, R.string.autosync_status_synced)
        AutoSyncState.PARTIAL -> AutoSyncStatusLook(Icons.Default.PriorityHigh, colors.Warning, R.string.autosync_status_partial)
        AutoSyncState.NOT_NEEDED -> AutoSyncStatusLook(
            Icons.AutoMirrored.Filled.ArrowForward,
            colors.TextSecondary,
            R.string.autosync_status_not_needed,
        )
        AutoSyncState.IN_PROGRESS -> AutoSyncStatusLook(Icons.Default.Sync, colors.Warning, R.string.autosync_status_in_progress)
        AutoSyncState.NO_FIT -> AutoSyncStatusLook(Icons.Default.PriorityHigh, NuvioPrimitives.violet300, R.string.autosync_status_no_fit)
        AutoSyncState.NO_REFERENCE -> AutoSyncStatusLook(
            Icons.Default.Remove,
            colors.TextSecondary,
            R.string.autosync_status_no_reference,
        )
        AutoSyncState.FAILED -> AutoSyncStatusLook(Icons.Default.Close, colors.Error, R.string.autosync_status_failed)
        AutoSyncState.DISABLED -> AutoSyncStatusLook(Icons.Default.SyncDisabled, colors.TextSecondary, R.string.autosync_status_disabled)
    }
}

/** The round status mark on its own, as the subtitle panel's sync row carries it. */
@Composable
internal fun AutoSyncStatusMark(state: AutoSyncState, modifier: Modifier = Modifier) {
    val look = autoSyncStatusLook(state)
    Box(
        modifier = modifier
            .size(16.dp)
            .background(look.color.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (state == AutoSyncState.IN_PROGRESS) {
            SpinningStatusIcon(look.icon, look.color)
        } else {
            Icon(
                imageVector = look.icon,
                contentDescription = null,
                tint = look.color,
                modifier = Modifier.size(10.dp),
            )
        }
    }
}

@Composable
internal fun AutoSyncStatusIndicator(subtitleUrl: String?, modifier: Modifier = Modifier) {
    val status by AutoSyncSyncedSubtitle.status.collectAsState()
    val state = status?.takeIf { subtitleUrl != null && it.url == subtitleUrl }?.state ?: return
    AutoSyncStatusIndicator(state, modifier)
}

@Composable
internal fun AutoSyncStatusIndicator(state: AutoSyncState, modifier: Modifier = Modifier) {
    val look = autoSyncStatusLook(state)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AutoSyncStatusMark(state)
        Column {
            Text(
                text = stringResource(R.string.autosync_status_title),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = smallText(9.sp), lineHeight = smallText(9.sp) * (4f / 3f)),
                color = NuvioTheme.colors.TextTertiary,
            )
            Text(
                text = stringResource(look.label),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = smallText(11.sp),
                    lineHeight = smallText(11.sp) * (14f / 11f),
                    fontWeight = FontWeight.SemiBold,
                ),
                color = look.color,
            )
        }
    }
}

@Composable
private fun SpinningStatusIcon(icon: ImageVector, tint: Color) {
    val angle by rememberInfiniteTransition(label = "autosync_status").animateFloat(
        initialValue = 0f,
        targetValue = -360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1_200, easing = LinearEasing)),
        label = "autosync_status_angle",
    )
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .size(10.dp)
            .graphicsLayer { rotationZ = angle },
    )
}
