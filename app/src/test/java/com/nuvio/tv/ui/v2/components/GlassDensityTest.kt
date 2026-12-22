package com.nuvio.tv.ui.v2.components

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassDensityTest {
    private val night = 0xFF101418.toInt()
    private val dusk = 0xFFE0B080.toInt()
    private val snow = 0xFFF4F6F8.toInt()

    @Test
    fun `dark art gets the clearest glass, the floor`() {
        assertEquals(GlassDensity.FLOOR, GlassDensity.bodyFor(intArrayOf(night, night, night, night, night)), .001f)
    }

    @Test
    fun `bright art thickens the glass just enough for white text, never past the ceiling`() {
        val sky = GlassDensity.bodyFor(intArrayOf(night, night, snow, night, night))
        val sun = GlassDensity.bodyFor(intArrayOf(dusk))
        assertTrue(sky > sun)
        assertTrue(sun > GlassDensity.FLOOR)
        assertTrue(sky <= GlassDensity.CEILING)
        assertTrue(GlassDensity.whiteContrast(GlassDensity.mix(GlassDensity.BODY, dusk, sun)) >= GlassDensity.CONTRAST)
        if (sky < GlassDensity.CEILING) {
            assertTrue(GlassDensity.whiteContrast(GlassDensity.mix(GlassDensity.BODY, snow, sky)) >= GlassDensity.CONTRAST)
        }
        val less = sun - .02f
        assertTrue(GlassDensity.whiteContrast(GlassDensity.mix(GlassDensity.BODY, dusk, less)) < GlassDensity.CONTRAST)
    }

    @Test
    fun `the five points are the middle and the four quarters`() {
        assertArrayEquals(floatArrayOf(150f, 70f, 125f, 60f, 175f, 60f, 125f, 80f, 175f, 80f),
            GlassDensity.points(100f, 50f, 100f, 40f), .001f)
    }

    @Test
    fun `a pop-up body is thinned by its alpha and thickened by a layer under it`() {
        assertArrayEquals(floatArrayOf(1f, 0f), GlassDensity.drawPlan(.62f, Float.NaN), 0f)
        val thin = GlassDensity.drawPlan(.62f, .40f)
        assertEquals(.40f, .62f * thin[0], .001f)
        assertEquals(0f, thin[1], 0f)
        val thick = GlassDensity.drawPlan(.50f, .80f)
        assertEquals(1f, thick[0], 0f)
        assertEquals(.80f, 1f - (1f - thick[1]) * (1f - .50f), .001f)
    }

    @Test
    fun `the card's still is shifted so the drawn body reads as the wanted one`() {
        val body = GlassDensity.BODY
        listOf(.36f, .50f, .80f).forEach { wanted ->
            val m = GlassDensity.underMatrix(.50f, wanted)
            val under = 180f
            val bodyRed = ((body shr 16) and 0xFF).toFloat()
            val shifted = m[0] * under + m[4]
            val seen = .50f * bodyRed + .50f * shifted
            assertEquals(wanted * bodyRed + (1f - wanted) * under, seen, .01f)
        }
        val same = GlassDensity.underMatrix(.50f, .50f)
        assertEquals(1f, same[0], 0f)
        assertEquals(0f, same[4], 0f)
    }

    @Test
    fun `pop-ups open with today's body and only then ease, and the lens middle follows the rule`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val glass = File(root, "com/nuvio/tv/ui/v2/components/NuvioGlassSurface.kt").readText()
        assertTrue(glass.contains("shown.snapTo(drawn)"))
        assertTrue(glass.contains("GlassDensity.drawPlan(bodyAlpha, densityPane?.shown?.value ?: Float.NaN)"))
        val lens = File(root, "com/nuvio/tv/ui/v2/components/LiquidGlass.kt").readText()
        assertTrue(lens.contains("if (!m.isNaN()) s.setFloatUniform(\"middle\", m)"))
        assertTrue(GlassDensity.ENABLED)
        assertTrue(GlassDensity.EASE_MS in 250..350)
    }
}
