package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.StatsPanelCorner
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.components.nuvioGlass
import com.nuvio.tv.ui.v2.components.playerStatsLabel
import com.nuvio.tv.ui.v2.components.readablePlayerControls

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.Text
import androidx.tv.material3.LocalTextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import com.nuvio.tv.R
import java.io.File

/** Quality judgement for a stats row. NONE = informational, no opinion. */
enum class StatsDot { NONE, GOOD, WARN, BAD }

data class StatsRow(
    val label: String,
    val value: String,
    val dot: StatsDot = StatsDot.NONE,
    val marquee: Boolean = false
)

/**
 * One sampled frame of the live playback stats HUD. Rows are
 * pre-formatted label/value/dot triples so this composable stays dumb; all
 * sampling, formatting and threshold judgement happens in
 * PlayerViewModel.samplePlaybackStats() and the row builders it calls.
 */
data class PlaybackStatsSample(
    val isExoPlayer: Boolean,
    val engineLabel: String,
    val sections: List<StatsSection>
)

/** Section a stats row belongs to; declaration order is display order in the HUD. */
enum class StatsGroup(val header: String) {
    PLAYBACK("Playback"),
    SOURCE("Source"),
    VIDEO("Video"),
    AUDIO("Audio"),
    NETWORK("Network"),
    SYSTEM("System")
}

/** A titled group of stats rows, rendered under an eyebrow header + hairline rule. */
data class StatsSection(
    val group: StatsGroup,
    val rows: List<StatsRow>
)

private val STATS_GROUP_BY_LABEL: Map<String, StatsGroup> = buildMap {
    put("Position", StatsGroup.PLAYBACK)
    listOf("Add-on", "Provider", "Server", "Source host", "File", "Size", "File bitrate")
        .forEach { put(it, StatsGroup.SOURCE) }
    listOf("Video", "HDR", "V bitrate", "DV", "DV HDR", "DV CM", "DV levels", "DV L1", "DV L5", "Format",
        "Decoder", "Dropped", "Frame lead", "Display", "Measured")
        .forEach { put(it, StatsGroup.VIDEO) }
    listOf("Audio", "A bitrate", "Underruns", "Route", "A jitter", "A filler", "A clock")
        .forEach { put(it, StatsGroup.AUDIO) }
    listOf("Buffer", "Back buffer", "Speed", "Connections", "Requests", "Ping", "Request", "Rate limit", "Hedge", "Load errors", "Loaded", "Rebuffers", "Pos. freeze", "Server latency", "Mux estimate",
        USENET_ARTICLES_LABEL, USENET_FIRST_BYTE_LABEL, USENET_ERRORS_LABEL)
        .forEach { put(it, StatsGroup.NETWORK) }
    listOf("App CPU", "Memory", CHIP_TEMP_LABEL, DEVICE_TEMP_LABEL, "CPU clock")
        .forEach { put(it, StatsGroup.SYSTEM) }
}

/**
 * Buckets a flat, emission-ordered row list into display sections. Order within a
 * section is preserved from emission. Owner-removed rows are projected out; the
 * whole-file mux average is named File bitrate. An unmapped label falls to SYSTEM so a newly
 * added row can never silently vanish. Empty sections are dropped (no bare header).
 */
internal fun buildStatsSections(rows: List<StatsRow>): List<StatsSection> {
    val presented = rows.filterNot { it.label in setOf("A bitrate", "Network reads", "Cache/local reads") }
        .map { if (it.label == "Mux bitrate") it.copy(label = "File bitrate") else it }
        .map { row -> statsLatinDigits(row.value).let { if (it === row.value) row else row.copy(value = it) } }
    val byGroup = presented.groupBy { STATS_GROUP_BY_LABEL[it.label] ?: StatsGroup.SYSTEM }
    return StatsGroup.values().mapNotNull { g -> byGroup[g]?.let { StatsSection(g, it) } }
}

/**
 * All quality thresholds for the HUD dots in one place so retuning is a
 * one-line patch. Recency-windowed dots (dropped frames, underruns, stalls)
 * go red only when the counter increased within RECENT_EVENT_WINDOW_MS.
 */
internal object PlaybackStatsThresholds {
    const val RECENT_EVENT_WINDOW_MS = 30_000L
    // Tuned for high-bitrate remuxes, where the loader cannot get 20 s ahead during
    // dense action even on an adequate link (the scene's instantaneous demand meets or
    // beats delivered rate), so the old 20/5 pair sat amber through most of such a film
    // and never discriminated a low-but-fine 6 s from a stall-imminent 0.1 s. 10/3
    // makes the dot track stall risk: green when comfortable (dialogue holds >=10 s),
    // amber getting-low, red genuine risk. Low-bitrate streams still hold 45 s and stay
    // green, so nothing regresses there.
    const val BUFFER_GOOD_SECONDS = 10.0
    const val BUFFER_WARN_SECONDS = 3.0
    const val BUFFER_STARTUP_GRACE_MS = 10_000L
    const val BUFFER_EOF_GUARD_MS = 5_000L
    const val SPEED_RATIO_WARN = 1.0
    const val CPU_GOOD_PERCENT = 30
    const val CPU_BAD_PERCENT = 60
    const val FPS_MATCH_TOLERANCE = 0.02f

    // Measured mux (V bitrate). Bytes and media time accumulate per HUD tick; a jump
    // in buffered position larger than MUX_MAX_MEDIA_DELTA_MS in one ~1 s tick cannot
    // be a legitimate buffer fill (it would need tens of gigabits per second) and is
    // therefore a seek, which starts a fresh measurement epoch.
    const val MUX_MIN_MEDIA_MS = 5_000L
    const val MUX_MAX_MEDIA_DELTA_MS = 60_000L

    // Windowed ("now") mux rate. The HUD keeps the last MUX_WINDOW_TICKS running-total
    // snapshots (one per ~1 s tick) and divides the byte span by the media span across
    // them, provided that media span is at least MUX_WINDOW_MIN_MEDIA_MS. A ~10 s window
    // is long enough to smooth per-GOP swing but short enough to expose a scene change.
    const val MUX_WINDOW_TICKS = 10
    const val MUX_WINDOW_MIN_MEDIA_MS = 3_000L

    // No 720p-or-better stream muxes below a megabit, and no SD stream below a fifth
    // of one. A figure under the floor for its resolution means the byte counter is not
    // seeing the source's traffic, and the row says so instead of printing the number.
    // The floor is resolution-aware so a genuinely poor SD source is not misreported as
    // a broken instrument.
    const val MUX_IMPLAUSIBLE_FLOOR_BPS = 1_000_000L
    const val MUX_IMPLAUSIBLE_FLOOR_SD_BPS = 200_000L
    const val MUX_FLOOR_HD_MIN_HEIGHT = 720

    // SoC thermal row. Degree thresholds follow a common Amlogic vendor HAL throttle
    // ladder (light 65 / moderate 75 / severe 95 / emergency 105 / shutdown 120 C; such
    // a box idles around 66 C, so "light" is normal operation): amber at moderate, red
    // at severe. Headroom is normalised by the framework so 1.0 = severe on whatever
    // device this runs on (0.1 = 3 C); amber within 3 C of it. The degree pair can differ per device.
    // Audio-clock jitter: deviation of reported audio position from wall clock. A healthy
    // passthrough clock tracks within a few ms; a failing TrueHD passthrough clock can jump
    // ~50-57 ms about 30 times a second while every other counter reads clean.
    // The jitter dot is driven by 1 s-window drift (see PlaybackSpeedAwareAudioSink).
    // A clean playback has |drift| p90 around 23 ms/s.
    const val AUDIO_DRIFT_GOOD_MS = 40L
    const val AUDIO_DRIFT_BAD_MS = 100L

    const val SOC_TEMP_WARN_C = 75f
    const val SOC_TEMP_BAD_C = 95f
    const val THERMAL_HEADROOM_WARN = 0.90f
    const val THERMAL_HEADROOM_BAD = 1.0f
}


/** Fixed HUD width; toggling stats never changes the player control layout. */
internal val StatsPanelWidth = 380.dp

/** In the strip a value that is still too long after the short wording takes a second line, right under the first. */
private const val STRIP_VALUE_LINES = 2

/** Label column of the corner panels. */
private val StatsLabelWidth = 88.dp

/** Short enough to stay on one line with four-digit figures on any box. */
internal fun memoryRowText(heapUsedMb: Long, heapMaxMb: Long, nativeMb: Long): String =
    "Java $heapUsedMb/$heapMaxMb MB · native $nativeMb MB"

/** The System section's file, allocator and thermal figures, read off the main thread. */
internal data class SystemStatsReading(
    val cpuPercent: Int?,
    val heapUsedMb: Long,
    val heapMaxMb: Long,
    val nativeMb: Long,
    val thermal: PlaybackThermalSampler.Reading?,
    val clock: PlaybackCpuClockSampler.Reading?
)

internal fun systemStatsRows(reading: SystemStatsReading): List<StatsRow> {
    val t = PlaybackStatsThresholds
    val rows = mutableListOf<StatsRow>()
    reading.cpuPercent?.let { pct ->
        val dot = when {
            pct < t.CPU_GOOD_PERCENT -> StatsDot.GOOD
            pct <= t.CPU_BAD_PERCENT -> StatsDot.WARN
            else -> StatsDot.BAD
        }
        rows += StatsRow("App CPU", "$pct %", dot)
    }
    rows += StatsRow(
        "Memory",
        memoryRowText(reading.heapUsedMb, reading.heapMaxMb, reading.nativeMb),
        StatsDot.NONE
    )
    // Temperature: the chip's own reading when sysfs is app-readable, otherwise derived from the
    // framework's headroom (see PlaybackThermalSampler). Hidden when neither source answers.
    reading.thermal?.let(::thermalStatsRow)?.let { rows += it }
    // CPU clock / throttle. No app-visible SoC temperature exists on some boxes (only a
    // TYPE_CPU sensor, which getThermalHeadroom ignores; sysfs thermal is SELinux-blocked),
    // so this reads cpufreq instead: the SoC throttles by capping clock frequency, and the
    // cap (scaling_max_freq) dropping below the hardware max is the throttle signal. Red
    // when capped. Hidden when cpufreq is unreadable.
    reading.clock?.let { clock ->
        val dot = if (clock.isThrottled) StatsDot.BAD else StatsDot.GOOD
        rows += StatsRow(
            "CPU clock",
            String.format(
                java.util.Locale.ROOT,
                "%.2f GHz · cap %.2f GHz",
                clock.currentKHz / 1_000_000f,
                clock.capKHz / 1_000_000f
            ),
            dot
        )
    }
    return rows
}

/** The panel is English, so its figures read 0 to 9 with a decimal point in every app language. */
internal fun statsLatinDigits(value: String): String {
    if (value.none { it.code > 0x7F && (Character.isDigit(it) || it in LOCALE_NUMBER_MARKS) }) return value
    val out = StringBuilder(value.length)
    for (c in value) {
        when {
            c == '\u066B' -> out.append('.')
            c == '\u066C' -> out.append(',')
            c in BIDI_MARKS -> Unit
            c.code > 0x7F && Character.isDigit(c) -> out.append('0' + Character.digit(c, 10))
            else -> out.append(c)
        }
    }
    return out.toString()
}

private const val BIDI_MARKS = "\u200E\u200F\u061C"
private const val LOCALE_NUMBER_MARKS = "\u066B\u066C" + BIDI_MARKS

/** Compact is a view of the same sample; full mode always retains every row. */
internal fun visibleStatsSections(sections: List<StatsSection>, compact: Boolean): List<StatsSection> {
    if (!compact) return sections
    val labels = setOf("Position", "Video", "HDR", "DV", "DV HDR", "Audio", "Route", "Speed", "Connections", USENET_ARTICLES_LABEL, "Buffer", "Dropped", "Underruns", "Display")
    return sections.mapNotNull { section ->
        section.rows.filter { it.label in labels }.takeIf { it.isNotEmpty() }
            ?.let { section.copy(rows = it) }
    }
}

@Composable
fun PlaybackStatsOverlay(
    visible: Boolean,
    sample: PlaybackStatsSample?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    corner: StatsPanelCorner = StatsPanelCorner.DEFAULT,
    hideWhenOverflowing: Boolean = false
) {
    val isV2 = LocalV2Appearance.current != null
    AnimatedVisibility(
        visible = visible && sample != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        // English rows lay out left to right in every app language, so a right-to-left language cannot reorder them.
        val onLeftEdge = (LocalLayoutDirection.current == LayoutDirection.Rtl) != corner.isStart
        CompositionLocalProvider(
            LocalLayoutDirection provides LayoutDirection.Ltr,
            LocalTextStyle provides LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
        ) {
            StatsPanelLadder(
                sections = visibleStatsSections(sample?.sections.orEmpty(), compact),
                footer = if (sample?.isExoPlayer == false) stringResource(R.string.player_stats_unavailable_mpv) else null,
                isV2 = isV2,
                corner = corner,
                hideWhenOverflowing = hideWhenOverflowing,
                onLeftEdge = onLeftEdge
            )
        }
    }
}

private class StatsLadderMemory {
    var available = -1
    var level: StatsPanelLevel? = null
    var columnOf: Map<String, Int> = emptyMap()
}

private const val FOOTER_KEY = "footer"

/**
 * Lays the panel out by its measured height against the room below its top edge: the full panel,
 * then denser rows, then further columns towards the centre of the screen.
 */
@Composable
private fun StatsPanelLadder(
    sections: List<StatsSection>,
    footer: String?,
    isV2: Boolean,
    corner: StatsPanelCorner,
    hideWhenOverflowing: Boolean,
    onLeftEdge: Boolean
) {
    val memory = remember { StatsLadderMemory() }
    val dense = remember(sections) { denseStatsSections(sections) }
    val stripSections = remember(sections, corner.isStrip) {
        if (corner.isStrip) stripStatsSections(sections) else emptyList()
    }
    val stripLabelWidth = rememberStripLabelWidth()
    val spacing = NuvioTheme.spacing
    val panelShape = RoundedCornerShape(NuvioTheme.radii.sm)
    SubcomposeLayout { constraints ->
        val gap = spacing.xxs.roundToPx()
        val padV = spacing.sm.roundToPx()
        val padH = spacing.md.roundToPx()
        val columnGap = spacing.sm.roundToPx()
        val strip = corner.isStrip && constraints.hasBoundedWidth
        val stripColumns = if (strip) STRIP_COLUMN_GROUPS.size else 1
        val panelWidth = if (strip) {
            statsStripColumnWidth(constraints.maxWidth, stripColumns, columnGap)
        } else {
            StatsPanelWidth.roundToPx()
        }
        val item = Constraints(maxWidth = (panelWidth - 2 * padH).coerceAtLeast(0))
        val stripLabel = statsStripLabelWidth(stripLabelWidth.roundToPx(), item.maxWidth).toDp()
        val available = if (constraints.hasBoundedHeight) {
            constraints.maxHeight - spacing.sm.roundToPx()
        } else {
            Int.MAX_VALUE
        }
        val maxColumns = if (constraints.hasBoundedWidth) {
            ((constraints.maxWidth + columnGap) / (panelWidth + columnGap)).coerceAtLeast(1)
        } else {
            1
        }
        if (available != memory.available) {
            memory.available = available
            memory.level = null
            memory.columnOf = emptyMap()
        }

        val footerPlaceable = footer?.let { text ->
            subcompose(FOOTER_KEY) { StatsFooterLine(text) }.first().measure(item)
        }
        fun measureSet(tag: String, set: List<StatsSection>): List<Pair<Placeable, List<Placeable>>> =
            set.mapIndexed { si, section ->
                subcompose("$tag-h$si") { StatsSectionHeader(section.group, isV2) }.first().measure(item) to
                    statsRowKeys(section.rows).mapIndexed { ri, key ->
                        subcompose("$tag-r$si-$key") {
                            if (strip) StatsRowLine(section.rows[ri], strip = true, labelWidth = stripLabel)
                            else StatsRowLine(section.rows[ri])
                        }.first().measure(item)
                    }
            }
        fun blocksOf(set: List<StatsSection>, measured: List<Pair<Placeable, List<Placeable>>>): List<StatsBlockHeights> =
            set.mapIndexed { i, section ->
                StatsBlockHeights(section.group.name, measured[i].first.height, measured[i].second.map { it.height })
            } + listOfNotNull(footerPlaceable?.let { StatsBlockHeights(FOOTER_KEY, null, listOf(it.height)) })

        val stripMeasured = if (strip) measureSet("strip", stripSections) else emptyList()
        val stripBlocks = if (strip) blocksOf(stripSections, stripMeasured) else emptyList()
        val full = if (strip) stripMeasured else measureSet("full", sections)
        val fullBlocks = if (strip) stripBlocks else blocksOf(sections, full)
        val denseMeasured by lazy { measureSet("dense", dense) }
        val denseBlocks by lazy { blocksOf(dense, denseMeasured) }
        val rowStep = (full.flatMap { it.second }.maxOfOrNull { it.height } ?: 0) + gap
        val hysteresis = rowStep + spacing.sm.roundToPx()
        val level = when {
            strip -> StatsPanelLevel.DENSE
            else -> statsPanelLevel(
                fullHeight = statsColumnHeight(fullBlocks, statsSingleColumn(fullBlocks), gap, padV),
                denseHeight = { statsColumnHeight(denseBlocks, statsSingleColumn(denseBlocks), gap, padV) },
                available = available,
                previous = memory.level,
                hysteresis = hysteresis
            )
        }
        val tag = when {
            strip -> "strip"
            level == StatsPanelLevel.FULL -> "full"
            else -> "dense"
        }
        val shown = when {
            strip -> stripSections
            level == StatsPanelLevel.FULL -> sections
            else -> dense
        }
        val measured = when {
            strip -> stripMeasured
            level == StatsPanelLevel.FULL -> full
            else -> denseMeasured
        }
        val blocks = when {
            strip -> stripBlocks
            level == StatsPanelLevel.FULL -> fullBlocks
            else -> denseBlocks
        }
        val columns = when {
            strip && stripColumns == STRIP_COLUMN_GROUPS.size && stripSections.isNotEmpty() ->
                stripFixedColumns(stripSections.map { it.group }, stripBlocks)
            strip -> balancedStatsColumns(stripBlocks, gap, padV, stripColumns, available)
                ?: flowStatsColumns(stripBlocks, available, gap, padV, stripColumns)
            level == StatsPanelLevel.COLUMNS ->
                flowStatsColumns(blocks, available, gap, padV, maxColumns, memory.columnOf, hysteresis)
            else -> listOf(statsSingleColumn(blocks))
        }
        memory.level = level
        memory.columnOf = statsColumnOf(blocks, columns)

        val heights = columns.map { statsColumnHeight(blocks, it, gap, padV) }
        val stripWidth = if (strip) {
            constraints.maxWidth
        } else {
            columns.size * panelWidth + (columns.size - 1).coerceAtLeast(0) * columnGap
        }
        val backgroundSizes = if (strip) {
            listOf(stripWidth to (heights.maxOrNull() ?: 0))
        } else {
            heights.map { panelWidth to it }
        }
        val backgrounds = backgroundSizes.mapIndexed { c, (backgroundWidth, height) ->
            subcompose("panel-$c") {
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (isV2) Modifier.nuvioGlass(GlassRole.HUD, overFilm = true) else Modifier.background(
                            color = com.nuvio.tv.ui.v2.components.arcSurfaceColor(Color.Black.copy(alpha = 0.7f)),
                            shape = panelShape
                        ))
                )
            }.first().measure(Constraints.fixed(backgroundWidth, height))
        }
        val columnItems = columns.mapIndexed { c, chunks ->
            chunks.flatMap { chunk ->
                if (chunk.block >= shown.size) return@flatMap listOfNotNull(footerPlaceable)
                val (header, rows) = measured[chunk.block]
                val head = if (chunk.from == 0) {
                    header
                } else {
                    subcompose("$tag-h${chunk.block}-c$c") { StatsSectionHeader(shown[chunk.block].group, isV2) }
                        .first().measure(item)
                }
                listOf(head) + rows.subList(chunk.from, chunk.to)
            }
        }
        val width = stripWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = (heights.maxOrNull() ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        val hidden = hideWhenOverflowing && statsPanelOverflows(heights, available)
        layout(width, height) {
            if (hidden) return@layout
            if (strip) backgrounds.first().placeRelative(0, 0)
            columnItems.forEachIndexed { c, items ->
                val x = statsColumnX(c, width, panelWidth, columnGap, fromEnd = !onLeftEdge && !strip)
                val top = if (corner.isTop) 0 else (height - heights[c]).coerceAtLeast(0)
                if (!strip) backgrounds[c].placeRelative(x, top)
                var y = top + padV
                items.forEachIndexed { i, placeable ->
                    if (i > 0) y += gap
                    placeable.placeRelative(x + padH, y)
                    y += placeable.height
                }
            }
        }
    }
}

@Composable
private fun StatsSectionHeader(group: StatsGroup, isV2: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)) {
        Text(
            text = group.header.uppercase(),
            color = if (readablePlayerControls()) Color.White else if (isV2) NuvioTheme.colors.TextSecondary else Color.White.copy(alpha = 0.5f),
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.5.sp
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(com.nuvio.tv.ui.v2.components.arcControlLine(Color.White.copy(alpha = 0.12f)))
        )
    }
}

@Composable
private fun StatsRowLine(row: StatsRow, strip: Boolean = false, labelWidth: Dp = StatsLabelWidth) {
    val firstLine = rememberStatsFirstLineHeight()
    Row(
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier.height(firstLine),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(
                        color = when (row.dot) {
                            StatsDot.GOOD -> NuvioTheme.colors.Success
                            StatsDot.WARN -> NuvioTheme.colors.Warning
                            StatsDot.BAD -> NuvioTheme.colors.Error
                            StatsDot.NONE -> Color.Transparent
                        },
                        shape = CircleShape
                    )
            )
        }
        Text(
            text = row.label,
            color = playerStatsLabel(0.6f),
            fontSize = 10.sp,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(labelWidth)
        )
        if (strip) {
            val oneLine = row.label == STRIP_FILE_LABEL
            Text(
                text = if (oneLine) row.value else statsWrapFriendly(row.value),
                color = Color.White,
                fontSize = 10.sp,
                lineHeight = with(LocalDensity.current) { firstLine.toSp() },
                maxLines = if (oneLine) 1 else STRIP_VALUE_LINES,
                softWrap = !oneLine,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        } else if (row.marquee) {
            Text(
                text = row.value,
                color = Color.White,
                fontSize = 10.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .weight(1f)
                    .basicMarquee(
                        iterations = STATS_MARQUEE_PASSES,
                        velocity = 20.dp,
                        initialDelayMillis = 2000
                    )
            )
        } else {
            Text(
                text = statsWrapFriendly(row.value),
                color = Color.White,
                fontSize = 10.sp,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** Every label the strip can show, so its label column keeps one width when rows come and go during a film. */
internal val STRIP_KNOWN_LABELS: List<String> =
    (STATS_GROUP_BY_LABEL.keys + STRIP_LINE_MERGES.map { it.label }).distinct()

/** The widest label the strip can show; the layout caps it at a share of each column. */
@Composable
private fun rememberStripLabelWidth(): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = 10.sp))
    val density = LocalDensity.current
    return remember(style, density) {
        val widest = STRIP_KNOWN_LABELS.maxOf { measurer.measure(it, style, maxLines = 1).size.width }
        with(density) { widest.toDp() } + 1.dp
    }
}

/** Height of one line of the 10 sp row text as it is drawn here, so the dot sits on the first line at any font size. */
@Composable
private fun rememberStatsFirstLineHeight(): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = 10.sp))
    val density = LocalDensity.current
    return remember(style, density) {
        with(density) { measurer.measure("Ag", style, maxLines = 1).size.height.toDp() }
    }
}

@Composable
private fun StatsFooterLine(text: String) {
    Text(
        text = text,
        color = playerStatsLabel(0.7f),
        fontSize = 10.sp,
        style = LocalTextStyle.current.copy(textDirection = TextDirection.Content)
    )
}

/**
 * Samples this process's own CPU usage from /proc/self/stat deltas. Global
 * /proc/stat is not readable on modern Android, so this is app CPU only
 * (normalised to total capacity across all cores); the hardware video
 * decoder's load does not appear here.
 */
internal class ProcessCpuSampler {
    private var lastCpuTicks: Long = -1L
    private var lastElapsedMs: Long = -1L
    private val clockTicksPerSecond: Long =
        try {
            android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK)
        } catch (_: Throwable) {
            100L
        }
    private val cores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    /** App CPU as a whole percentage of total capacity, or null until the second sample. */
    fun samplePercent(): Int? {
        val ticks = readOwnCpuTicks() ?: return null
        val nowMs = SystemClock.elapsedRealtime()
        val result = if (lastCpuTicks >= 0L && nowMs > lastElapsedMs) {
            val cpuMs = (ticks - lastCpuTicks) * 1000.0 / clockTicksPerSecond
            val wallMs = (nowMs - lastElapsedMs).toDouble()
            ((cpuMs / (wallMs * cores)) * 100.0).toInt().coerceIn(0, 100)
        } else {
            null
        }
        lastCpuTicks = ticks
        lastElapsedMs = nowMs
        return result
    }

    private fun readOwnCpuTicks(): Long? = try {
        val stat = File("/proc/self/stat").readText()
        // utime and stime are stat fields 14 and 15 (1-indexed). The comm field
        // is parenthesised and may contain spaces, so index from after the ')':
        // the first post-comm field is field 3, putting utime/stime at split
        // indices 11 and 12.
        val fields = stat.substringAfterLast(')').trim().split(' ')
        val utime = fields.getOrNull(11)?.toLongOrNull() ?: return null
        val stime = fields.getOrNull(12)?.toLongOrNull() ?: return null
        utime + stime
    } catch (_: Throwable) {
        null
    }
}

/** The Back buffer row: what the player was built to keep behind the playhead. */
internal fun backBufferKeptText(backBufferMs: Int): String {
    val ms = backBufferMs.coerceAtLeast(0)
    return if (ms % 1000 == 0) "${ms / 1000} s kept" else String.format(java.util.Locale.ROOT, "%.1f s kept", ms / 1000.0)
}

/** One pass shows the whole value; every pass draws on every frame, so a long file name never keeps the panel busy. */
internal const val STATS_MARQUEE_PASSES = 1

/** Slot keys by row label, so a row that moves or a value that changes keeps its slot (and its finished scroll). */
internal fun statsRowKeys(rows: List<StatsRow>): List<String> {
    val seen = HashMap<String, Int>()
    return rows.map { row ->
        val n = seen.merge(row.label, 1, Int::plus) ?: 1
        if (n == 1) row.label else "${row.label}#$n"
    }
}
