package com.nuvio.tv.ui.screens.player

import org.junit.Assert.*
import org.junit.Test

class StatsPanelLadderTest {
    // Pixels at density 3: a 14 dp header step, a 14.67 dp row step, 2 dp gaps, 8 dp vertical padding.
    private val header = 42
    private val row = 38
    private val gap = 6
    private val padding = 24
    private val hysteresis = row + gap + 24

    private fun availableFor(screenDp: Int) = (screenDp - 16) * 3
    private fun columnsFor(screenDp: Int) = ((screenDp * 16 / 9 - 16 + 8) * 3) / ((380 + 8) * 3)

    private fun blocks(sections: List<StatsSection>) =
        sections.map { StatsBlockHeights(it.group.name, header, it.rows.map { row }) }

    private fun stackHeight(sections: List<StatsSection>): Int {
        val b = blocks(sections)
        return statsColumnHeight(b, statsSingleColumn(b), gap, padding)
    }

    private fun level(sections: List<StatsSection>, screenDp: Int, previous: StatsPanelLevel? = null) =
        statsPanelLevel(
            stackHeight(sections),
            { stackHeight(denseStatsSections(sections)) },
            availableFor(screenDp),
            previous,
            hysteresis
        )

    private fun r(label: String, value: String, dot: StatsDot = StatsDot.NONE, marquee: Boolean = false) =
        StatsRow(label, value, dot, marquee)

    private val w = StatsDot.WARN
    private val g = StatsDot.GOOD

    private val felCase = buildStatsSections(listOf(
        r("Position", "1:12:40 / 2:43:47"),
        r("Add-on", "Torrentio"), r("Provider", "Real-Debrid"), r("Server", "42.download.real-debrid.com"),
        r("File", "Blade.Runner.2049.2017.2160p.UHD.BluRay.REMUX.DV.FEL.mkv", marquee = true),
        r("Size", "72.41 GB"), r("File bitrate", "59.6 Mbit/s average"),
        r("Video", "3840×2160 · 23.976 fps · dvhe.07.06"), r("HDR", "Dolby Vision"),
        r("DV", "Profile 7.06 FEL · RPU + BL + EL"),
        r("DV HDR", "MaxCLL 1000 · MaxFALL 255 · MDL 4000/0.005 nits", marquee = true),
        r("DV CM", "v4.0"), r("DV levels", "L1 L2 L5 L6 L9 L11"),
        r("DV L1", "max 612 · avg 18.4 nits"), r("DV L5", "3840×1600 · 2.40:1"),
        r("Format", "BL 10-bit 4:2:0 · EL 10-bit 1920×1080 · HDMI DV std RGB 8-bit", marquee = true),
        r("Decoder", "Arc FEL · c2.amlogic.hevc.decoder"),
        r("Dropped", "3 · skipped 0", w), r("Frame lead", "+38.2 ms", g),
        r("Display", "3840×2160 · 23.976 Hz", g), r("Measured", "23.976 Hz"),
        r("Audio", "TrueHD Atmos · 8ch · 48 kHz · passthrough · IEC", g, marquee = true),
        r("Underruns", "0 · native 0", g), r("Route", "HDMI · 0 changes"),
        r("A jitter", "drift avg 44 ms/s · max 112 · 9 ev", w), r("A filler", "while playing 2", w),
        r("A clock", "steadied", w),
        r("Buffer", "4.1 s ahead", w), r("Back buffer", "1.5 s kept"), r("Speed", "98.2 Mbit/s", g),
        r("Connections", "6 × 24 MB · auto"), r("Requests", "4 of 8 · 24.6 Mbit/s each", marquee = true),
        r("Server latency", "186 ms", w), r("Rate limit", "recovered · 2 × 429", w), r("Hedge", "1 restarts", w),
        r("Load errors", "1", w), r("Rebuffers", "1 (3.2 s total)", w), r("Pos. freeze", "1 (longest 0.8 s)", w),
        r("App CPU", "22 %", g), r("Memory", "Java 141/384 MB · native 402 MB"),
        r(CHIP_TEMP_LABEL, "61.5 °C", g), r("CPU clock", "1.91 GHz · cap 1.91 GHz", g)
    ))

    private val dvCase = buildStatsSections(listOf(
        r("Position", "41:12 / 2:46:55"),
        r("Add-on", "Torrentio"), r("Provider", "TorBox"), r("Server", "store-014.wnam.tb-cdn.io"),
        r("File", "Dune.Part.Two.2024.2160p.UHD.BluRay.REMUX.DV.mkv", marquee = true),
        r("Size", "64.89 GB"), r("File bitrate", "55.7 Mbit/s average"),
        r("Video", "3840×2160 · 23.976 fps · dolby-vision"), r("HDR", "Dolby Vision"),
        r("DV", "Profile 7.6 MEL → 8.1"), r("Format", "10-bit 4:2:0 · HDMI DV std RGB 8-bit"),
        r("Decoder", "c2.amlogic.dolby-vision.dvhe.decoder"),
        r("Dropped", "1 · skipped 0", w), r("Frame lead", "+40.6 ms", g),
        r("Display", "3840×2160 · 23.976 Hz", g), r("Measured", "23.976 Hz · mode change"),
        r("Audio", "TrueHD · 8ch · 48 kHz · passthrough · IEC", g, marquee = true),
        r("Underruns", "0 · native 0", g), r("Route", "HDMI · 0 changes"),
        r("A jitter", "drift avg 52 ms/s · max 131 · 12 ev", w), r("A filler", "while playing 1", w),
        r("A clock", "steadied", w),
        r("Buffer", "3.4 s ahead", w), r("Back buffer", "1.5 s kept"), r("Speed", "63.5 Mbit/s", w),
        r("Connections", "5 × 24 MB · auto"), r("Requests", "3 of 8 · 26.0 Mbit/s each", marquee = true),
        r("Server latency", "302 ms", w), r("Rate limit", "recovered · 3 × 429", w), r("Hedge", "2 restarts", w),
        r("Load errors", "2", w), r("Rebuffers", "2 (6.4 s total)", w), r("Pos. freeze", "1 (longest 1.2 s)", w),
        r("App CPU", "16 %", g), r("Memory", "Java 114/384 MB · native 329 MB"),
        r(CHIP_TEMP_LABEL, "50.2 °C", g), r("CPU clock", "2.40 GHz · cap 2.40 GHz", g)
    ))

    private val usenetCase = buildStatsSections(listOf(
        r("Position", "41:12 / 2:46:55"),
        r("Add-on", "Built-in Usenet"), r("Provider", "Newshosting (99%) · Eweka (100%)", marquee = true),
        r("File", "Dune.Part.Two.2024.2160p.UHD.BluRay.REMUX.DV.mkv", marquee = true),
        r("Size", "64.89 GB"), r("File bitrate", "55.7 Mbit/s average"),
        r("Video", "3840×2160 · 23.976 fps · dolby-vision"), r("HDR", "Dolby Vision"),
        r("DV", "Profile 7.6 MEL → 8.1"), r("Format", "10-bit 4:2:0"),
        r("Decoder", "c2.amlogic.dolby-vision.dvhe.decoder"),
        r("Dropped", "1 · skipped 0", w), r("Frame lead", "+40.6 ms", g),
        r("Display", "3840×2160 · 23.976 Hz", g), r("Measured", "23.976 Hz · mode change"),
        r("Audio", "TrueHD · 8ch · 48 kHz · passthrough · IEC", g, marquee = true),
        r("Underruns", "0 · native 0", g), r("Route", "HDMI · 0 changes"),
        r("A jitter", "drift avg 29 ms/s · max 75 · 5 ev", g),
        r("Buffer", "6.9 s ahead · missing articles", w, marquee = true), r("Back buffer", "1.5 s kept"),
        r("Speed", "71.4 Mbit/s"),
        r(USENET_ARTICLES_LABEL, "99.6 % · 212 missing, 180 filled", w), r(USENET_FIRST_BYTE_LABEL, "142 ms"),
        r(USENET_ERRORS_LABEL, "7 · Newshosting", w, marquee = true), r("Rebuffers", "2 (6.4 s total)", w),
        r("App CPU", "16 %", g), r("Memory", "Java 114/384 MB · native 329 MB"),
        r(CHIP_TEMP_LABEL, "50.2 °C", g), r("CPU clock", "2.40 GHz · cap 2.40 GHz", g)
    ))

    private fun rowCount(sections: List<StatsSection>) = sections.sumOf { it.rows.size }
    private fun line(sections: List<StatsSection>, label: String) = sections.flatMap { it.rows }.single { it.label == label }

    @Test fun worstCasesHaveTheRowCountsOfTheWriteUp() {
        assertEquals(42, rowCount(felCase))
        assertEquals(37, rowCount(dvCase))
        assertEquals(30, rowCount(usenetCase))
        assertEquals(27, rowCount(denseStatsSections(felCase)))
        assertEquals(23, rowCount(denseStatsSections(dvCase)))
        assertEquals(21, rowCount(denseStatsSections(usenetCase)))
    }

    @Test fun denseViewLeavesTheSampleApart() {
        val before = felCase.map { it.copy() }
        denseStatsSections(felCase)
        assertEquals(before, felCase)
        assertEquals(felCase.map { it.group }, denseStatsSections(felCase).map { it.group })
    }

    @Test fun felRowsStayVisibleAndCmSharesWithLevels() {
        val dense = denseStatsSections(felCase)
        assertEquals("v4.0 · L1 L2 L5 L6 L9 L11", line(dense, "DV CM").value)
        assertEquals("max 612 · avg 18.4 nits", line(dense, "DV L1").value)
        assertEquals("3840×1600 · 2.40:1", line(dense, "DV L5").value)
        assertTrue(line(dense, "DV HDR").marquee)
        val video = dense.single { it.group == StatsGroup.VIDEO }.rows.map { it.label }
        assertEquals(listOf("Video", "DV", "DV HDR", "DV CM", "DV L1", "DV L5", "Format", "Decoder", "Dropped", "Display"), video)
    }

    @Test fun mergedLinesReadAsBuilt() {
        val dense = denseStatsSections(felCase)
        assertEquals("Torrentio · Real-Debrid", line(dense, "Add-on").value)
        assertEquals("72.41 GB · 59.6 Mbit/s avg", line(dense, "Size").value)
        assertEquals("3840×2160 · 23.976 fps · Dolby Vision", line(dense, "Video").value)
        assertEquals("3 · skipped 0 · lead +38.2 ms", line(dense, "Dropped").value)
        assertEquals("3840×2160 · 23.976 Hz · measured 23.976", line(dense, "Display").value)
        assertEquals("0 · native 0 · jitter 44/112 ms", line(dense, "Underruns").value)
        assertEquals("while playing 2 · clock steadied", line(dense, "A filler").value)
        assertEquals("4.1 s ahead · 1.5 s back", line(dense, "Buffer").value)
        assertEquals("98.2 Mbit/s · 6 × 24 MB · auto", line(dense, "Speed").value)
        assertEquals("recovered · 2 × 429 · hedge 1 restarts", line(dense, "Rate limit").value)
        assertEquals("rebuffers 1 (3.2 s) · load err 1 · freeze 1 (longest 0.8 s)", line(dense, STATS_EVENTS_LABEL).value)
        assertEquals("22 % · 1.91 GHz · 61.5 °C", line(dense, STATS_CPU_LABEL).value)
        assertEquals(listOf("Underruns", "Route", "A filler"), dense.single { it.group == StatsGroup.AUDIO }.rows.drop(1).map { it.label })
    }

    @Test fun mergedDotTakesTheWorstPart() {
        val dense = denseStatsSections(felCase)
        assertEquals(StatsDot.WARN, line(dense, "Dropped").dot)
        assertEquals(StatsDot.WARN, line(dense, "Underruns").dot)
        assertEquals(StatsDot.GOOD, line(dense, STATS_CPU_LABEL).dot)
        val throttled = denseStatsSections(buildStatsSections(listOf(
            r("App CPU", "70 %", StatsDot.BAD), r("CPU clock", "1.20 GHz · cap 1.20 GHz", StatsDot.BAD),
            r(CHIP_TEMP_LABEL, "80.0 °C", w)
        )))
        assertEquals(StatsDot.BAD, line(throttled, STATS_CPU_LABEL).dot)
        assertEquals("70 % · 1.20 GHz (cap 1.20) · 80.0 °C", line(throttled, STATS_CPU_LABEL).value)
        assertEquals(StatsDot.BAD, worstStatsDot(listOf(StatsDot.NONE, StatsDot.BAD, StatsDot.GOOD)))
    }

    @Test fun aLonePartKeepsItsOwnLabel() {
        val dense = denseStatsSections(buildStatsSections(listOf(r("Rebuffers", "1 (0.4 s total)", w), r("Memory", "x"))))
        assertEquals(listOf("Rebuffers", "Memory"), dense.flatMap { it.rows }.map { it.label })
        assertEquals("1 (0.4 s total)", line(dense, "Rebuffers").value)
    }

    @Test fun usenetBufferKeepsItsWaitReasonLast() {
        assertEquals("6.9 s ahead · 1.5 s back · missing articles", line(denseStatsSections(usenetCase), "Buffer").value)
        assertTrue(line(denseStatsSections(usenetCase), "Buffer").marquee)
    }

    @Test fun felOnTheAm9UsesDenserRows() {
        assertEquals(StatsPanelLevel.DENSE, level(felCase, 626))
        assertEquals(StatsPanelLevel.DENSE, level(felCase, 720))
    }

    @Test fun felAt470FlowsIntoTwoColumnsWithoutSplitting() {
        assertEquals(StatsPanelLevel.COLUMNS, level(felCase, 470))
        val b = blocks(denseStatsSections(felCase))
        val columns = flowStatsColumns(b, availableFor(470), gap, padding, columnsFor(470))
        assertEquals(2, columns.size)
        assertTrue(columns.flatten().all { it.from == 0 && it.to == b[it.block].rows.size })
        assertEquals(listOf("PLAYBACK", "SOURCE", "VIDEO", "AUDIO"), columns[0].map { b[it.block].key })
        assertEquals(listOf("NETWORK", "SYSTEM"), columns[1].map { b[it.block].key })
        columns.forEach { assertTrue(statsColumnHeight(b, it, gap, padding) <= availableFor(470)) }
        assertEquals(1070, statsColumnHeight(b, columns[0], gap, padding))
    }

    @Test fun dvFilmFitsTheFireStickAt115InOneColumn() {
        assertEquals(StatsPanelLevel.DENSE, level(dvCase, 470))
        assertEquals(StatsPanelLevel.DENSE, level(dvCase, 540))
        assertEquals(StatsPanelLevel.FULL, level(dvCase, 720))
    }

    @Test fun usenetBadDayNeedsOnlyDenserRows() {
        assertEquals(StatsPanelLevel.DENSE, level(usenetCase, 540))
        assertEquals(StatsPanelLevel.DENSE, level(usenetCase, 470))
        assertEquals(StatsPanelLevel.FULL, level(usenetCase, 626))
    }

    @Test fun aRowAtTheLimitDoesNotFlipTheLayout() {
        val available = 1000
        val fits = available - 10
        val over = fits + row + gap
        var previous: StatsPanelLevel? = StatsPanelLevel.FULL
        val seen = listOf(over, fits, over, fits, over, fits).map { full ->
            statsPanelLevel(full, { 700 }, available, previous, hysteresis).also { previous = it }
        }
        assertEquals(List(6) { StatsPanelLevel.DENSE }, seen)
        assertEquals(StatsPanelLevel.FULL, statsPanelLevel(available - hysteresis, { 700 }, available, previous, hysteresis))
        assertEquals(StatsPanelLevel.FULL, statsPanelLevel(fits, { 700 }, available, null, hysteresis))
    }

    @Test fun columnsStepBackOnlyWithRoomToSpare() {
        val available = 1000
        assertEquals(StatsPanelLevel.COLUMNS, statsPanelLevel(1400, { 1004 }, available, StatsPanelLevel.DENSE, hysteresis))
        assertEquals(StatsPanelLevel.COLUMNS, statsPanelLevel(1400, { 990 }, available, StatsPanelLevel.COLUMNS, hysteresis))
        assertEquals(StatsPanelLevel.DENSE, statsPanelLevel(1400, { 900 }, available, StatsPanelLevel.COLUMNS, hysteresis))
    }

    @Test fun aSectionDoesNotHopBetweenColumnsAtTheLimit() {
        val b = listOf(
            StatsBlockHeights("A", header, List(10) { row }),
            StatsBlockHeights("B", header, List(3) { row })
        )
        val tight = statsColumnHeight(b, statsSingleColumn(b), gap, padding)
        val first = flowStatsColumns(b, tight - 1, gap, padding, 2)
        assertEquals(2, first.size)
        val again = flowStatsColumns(b, tight, gap, padding, 2, statsColumnOf(b, first), hysteresis)
        assertEquals(2, again.size)
        val roomy = flowStatsColumns(b, tight + hysteresis, gap, padding, 2, statsColumnOf(b, first), hysteresis)
        assertEquals(1, roomy.size)
    }

    @Test fun onlyASectionTallerThanAColumnIsSplit() {
        val b = listOf(StatsBlockHeights("NETWORK", header, List(30) { row }))
        val available = 600
        val columns = flowStatsColumns(b, available, gap, padding, 3)
        assertTrue(columns.size > 1)
        assertEquals(30, columns.flatten().sumOf { it.to - it.from })
        columns.forEach { assertTrue(statsColumnHeight(b, it, gap, padding) <= available) }
    }

    @Test fun withNoRoomForAnotherColumnTheLastOneTakesTheRest() {
        val b = blocks(denseStatsSections(felCase))
        val columns = flowStatsColumns(b, availableFor(300), gap, padding, 1)
        assertEquals(1, columns.size)
        assertEquals(b.size, columns.single().size)
    }

    @Test fun footerFollowsTheLastSection() {
        val b = blocks(dvCase) + StatsBlockHeights("footer", null, listOf(row))
        val single = statsSingleColumn(b)
        assertEquals(stackHeight(dvCase) + gap + row, statsColumnHeight(b, single, gap, padding))
    }

    @Test
    fun `columns grow from the panel's own edge towards the middle`() {
        val width = 2 * 380 + 8
        assertEquals(388, statsColumnX(0, width, 380, 8, fromEnd = true))
        assertEquals(0, statsColumnX(1, width, 380, 8, fromEnd = true))
        assertEquals(0, statsColumnX(0, width, 380, 8, fromEnd = false))
        assertEquals(388, statsColumnX(1, width, 380, 8, fromEnd = false))
    }

    @Test
    fun `a panel taller than its room counts as overflowing`() {
        assertFalse(statsPanelOverflows(listOf(300, 376), 376))
        assertTrue(statsPanelOverflows(listOf(379, 200), 376))
        assertFalse(statsPanelOverflows(emptyList(), 376))
    }

    @Test
    fun `the strip keeps four columns at every interface scale and shares the width evenly`() {
        assertEquals(4, STRIP_COLUMN_GROUPS.size)
        assertEquals(306, statsStripColumnWidth(1248, 4, 8))
        assertEquals(230, statsStripColumnWidth(944, 4, 8))
        assertEquals(190, statsStripColumnWidth(784, 4, 8))
        assertEquals(918, statsStripColumnWidth(1248 * 3, 4, 8 * 3))
        assertEquals(0, statsStripColumnWidth(10, 4, 8))
    }

    @Test
    fun `the strip label column shrinks with a narrow column and never takes the value's room`() {
        assertEquals(70, statsStripLabelWidth(70, 274))
        assertEquals(71, statsStripLabelWidth(90, 198))
        assertEquals(56, statsStripLabelWidth(90, 158))
        assertEquals(0, statsStripLabelWidth(70, 0))
    }

    @Test
    fun `the strip splits the rows into its columns as low as they go`() {
        val b = blocks(dvCase)
        val split = requireNotNull(balancedStatsColumns(b, gap, padding, 3, availableFor(540)))
        assertTrue(split.size <= 3)
        val tallest = split.maxOf { statsColumnHeight(b, it, gap, padding) }
        assertTrue(tallest < stackHeight(dvCase))
        assertNull(balancedStatsColumns(b, gap, padding, 1, header))
    }

    @Test
    fun `a bottom panel clears whatever sits lowest beside it`() {
        assertEquals(0f, statsBottomClearance(0f, 0f, 0f), 0f)
        assertEquals(444f, statsBottomClearance(444f, 0f, 0f), 0f)
        assertEquals(520f, statsBottomClearance(444f, 520f, 0f), 0f)
        assertEquals(610f, statsBottomClearance(0f, 300f, 610f), 0f)
    }

    @Test
    fun `a bottom panel stays above two lines of subtitles`() {
        val h = 1080f
        val noText = statsSubtitleClearance(h, 5, 0f, 0f, 0f)
        assertEquals(h * 5 / 400f + (0.06f + 5 / 250f) * (h - h * 5 / 400f), noText, 0.5f)
        assertEquals(noText + 2 * 40f * 1.25f + 2 * 6f + 16f, statsSubtitleClearance(h, 5, 40f, 6f, 16f), 0.5f)
        assertTrue(statsSubtitleClearance(h, 30, 40f, 6f, 16f) > statsSubtitleClearance(h, 5, 40f, 6f, 16f))
        assertEquals(0f, statsSubtitleClearance(0f, 5, 40f, 6f, 16f), 0f)
    }

    @Test
    fun `scrolling values make one pass and keep their slot when rows move`() {
        assertEquals(1, STATS_MARQUEE_PASSES)
        val keys = statsRowKeys(listOf(r("File", "a"), r("Audio", "b"), r("Audio", "c")))
        assertEquals(listOf("File", "Audio", "Audio#2"), keys)
        assertEquals("File", statsRowKeys(listOf(r("Video", "x"), r("File", "a")))[1])
    }
}
