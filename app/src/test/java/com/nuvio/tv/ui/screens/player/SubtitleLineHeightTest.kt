package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleLineHeightTest {
    @Test fun `a font with a line gap gets the gap back, shared like its ascent and descent`() {
        // Ascent 80 and descent 20 at a 100 px size, with a win height of 1.3 em: 30 px more, 24 above and 6 below.
        assertEquals(-104 to 26, tallerSubtitleLine(-80, 20, 130f))
    }

    @Test fun `a line already that tall or taller is left alone`() {
        assertNull(tallerSubtitleLine(-80, 20, 100f))
        assertNull(tallerSubtitleLine(-80, 20, 90f))
        assertNull(tallerSubtitleLine(-80, 20, 100.4f))
    }

    @Test fun `broken metrics are left alone`() {
        assertNull(tallerSubtitleLine(0, 0, 130f))
        assertNull(tallerSubtitleLine(10, 20, 130f))
        assertNull(tallerSubtitleLine(-80, 20, Float.NaN))
    }

    @Test fun `only sensible stored heights are used`() {
        assertEquals(1.32f, subtitleLineHeightEm(1.32)!!, 0.0001f)
        assertNull(subtitleLineHeightEm(null))
        assertNull(subtitleLineHeightEm(0.0))
        assertNull(subtitleLineHeightEm(12.0))
        assertNull(subtitleLineHeightEm(Double.NaN))
    }
}
