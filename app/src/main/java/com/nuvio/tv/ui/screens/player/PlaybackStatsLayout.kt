package com.nuvio.tv.ui.screens.player

internal const val STATS_EVENTS_LABEL = "Events"
internal const val STATS_CPU_LABEL = "CPU"

/** Longer merged lines scroll instead of wrapping. */
internal const val DENSE_MARQUEE_LENGTH = 40

/** One denser line: the rows in [parts] that are present share a line named [label], at the first one's place. */
internal class StatsLineMerge(
    val label: String,
    val parts: List<String>,
    val text: (Map<String, StatsRow>) -> String
)

private fun Map<String, StatsRow>.v(label: String): String = getValue(label).value

private val JITTER_SHORT = Regex("""avg (\d+) ms/s · max (\d+)""")

private fun bufferWithBack(rows: Map<String, StatsRow>): String {
    val buffer = rows.v("Buffer")
    val back = rows.v("Back buffer").removeSuffix(" kept") + " back"
    return listOf(buffer.substringBefore(" · "), back, buffer.substringAfter(" · ", ""))
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
}

private fun cpuClockShort(row: StatsRow): String {
    val current = row.value.substringBefore(" · ")
    val cap = row.value.substringAfter(" · cap ", "").removeSuffix(" GHz")
    return if (row.dot == StatsDot.BAD && cap.isNotEmpty()) "$current (cap $cap)" else current
}

internal val STATS_LINE_MERGES: List<StatsLineMerge> = listOf(
    StatsLineMerge("Add-on", listOf("Add-on", "Provider")) { "${it.v("Add-on")} · ${it.v("Provider")}" },
    StatsLineMerge("Size", listOf("Size", "File bitrate")) {
        "${it.v("Size")} · ${it.v("File bitrate").replace(" average", " avg")}"
    },
    StatsLineMerge("Video", listOf("Video", "HDR")) {
        it.v("Video").split(" · ").take(2).joinToString(" · ") + " · " + it.v("HDR")
    },
    StatsLineMerge("DV CM", listOf("DV CM", "DV levels")) { "${it.v("DV CM")} · ${it.v("DV levels")}" },
    StatsLineMerge("Dropped", listOf("Dropped", "Frame lead")) { "${it.v("Dropped")} · lead ${it.v("Frame lead")}" },
    StatsLineMerge("Display", listOf("Display", "Measured")) {
        "${it.v("Display")} · measured ${it.v("Measured").substringBefore(' ')}"
    },
    StatsLineMerge("Underruns", listOf("Underruns", "A jitter")) {
        val jitter = it.v("A jitter")
        val short = JITTER_SHORT.find(jitter)?.let { m -> "${m.groupValues[1]}/${m.groupValues[2]} ms" } ?: jitter
        "${it.v("Underruns")} · jitter $short"
    },
    StatsLineMerge("A filler", listOf("A filler", "A clock")) { "${it.v("A filler")} · clock ${it.v("A clock")}" },
    StatsLineMerge("Buffer", listOf("Buffer", "Back buffer"), ::bufferWithBack),
    StatsLineMerge("Speed", listOf("Speed", "Connections")) { "${it.v("Speed")} · ${it.v("Connections")}" },
    StatsLineMerge("Rate limit", listOf("Rate limit", "Hedge")) { "${it.v("Rate limit")} · hedge ${it.v("Hedge")}" },
    StatsLineMerge(STATS_EVENTS_LABEL, listOf("Rebuffers", "Load errors", "Pos. freeze")) { rows ->
        listOfNotNull(
            rows["Rebuffers"]?.let { "rebuffers " + it.value.replace(" total", "") },
            rows["Load errors"]?.let { "load err ${it.value}" },
            rows["Pos. freeze"]?.let { "freeze ${it.value}" }
        ).joinToString(" · ")
    },
    StatsLineMerge(STATS_CPU_LABEL, listOf("App CPU", "CPU clock", CHIP_TEMP_LABEL, DEVICE_TEMP_LABEL)) { rows ->
        listOfNotNull(
            rows["App CPU"]?.value,
            rows["CPU clock"]?.let(::cpuClockShort),
            rows[CHIP_TEMP_LABEL]?.value,
            rows[DEVICE_TEMP_LABEL]?.let { "device ${it.value}" }
        ).joinToString(" · ")
    }
)

internal fun worstStatsDot(dots: List<StatsDot>): StatsDot = dots.maxByOrNull { it.ordinal } ?: StatsDot.NONE

/** The panel's denser view of the same sections; the sample itself keeps every row apart. */
internal fun denseStatsSections(
    sections: List<StatsSection>,
    merges: List<StatsLineMerge> = STATS_LINE_MERGES
): List<StatsSection> = sections.map { it.copy(rows = denseStatsRows(it.rows, merges)) }

private fun denseStatsRows(rows: List<StatsRow>, merges: List<StatsLineMerge>): List<StatsRow> {
    val byLabel = rows.associateBy { it.label }
    val merged = HashSet<String>()
    val out = ArrayList<StatsRow>(rows.size)
    for (row in rows) {
        if (row.label in merged) continue
        val merge = merges.firstOrNull { row.label in it.parts }
        val present = merge?.parts?.mapNotNull { byLabel[it] }.orEmpty()
        if (merge == null || present.size < 2) {
            out += row
            continue
        }
        present.forEach { merged += it.label }
        val text = merge.text(present.associateBy { it.label })
        out += StatsRow(
            label = merge.label,
            value = text,
            dot = worstStatsDot(present.map { it.dot }),
            marquee = present.any { it.marquee } || text.length > DENSE_MARQUEE_LENGTH
        )
    }
    return out
}

/** Ladder steps, least compact first. */
internal enum class StatsPanelLevel { FULL, DENSE, COLUMNS }

/**
 * Full panel when it fits, else denser rows, else columns. Going back to a less compact step needs
 * [hysteresis] spare, so a row that comes and goes at the limit does not flip the layout each tick.
 */
internal fun statsPanelLevel(
    fullHeight: Int,
    denseHeight: () -> Int,
    available: Int,
    previous: StatsPanelLevel?,
    hysteresis: Int
): StatsPanelLevel {
    fun fits(height: Int, level: StatsPanelLevel): Boolean =
        height <= available - if (previous != null && level < previous) hysteresis else 0
    return when {
        fits(fullHeight, StatsPanelLevel.FULL) -> StatsPanelLevel.FULL
        fits(denseHeight(), StatsPanelLevel.DENSE) -> StatsPanelLevel.DENSE
        else -> StatsPanelLevel.COLUMNS
    }
}

/** Measured heights of one section: its header block (null for a footer) and each row. */
internal data class StatsBlockHeights(val key: String, val header: Int?, val rows: List<Int>)

/** Rows [from] until [to] of block [block], drawn under the block's header. */
internal data class StatsChunk(val block: Int, val from: Int, val to: Int)

internal fun statsChunkHeight(blocks: List<StatsBlockHeights>, chunk: StatsChunk, gap: Int): Int {
    val block = blocks[chunk.block]
    val items = (if (block.header != null) 1 else 0) + (chunk.to - chunk.from)
    if (items == 0) return 0
    return (block.header ?: 0) + (chunk.from until chunk.to).sumOf { block.rows[it] } + gap * (items - 1)
}

internal fun statsColumnHeight(blocks: List<StatsBlockHeights>, chunks: List<StatsChunk>, gap: Int, padding: Int): Int =
    2 * padding + chunks.sumOf { statsChunkHeight(blocks, it, gap) } + gap * (chunks.size - 1).coerceAtLeast(0)

internal fun statsSingleColumn(blocks: List<StatsBlockHeights>): List<StatsChunk> =
    blocks.mapIndexed { i, block -> StatsChunk(i, 0, block.rows.size) }

/**
 * Sections flow into further columns as they stop fitting; a section is split only when it is taller
 * than a column on its own. [previous] holds the column each section started in last time: a section
 * moves back into an earlier column only with [hysteresis] to spare.
 */
internal fun flowStatsColumns(
    blocks: List<StatsBlockHeights>,
    available: Int,
    gap: Int,
    padding: Int,
    maxColumns: Int,
    previous: Map<String, Int> = emptyMap(),
    hysteresis: Int = 0
): List<List<StatsChunk>> {
    val limit = available - 2 * padding
    val columns = mutableListOf(mutableListOf<StatsChunk>())
    var used = 0
    fun place(chunk: StatsChunk) {
        if (columns.last().isNotEmpty()) used += gap
        used += statsChunkHeight(blocks, chunk, gap)
        columns.last() += chunk
    }
    fun nextColumn(): Boolean {
        if (columns.size >= maxColumns.coerceAtLeast(1)) return false
        columns += mutableListOf<StatsChunk>()
        used = 0
        return true
    }
    blocks.forEachIndexed { index, block ->
        var from = 0
        while (true) {
            val rest = StatsChunk(index, from, block.rows.size)
            val empty = columns.last().isEmpty()
            val extra = statsChunkHeight(blocks, rest, gap) + if (empty) 0 else gap
            val margin = if (!empty && (previous[block.key] ?: 0) > columns.lastIndex) hysteresis else 0
            if (used + extra <= limit - margin) {
                place(rest)
                break
            }
            if (!empty) {
                if (nextColumn()) continue
                place(rest)
                break
            }
            if (columns.size >= maxColumns || block.rows.size - from <= 1) {
                place(rest)
                break
            }
            var to = from + 1
            while (to < block.rows.size && statsChunkHeight(blocks, StatsChunk(index, from, to + 1), gap) <= limit) to++
            place(StatsChunk(index, from, to))
            if (to >= block.rows.size) break
            from = to
            nextColumn()
        }
    }
    return columns.filter { it.isNotEmpty() }
}

/** Columns start at the panel's own screen edge and grow towards the middle. */
internal fun statsColumnX(column: Int, width: Int, panelWidth: Int, columnGap: Int, fromEnd: Boolean): Int =
    if (fromEnd) width - (column + 1) * panelWidth - column * columnGap else column * (panelWidth + columnGap)

internal fun statsPanelOverflows(columnHeights: List<Int>, available: Int): Boolean =
    (columnHeights.maxOrNull() ?: 0) > available

/** How far a panel in a bottom corner sits above the screen edge: clear of the controls, the button or card beside it, and the seek bar. */
internal fun statsBottomClearance(controlsPx: Float, besidePx: Float, seekPx: Float): Float =
    maxOf(controlsPx, besidePx, seekPx, 0f)

/**
 * Top of the subtitle area above the screen edge, from the same bottom offset the player view applies, with room for
 * two lines at the current text size. A bottom stats panel stays above it.
 */
internal fun statsSubtitleClearance(
    screenHeightPx: Float,
    verticalOffset: Int,
    textSizePx: Float,
    innerPaddingPx: Float,
    gapPx: Float
): Float {
    if (screenHeightPx <= 0f) return 0f
    val extra = (screenHeightPx * (verticalOffset / 400f)).coerceAtLeast(0f)
    val fraction = (0.06f + verticalOffset / 250f).coerceIn(0f, 0.4f)
    val bottom = extra + fraction * (screenHeightPx - extra)
    val block = SUBTITLE_LINES_KEPT_CLEAR * textSizePx * SUBTITLE_LINE_HEIGHT + 2 * innerPaddingPx
    return bottom + block + gapPx
}

private const val SUBTITLE_LINES_KEPT_CLEAR = 2
private const val SUBTITLE_LINE_HEIGHT = 1.25f

/** Width of each of the strip's [columns] across [width]; the strip keeps all of them at any scale or font size. */
internal fun statsStripColumnWidth(width: Int, columns: Int, columnGap: Int): Int =
    ((width - (columns - 1) * columnGap) / columns).coerceAtLeast(0)

/** The strip's label column: its widest label, but never more than a share of the row, so the values keep their room. */
internal fun statsStripLabelWidth(widestLabel: Int, rowWidth: Int): Int =
    minOf(widestLabel, (rowWidth * STRIP_LABEL_SHARE).toInt())

private const val STRIP_LABEL_SHARE = 0.36f

/** The lowest split of [blocks] into [columns] that fits under [limit], or null when none does. */
internal fun balancedStatsColumns(
    blocks: List<StatsBlockHeights>,
    gap: Int,
    padding: Int,
    columns: Int,
    limit: Int
): List<List<StatsChunk>>? {
    fun fits(height: Int): List<List<StatsChunk>>? =
        flowStatsColumns(blocks, height, gap, padding, columns).takeIf { split ->
            split.size <= columns && split.all { statsColumnHeight(blocks, it, gap, padding) <= height }
        }
    var best = fits(limit) ?: return null
    var low = statsColumnHeight(blocks, statsSingleColumn(blocks), gap, padding) / columns.coerceAtLeast(1)
    var high = limit
    while (low < high) {
        val mid = (low + high) / 2
        val split = fits(mid)
        if (split != null) {
            best = split
            high = mid
        } else {
            low = mid + 1
        }
    }
    return best
}

/** The column each block starts in, kept for the next layout pass. */
internal fun statsColumnOf(blocks: List<StatsBlockHeights>, columns: List<List<StatsChunk>>): Map<String, Int> =
    buildMap {
        columns.forEachIndexed { column, chunks ->
            chunks.forEach { putIfAbsent(blocks[it.block].key, column) }
        }
    }

private val NUMBER_BEFORE_UNIT = Regex("""(\d)\s(?=(?:nits|MB|GB|KB|fps|Hz|kHz|MHz|GHz|ms|s|ms/s|Mbit/s|kbit/s|kbps|Mbps|dB|°C|%|ch)(?![\p{L}\d]))""")

/**
 * A value that may wrap breaks between its parts, never between a number and its unit, and a continued line starts
 * with the separator instead of a line ending on it.
 */
internal fun statsWrapFriendly(value: String): String =
    value.replace(NUMBER_BEFORE_UNIT, "$1\u00A0").replace(" · ", " ·\u00A0")

/** Where the title block above the player controls starts, measured up from the bottom edge, and which half it sits in. */
data class ControlsTitleBlock(val clearancePx: Float, val onLeft: Boolean)

/** A bottom panel on the same side as the title sits above it, so the logo, details line and badges stay readable. */
internal fun statsTitleClearance(panelOnLeft: Boolean, title: ControlsTitleBlock?, gapPx: Float): Float =
    if (title == null || title.clearancePx <= 0f || title.onLeft != panelOnLeft) 0f else title.clearancePx + gapPx

/** A start-aligned title sits on the left in left-to-right layouts and on the right in right-to-left ones. */
internal fun titleBlockOnLeft(rightToLeft: Boolean): Boolean = !rightToLeft

/** A narrow block is on the side whose screen edge it is nearer to. */
internal fun controlsBlockOnLeft(left: Float, right: Float, rootWidth: Float): Boolean = left <= rootWidth - right
