package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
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

    @Test fun `translucent stops keep the two fill path`() {
        assertNull(glassTintStops(listOf(Color(0xFF3185F5), Color(0x803185F5)), .09f))
        assertNull(glassTintStops(listOf(Color(0x803185F5), Color(0x804D55E8)), .09f))
        assertNull(glassTintStops(emptyList(), .09f))
    }
}
