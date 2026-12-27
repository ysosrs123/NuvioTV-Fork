package com.nuvio.tv.ui.components

import com.nuvio.tv.ui.v2.components.arcInset
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.core.stream.SourcePrefetchPhase
import com.nuvio.tv.core.stream.SourcePrefetchSignal
import com.nuvio.tv.core.stream.showsReadyTick
import com.nuvio.tv.ui.theme.NuvioMotion
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.smallText
import com.nuvio.tv.domain.model.DebridStreamAudioChannel
import com.nuvio.tv.domain.model.DebridStreamAudioTag
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.DebridStreamVisualTag

private val SOURCE_CHIP_GAP = 9.dp
private val SOURCE_OUTLINES = listOf(30.dp, 60.dp, 40.dp, 56.dp, 38.dp, 76.dp)
private val SOURCE_OUTLINE_HEIGHT = 20.dp
private const val SOURCE_SWEEP_MS = 2400
private const val SOURCE_FILL_MS = 480
private const val SOURCE_CHIP_STEP_MS = 45
private const val SOURCE_CHIP_FADE_MS = 150

/** Opacity of the chip at [index] when the found source has filled in to [fill] (0 to 1), first chip first. */
internal fun sourceChipAlpha(fill: Float, index: Int): Float {
    val lastStart = SOURCE_FILL_MS - SOURCE_CHIP_FADE_MS
    val start = (index * SOURCE_CHIP_STEP_MS).coerceAtMost(lastStart)
    return ((fill * SOURCE_FILL_MS - start) / SOURCE_CHIP_FADE_MS).coerceIn(0f, 1f)
}

/** How much light an outline centred at [centre] gets while the sweep is at [sweep], both 0 to 1 along the row. */
internal fun sourceSweepLight(sweep: Float, centre: Float): Float =
    (1f - kotlin.math.abs(sweep - centre) * 4.5f).coerceAtLeast(0f)

/**
 * The details-page source line (fork feature), one line high in every state. Searching: outlines of
 * chips with a light passing through them and how many sources have answered. Found: the chips of the
 * locally ranked auto-play winner fill in, or a tick when the badges are hidden. Nothing found: a hint.
 * [waiting] keeps the searching look before the first signal arrives; without one the hint shows.
 *
 * Badge order per the signed row rules: resolution, source, one video-tech
 * badge (DV wins), audio codec, Atmos, channels, then the release-group chip.
 */
@Composable
fun SourceBadgeRow(
    signal: () -> SourcePrefetchSignal?,
    modifier: Modifier = Modifier,
    showBadges: Boolean = true,
    waiting: Boolean = false,
    badgeHeight: androidx.compose.ui.unit.Dp = 22.dp
) {
    val current = signal()
    val found = current?.phase == SourcePrefetchPhase.RANKED || current?.phase == SourcePrefetchPhase.READY
    val searching = if (current == null) waiting else current.phase == SourcePrefetchPhase.SEARCHING
    val fill = remember { Animatable(if (found) 1f else 0f) }
    val filling = remember { derivedStateOf { fill.value < 1f } }
    LaunchedEffect(found) {
        if (found) fill.animateTo(1f, tween(SOURCE_FILL_MS, easing = LinearEasing)) else fill.snapTo(0f)
    }
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        if (searching || (found && filling.value)) {
            SourceSearching(
                signal = signal,
                showOutlines = showBadges,
                sweeping = searching,
                modifier = Modifier.graphicsLayer {
                    alpha = if (found) (1f - fill.value * SOURCE_FILL_MS / SOURCE_CHIP_FADE_MS).coerceAtLeast(0f) else 1f
                }
            )
        }
        when {
            found && current != null -> SourceFound(current, badgeHeight, if (filling.value) ({ fill.value }) else null)
            current?.phase == SourcePrefetchPhase.EMPTY || (current == null && !waiting) -> {
                val shown = remember { Animatable(0f) }
                LaunchedEffect(Unit) { shown.animateTo(1f, tween(NuvioMotion.tokens.durations.fast)) }
                SourceLineText(
                    stringResource(R.string.details_source_line_none),
                    Modifier.graphicsLayer { alpha = shown.value }
                )
            }
        }
    }
}

@Composable
private fun SourceLineText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        color = NuvioTheme.extendedColors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun SourceSearching(
    signal: () -> SourcePrefetchSignal?,
    showOutlines: Boolean,
    sweeping: Boolean,
    modifier: Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        if (showOutlines) SourceOutlines(sweeping)
        val now = signal()
        val counted = remember { arrayOfNulls<SourcePrefetchSignal>(1) }
        if (now?.phase == SourcePrefetchPhase.SEARCHING) counted[0] = now
        val last = counted[0]
        SourceLineText(
            if (last == null || last.asked == 0) {
                stringResource(R.string.details_source_line_searching)
            } else {
                pluralStringResource(R.plurals.details_source_line_count, last.asked, last.asked, last.answered)
            }
        )
    }
}

/** Outlines of a usual set of chips. The light is read while drawing, so the sweep repaints and never rebuilds. */
@Composable
private fun SourceOutlines(sweeping: Boolean) {
    val sweep = if (sweeping) {
        rememberInfiniteTransition(label = "sourceSweep").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = SOURCE_SWEEP_MS, easing = LinearEasing)),
            label = "sourceSweepPlace"
        )
    } else null
    val accent = NuvioTheme.colors.Secondary
    val width = SOURCE_OUTLINES.fold(SOURCE_CHIP_GAP * (SOURCE_OUTLINES.size - 1)) { sum, chip -> sum + chip }
    Canvas(modifier = Modifier.size(width, SOURCE_OUTLINE_HEIGHT)) {
        val line = 1.dp.toPx()
        val corner = CornerRadius(size.height / 2f)
        val stroke = Stroke(line)
        var start = 0f
        for (chip in SOURCE_OUTLINES) {
            val chipWidth = chip.toPx()
            val light = sweep?.let { sourceSweepLight(it.value, (start + chipWidth / 2f) / size.width) } ?: 0f
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - start - chipWidth else start
            if (light > 0f) {
                drawRoundRect(accent.copy(alpha = 0.1f * light), Offset(left, 0f), Size(chipWidth, size.height), corner)
            }
            drawRoundRect(
                Color.White.copy(alpha = 0.16f + 0.18f * light),
                Offset(left + line / 2f, line / 2f),
                Size(chipWidth - line, size.height - line),
                corner,
                stroke
            )
            start += chipWidth + SOURCE_CHIP_GAP.toPx()
        }
    }
}

@Composable
private fun SourceFound(
    signal: SourcePrefetchSignal,
    badgeHeight: androidx.compose.ui.unit.Dp,
    fill: (() -> Float)?
) {
    val first = if (fill == null) Modifier else Modifier.graphicsLayer { alpha = sourceChipAlpha(fill(), 0) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SOURCE_CHIP_GAP)
    ) {
        if (signal.showsReadyTick) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = NuvioTheme.colors.Success,
                modifier = first.size(18.dp)
            )
            if (signal.badgesHidden) {
                SourceLineText(stringResource(R.string.details_source_line_ready), first)
            }
        }
        if (signal.bestMatch && !signal.badgesHidden) {
            Text(
                text = stringResource(R.string.stream_tier_best),
                modifier = first,
                fontSize = smallText(13.sp),
                color = Color.White.copy(alpha = 0.75f),
                maxLines = 1
            )
        }
        SourceBadges(signal.facts, signal.badges, badgeHeight, signal.fileSizeBytes, signal.decimalFileSize, fill)
    }
}

@Composable
private fun SourceBadges(
    facts: DirectDebridStreamFilter.StreamFacts?,
    fusionBadges: List<com.nuvio.tv.domain.model.StreamBadge>,
    badgeHeight: androidx.compose.ui.unit.Dp,
    fileSizeBytes: Long?,
    decimalFileSize: Boolean,
    fill: (() -> Float)?
) {
    val useFusion = fusionBadges.isNotEmpty()
    val resources = if (useFusion) emptyList() else facts?.let(::sourceBadgeResources).orEmpty()
    val group = facts?.releaseGroup.orEmpty()
    val hasChip = group.isNotBlank()
    val size = fileSizeBytes?.takeIf { it > 0 }
    val tailCount = (if (hasChip) 1 else 0) + (if (size != null) 1 else 0)
    Layout(
        content = {
            if (useFusion) {
                for (badge in fusionBadges) {
                    StreamImportedBadgeChip(badge = badge)
                }
            } else {
                for (res in resources) {
                    Image(
                        painter = painterResource(id = res),
                        contentDescription = null,
                        modifier = Modifier.height(badgeHeight),
                        contentScale = ContentScale.FillHeight
                    )
                }
            }
            if (hasChip) {
                SourceMetadataChip(group)
            }
            size?.let { StreamFileSizeBadge(it, sourceLine = true, decimal = decimalFileSize) }
        }
    ) { measurables, constraints ->
        // Greedy channels-first tail-drop (signed row rule): the spinner/tick and the
        // release-group chip always render; badges are kept in their priority order
        // (res, src, tech, audio, Atmos, channels) until the width budget is spent, so
        // overflow sheds the tail - channels first - instead of clipping. Unbounded
        // width keeps everything.
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        val tail = placeables.takeLast(tailCount)
        val badges = placeables.dropLast(tailCount)
        val spacingPx = 9.dp.roundToPx()
        val budget = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val kept = mutableListOf<Placeable>()
        var used = tail.sumOf { it.width } + spacingPx * (tail.size - 1).coerceAtLeast(0)
        for (badge in badges) {
            val candidate = used + badge.width + if (used > 0) spacingPx else 0
            if (candidate > budget) break
            kept.add(badge)
            used = candidate
        }
        val rowWidth = used.coerceIn(constraints.minWidth, budget)
        val rowHeight = ((kept + tail).maxOfOrNull { it.height } ?: 0)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(rowWidth, rowHeight) {
            var x = 0
            (kept + tail).forEachIndexed { index, chip ->
                val y = (rowHeight - chip.height) / 2
                if (fill == null) {
                    chip.placeRelative(x, y)
                } else {
                    chip.placeRelativeWithLayer(x, y) { alpha = sourceChipAlpha(fill(), index) }
                }
                x += chip.width + spacingPx
            }
        }
    }
}

@Composable
internal fun SourceMetadataChip(label: String) {
    Text(label, fontSize = smallText(12.sp), color = Color.White.copy(alpha = .9f),
        modifier = Modifier.arcInset(RoundedCornerShape(999.dp), Color.White.copy(alpha = .08f))
            .padding(horizontal = 10.dp, vertical = 2.dp))
}

internal fun sourceBadgeResources(facts: DirectDebridStreamFilter.StreamFacts): List<Int> {
    val out = mutableListOf<Int>()
    when (facts.resolution) {
        DebridStreamResolution.P2160 -> out.add(R.drawable.badge_res_2160)
        DebridStreamResolution.P1080 -> out.add(R.drawable.badge_res_1080)
        DebridStreamResolution.P720 -> out.add(R.drawable.badge_res_720)
        DebridStreamResolution.P480 -> out.add(R.drawable.badge_res_480)
        else -> Unit
    }
    when (facts.quality) {
        DebridStreamQuality.BLURAY_REMUX -> out.add(R.drawable.badge_remux)
        DebridStreamQuality.BLURAY -> out.add(R.drawable.badge_bluray)
        DebridStreamQuality.WEB_DL -> out.add(R.drawable.badge_webdl)
        DebridStreamQuality.WEBRIP -> out.add(R.drawable.badge_webrip)
        DebridStreamQuality.HDTV -> out.add(R.drawable.badge_hdtv)
        DebridStreamQuality.DVDRIP -> out.add(R.drawable.badge_dvdrip)
        else -> Unit
    }
    val v = facts.visualTags
    when {
        DebridStreamVisualTag.DV in v || DebridStreamVisualTag.DV_ONLY in v || DebridStreamVisualTag.HDR_DV in v ->
            out.add(R.drawable.badge_dv)
        DebridStreamVisualTag.HDR10_PLUS in v -> out.add(R.drawable.badge_hdr10_plus)
        DebridStreamVisualTag.HDR10 in v -> out.add(R.drawable.badge_hdr10)
        DebridStreamVisualTag.HDR in v || DebridStreamVisualTag.HDR_ONLY in v -> out.add(R.drawable.badge_hdr)
        else -> Unit
    }
    val a = facts.audioTags
    when {
        DebridStreamAudioTag.TRUEHD in a -> out.add(R.drawable.badge_truehd)
        DebridStreamAudioTag.DTS_HD_MA in a -> out.add(R.drawable.badge_dts_hd_ma)
        DebridStreamAudioTag.DTS_X in a -> out.add(R.drawable.badge_dts_x)
        DebridStreamAudioTag.DTS_HD in a -> out.add(R.drawable.badge_dts_hd)
        DebridStreamAudioTag.DD_PLUS in a -> out.add(R.drawable.badge_ddp)
        DebridStreamAudioTag.DTS in a || DebridStreamAudioTag.DTS_ES in a -> out.add(R.drawable.badge_dts)
        DebridStreamAudioTag.DD in a -> out.add(R.drawable.badge_dd)
        else -> Unit
    }
    if (DebridStreamAudioTag.ATMOS in a) out.add(R.drawable.badge_atmos)
    val ch = facts.audioChannels
    when {
        DebridStreamAudioChannel.CH_7_1 in ch -> out.add(R.drawable.badge_ch_7_1)
        DebridStreamAudioChannel.CH_5_1 in ch -> out.add(R.drawable.badge_ch_5_1)
        else -> Unit
    }
    return out
}
