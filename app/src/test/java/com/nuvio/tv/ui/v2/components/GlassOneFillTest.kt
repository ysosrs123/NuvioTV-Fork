package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlassOneFillTest {
    @Test fun `focus tint over the accent tint folds into one alpha`() {
        val first = .20f
        val second = .16f
        val drawnTwice = first + second * (1f - first)
        assertEquals(drawnTwice, glassAccentTintAlpha(true), 1e-6f)
        assertEquals(.09f, glassAccentTintAlpha(false), 1e-6f)
    }

    @Test fun `opaque stops take the fill alpha and keep their colours`() {
        val stops = listOf(Color(0xFF4DE3FF), Color(0xFF3185F5), Color(0xFF4D55E8))
        val baked = glassTintStops(stops, .09f)!!
        assertEquals(3, baked.size)
        baked.zip(stops).forEach { (b, s) ->
            assertEquals(.09f, b.alpha, 1e-3f)
            assertEquals(s.red, b.red, 1e-6f)
            assertEquals(s.green, b.green, 1e-6f)
            assertEquals(s.blue, b.blue, 1e-6f)
        }
    }

    @Test fun `a single colour becomes a flat two stop gradient`() {
        val baked = glassTintStops(listOf(Color(0xFF3185F5)), .2f)!!
        assertEquals(2, baked.size)
        assertEquals(baked[0], baked[1])
    }

    @Test fun `baked fill uses one texel per pixel up to 64`() {
        assertEquals(2, glassFillGrid(0.4f))
        assertEquals(2, glassFillGrid(2f))
        assertEquals(41, glassFillGrid(40.2f))
        assertEquals(64, glassFillGrid(64f))
        assertEquals(64, glassFillGrid(3840f))
    }

    private fun body(alpha: Float) = Brush.verticalGradient(listOf(Color(0xFF202225).copy(alpha = alpha), Color(0xFF0C0E11).copy(alpha = alpha)))
    private fun reflection() = Brush.linearGradient(listOf(Color.White.copy(alpha = .12f), Color.Transparent, Color.White.copy(alpha = .025f)))
    private val accent = listOf(Color(0xFF4DE3FF), Color(0xFF3185F5))

    @Test fun `equal inputs built again give the same key`() {
        val size = Size(320.3f, 180f)
        val a = glassFillKey(64, 64, size, body(.5f), glassTintStops(accent, .09f), reflection())
        val b = glassFillKey(64, 64, Size(320.4f, 180.2f), body(.5f), glassTintStops(accent, .09f), reflection())
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    @Test fun `anything that changes the texels changes the key`() {
        val size = Size(320f, 180f)
        val base = glassFillKey(64, 64, size, body(.5f), glassTintStops(accent, .09f), reflection())
        listOf(
            glassFillKey(64, 64, size, body(.48f), glassTintStops(accent, .09f), reflection()),
            glassFillKey(64, 64, size, body(.5f), glassTintStops(accent, glassAccentTintAlpha(true)), reflection()),
            glassFillKey(64, 64, size, body(.5f), glassTintStops(listOf(Color(0xFF3185F5)), .09f), reflection()),
            glassFillKey(64, 64, size, body(.5f), null, reflection()),
            glassFillKey(64, 64, size, body(.5f), glassTintStops(accent, .09f), null),
            glassFillKey(64, 64, Size(320f, 240f), body(.5f), glassTintStops(accent, .09f), reflection()),
            glassFillKey(41, 64, size, body(.5f), glassTintStops(accent, .09f), reflection())
        ).forEach { assertNotEquals(base, it) }
    }

    @Test fun `cache keeps the most recently used fills`() {
        val cache = GlassFillCache<String>(2)
        val keys = (1..3).map { glassFillKey(2, 2, Size(it.toFloat(), 2f), body(.5f), null, reflection()) }
        cache.put(keys[0], "a")
        cache.put(keys[1], "b")
        assertEquals("a", cache.get(keys[0]))
        cache.put(keys[2], "c")
        assertEquals(2, cache.size)
        assertEquals("a", cache.get(keys[0]))
        assertNull(cache.get(keys[1]))
        assertEquals("c", cache.get(keys[2]))
    }

    @Test fun `translucent stops keep the two fill path`() {
        assertNull(glassTintStops(listOf(Color(0xFF3185F5), Color(0x803185F5)), .09f))
        assertNull(glassTintStops(listOf(Color(0x803185F5), Color(0x804D55E8)), .09f))
        assertNull(glassTintStops(emptyList(), .09f))
    }
}
