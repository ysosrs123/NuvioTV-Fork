package com.nuvio.tv.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Typography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTvMaterial3Api::class)
class ArcTextSizesTest {
    private fun Typography.all(): Map<String, TextStyle> = linkedMapOf(
        "displayLarge" to displayLarge, "displayMedium" to displayMedium, "displaySmall" to displaySmall,
        "headlineLarge" to headlineLarge, "headlineMedium" to headlineMedium, "headlineSmall" to headlineSmall,
        "titleLarge" to titleLarge, "titleMedium" to titleMedium, "titleSmall" to titleSmall,
        "bodyLarge" to bodyLarge, "bodyMedium" to bodyMedium, "bodySmall" to bodySmall,
        "labelLarge" to labelLarge, "labelMedium" to labelMedium, "labelSmall" to labelSmall
    )

    private fun sizes(typography: Typography) = typography.all().mapValues { (_, s) -> "${s.fontSize.value.toInt()}/${s.lineHeight.value.toInt()}" }.values.toList()

    @Test
    fun `Nuvio Original keeps every size it has`() = assertEquals(
        listOf("48/56", "36/44", "36/44", "28/36", "24/32", "24/32", "20/28", "16/24", "14/20", "16/24", "14/20", "12/16", "14/20", "12/16", "10/14"),
        sizes(buildNuvioTypography(InterFamily))
    )

    @Test
    fun `Arc has its own steps and nothing under 13`() {
        val arc = buildArcTypography(SourceSans3Family)
        assertEquals(
            listOf("48/56", "38/46", "36/44", "28/36", "28/36", "22/29", "20/26", "18/25", "16/22", "16/22", "16/22", "14/19", "16/22", "14/19", "13/17"),
            sizes(arc)
        )
        arc.all().forEach { (name, style) ->
            assertEquals(name, SourceSans3Family, style.fontFamily)
            if (name !in setOf("displayLarge", "displaySmall")) assertEquals(name, 0.008.em, style.letterSpacing)
        }
        assertEquals(FontWeight.SemiBold, arc.headlineSmall.fontWeight)
    }

    @Test
    fun `the story text and row titles follow the interface`() {
        val original = buildNuvioTypography(InterFamily)
        val own = buildNuvioTextStyles(original, arc = false)
        assertEquals(original.bodyMedium, own.synopsis)
        assertEquals(original.bodyLarge, own.settingName)
        assertEquals(original.headlineMedium, own.rowTitle)
        assertEquals(original.titleMedium, own.homeRowTitle)

        val arc = buildNuvioTextStyles(buildArcTypography(InterFamily), arc = true)
        assertEquals(15.sp to 21.sp, arc.synopsis.fontSize to arc.synopsis.lineHeight)
        assertEquals(listOf(18.sp, 20.sp, 20.sp), listOf(arc.settingName, arc.rowTitle, arc.homeRowTitle).map { it.fontSize })
    }

    @Test
    fun `each job has its size in both interfaces`() {
        fun jobs(styles: NuvioTextStyleTokens) = listOf(
            styles.display, styles.headline, styles.sectionTitle, styles.cardTitle, styles.body, styles.button, styles.tab, styles.metadata, styles.badge
        ).map { "${it.fontSize.value}/${it.lineHeight.value} ${it.fontWeight?.weight}" }
        assertEquals(
            listOf("36.0/44.0 700", "24.0/32.0 600", "16.0/24.0 600", "16.0/24.0 500", "14.0/20.0 400", "14.0/20.0 600", "14.0/20.0 600", "12.0/16.0 400", "11.5/14.0 600"),
            jobs(buildNuvioTextStyles(buildNuvioTypography(InterFamily), arc = false))
        )
        assertEquals(
            listOf("38.0/46.0 600", "28.0/36.0 600", "20.0/26.0 500", "18.0/25.0 500", "16.0/22.0 400", "16.0/22.0 500", "16.0/22.0 500", "14.0/19.0 400", "13.0/17.0 600"),
            jobs(buildNuvioTextStyles(buildArcTypography(InterFamily), arc = true))
        )
    }

    @Test
    fun `the smaller text has the sizes from before and is never above the normal one`() {
        val smaller = buildSmallerArcTypography(SourceSans3Family)
        assertEquals(
            listOf("48/56", "36/44", "36/44", "28/36", "24/32", "22/29", "20/26", "16/24", "14/20", "16/22", "14/20", "12/16", "14/20", "12/16", "11/15"),
            sizes(smaller)
        )
        val normal = buildArcTypography(SourceSans3Family).all()
        smaller.all().forEach { (name, style) ->
            assertTrue(name, style.fontSize.value <= normal.getValue(name).fontSize.value)
            assertEquals(name, normal.getValue(name).fontWeight, style.fontWeight)
            assertEquals(name, SourceSans3Family, style.fontFamily)
        }
        val styles = buildNuvioTextStyles(smaller, arc = true, smaller = true)
        assertEquals(
            listOf(14.sp, 16.sp, 16.sp, 16.sp, 11.sp),
            listOf(styles.synopsis, styles.settingName, styles.homeRowTitle, styles.sectionTitle, styles.badge).map { it.fontSize }
        )
    }

    @Test
    fun `a small size given by hand takes its step in Arc`() {
        val steps = listOf(8f, 9f, 10f, 11f, 11.5f, 12f, 13f, 14f, 15f, 16f, 17f, 40f).map { arcSmallText(TextUnit(it, androidx.compose.ui.unit.TextUnitType.Sp)).value }
        assertEquals(listOf(13f, 13f, 13f, 13f, 13f, 14f, 14f, 16f, 16f, 16f, 17f, 40f), steps)
    }

    @Test
    fun `small sizes given by hand go through smallText`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val own = setOf("Type.kt", "PlaybackStatsOverlay.kt", "PlayerDebugStatsOverlay.kt")
        val typed = Regex("""fontSize = (\d+(?:\.\d+)?)\.sp""")
        val found = root.walkTopDown().filter { it.extension == "kt" && it.name !in own }.flatMap { file ->
            file.readLines().filter { line -> typed.findAll(line).any { it.groupValues[1].toFloat() < 16f } && "TextUnit = " !in line }.map { "${file.name}: ${it.trim()}" }
        }.toList()
        assertTrue("Use smallText(): $found", found.isEmpty())
    }
}
