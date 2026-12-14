package com.nuvio.tv.ui.screens.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class StatsLocaleTest {
    private val saved = Locale.getDefault()

    @After fun restore() = Locale.setDefault(saved)

    @Test fun `Arabic figures come out as Latin digits with a decimal point`() {
        assertEquals("9.2 s ahead · 1.5 s back", statsLatinDigits("٩٫٢ s ahead · 1.5 s back"))
        assertEquals("72.05 GB", statsLatinDigits("٧٢٫٠٥ GB"))
        assertEquals("-5 ms", statsLatinDigits("‏-٥ ms"))
    }

    @Test fun `Persian and Bengali digits come out as Latin digits`() {
        assertEquals("123", statsLatinDigits("۱۲۳"))
        assertEquals("2160p", statsLatinDigits("২১৬০p"))
    }

    @Test fun `plain English values are returned untouched`() {
        val value = "3840×2160 · 23.976 fps"
        assertSame(value, statsLatinDigits(value))
        val dolby = "Dolby Vision · P8 · native"
        assertSame(dolby, statsLatinDigits(dolby))
    }

    @Test fun `sections carry Latin digits whatever the rows were built with`() {
        val sections = buildStatsSections(
            listOf(StatsRow("Position", "٩:٠٦ / ٢:٢٠:٠٣"), StatsRow("Buffer", "٩٫٢ s ahead"))
        )
        val values = sections.flatMap { it.rows }.associate { it.label to it.value }
        assertEquals("9:06 / 2:20:03", values["Position"])
        assertEquals("9.2 s ahead", values["Buffer"])
    }

    @Test fun `rows built under Arabic and German keep Latin digits and a decimal point`() {
        for (tag in listOf("ar", "de", "fa", "bn")) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            val clock = systemStatsRows(
                SystemStatsReading(
                    cpuPercent = 9,
                    heapUsedMb = 173,
                    heapMaxMb = 384,
                    nativeMb = 199,
                    thermal = PlaybackThermalSampler.Reading(celsius = 52.5f, headroom = null),
                    clock = PlaybackCpuClockSampler.Reading(currentKHz = 2_400_000, maxKHz = 2_400_000, capKHz = 2_400_000)
                )
            ).associate { it.label to it.value }
            assertEquals(tag, "2.40 GHz · cap 2.40 GHz", clock["CPU clock"])
            assertEquals(tag, "52.5 °C", clock[CHIP_TEMP_LABEL])
            assertEquals(tag, "9:06 / 2:20:03", positionStatsRow(546_000, 8_403_000, isLive = false).value)
        }
    }

    @Test fun `every number format behind the stats rows names its locale`() {
        val dir = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
            .resolve("com/nuvio/tv/ui/screens/player")
        val files = listOf(
            "PlaybackStatsOverlay.kt", "PlaybackStatsLayout.kt", "PlaybackStatsStrip.kt", "PlaybackStatsDv.kt",
            "PlaybackPositionRow.kt", "PlaybackThermalSampler.kt", "PlaybackDroppedFramesRow.kt",
            "PlaybackUsenetRows.kt", "PlayerViewModel.kt"
        )
        val call = Regex("""String\.format\(|"\.format\(""")
        val unpinned = files.flatMap { name ->
            val lines = dir.resolve(name).readLines()
            lines.indices.filter { i ->
                call.containsMatchIn(lines[i]) &&
                    "Locale." !in lines[i] && "Locale." !in lines.getOrElse(i + 1) { "" }
            }.map { "$name:${it + 1}: ${lines[it].trim()}" }
        }
        assertTrue(unpinned.joinToString("\n"), unpinned.isEmpty())
    }
}
