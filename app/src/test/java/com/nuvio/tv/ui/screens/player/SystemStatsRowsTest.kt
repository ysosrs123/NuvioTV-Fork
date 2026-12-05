package com.nuvio.tv.ui.screens.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Locale

class SystemStatsRowsTest {
    private val saved = Locale.getDefault()

    @Before fun pinLocale() = Locale.setDefault(Locale.US)
    @After fun restore() = Locale.setDefault(saved)

    @Test fun `full reading gives the same System rows in the same order`() {
        val rows = systemStatsRows(
            SystemStatsReading(
                cpuPercent = 45,
                heapUsedMb = 120,
                heapMaxMb = 512,
                nativeMb = 80,
                thermal = PlaybackThermalSampler.Reading(celsius = 62.3f, headroom = null),
                clock = PlaybackCpuClockSampler.Reading(currentKHz = 1_800_000, maxKHz = 2_000_000, capKHz = 1_500_000)
            )
        )
        assertEquals(
            listOf(
                StatsRow("App CPU", "45 %", StatsDot.WARN),
                StatsRow("Memory", "Java 120/512 MB · native 80 MB", StatsDot.NONE),
                StatsRow(CHIP_TEMP_LABEL, "62.3 °C", StatsDot.GOOD),
                StatsRow("CPU clock", "1.80 GHz · cap 1.50 GHz", StatsDot.BAD)
            ),
            rows
        )
        val sections = buildStatsSections(rows)
        assertEquals(listOf(StatsGroup.SYSTEM), sections.map { it.group })
        assertEquals(rows, sections.single().rows)
    }

    @Test fun `cpu dots and unreadable sources keep only the Memory row`() {
        fun cpuDot(pct: Int) = systemStatsRows(SystemStatsReading(pct, 1, 2, 3, null, null)).first().dot
        assertEquals(StatsDot.GOOD, cpuDot(29))
        assertEquals(StatsDot.WARN, cpuDot(30))
        assertEquals(StatsDot.WARN, cpuDot(60))
        assertEquals(StatsDot.BAD, cpuDot(61))

        val rows = systemStatsRows(SystemStatsReading(null, 1, 2, 3, null, null))
        assertEquals(listOf(StatsRow("Memory", "Java 1/2 MB · native 3 MB", StatsDot.NONE)), rows)
        val unthrottled = systemStatsRows(
            SystemStatsReading(null, 1, 2, 3, null, PlaybackCpuClockSampler.Reading(1_000_000, 2_000_000, 2_000_000))
        ).last()
        assertEquals(StatsRow("CPU clock", "1.00 GHz · cap 2.00 GHz", StatsDot.GOOD), unthrottled)
    }
}
