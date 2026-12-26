package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerColourFixTest {
    private fun kara(build: String) = "Amazon/kara/kara:9/$build/0035334215168:user/amz-p,release-keys"

    @Test fun `only the builds known to swap the colours are put right`() {
        assertTrue(TrailerColourFix.swapped(kara("PS7713.5462N"), null))
        assertTrue(TrailerColourFix.swapped(kara("PS7713.5463N"), ""))
        assertFalse(TrailerColourFix.swapped(kara("PS7713.5443N"), null))
        assertFalse(TrailerColourFix.swapped(kara("PS7713.54620N"), null))
        assertFalse(TrailerColourFix.swapped("Amazon/karat/karat:11/RS8186.3977N/1:user/amz-p,release-keys", null))
        assertFalse(TrailerColourFix.swapped("Ugoos/x/x:14/PS7713.5462N/1:user/release-keys", null))
        assertFalse(TrailerColourFix.swapped("", null))
    }

    @Test fun `the test switch decides on any box`() {
        assertTrue(TrailerColourFix.swapped("", " Swap "))
        assertFalse(TrailerColourFix.swapped(kara("PS7713.5462N"), "normal"))
        assertTrue(TrailerColourFix.swapped(kara("PS7713.5462N"), "other"))
    }

    @Test fun `colours with their channels swapped come back as they were`() {
        for ((red, green, blue) in listOf(
            Triple(0.78f, 0.58f, 0.47f), Triple(0.30f, 0.45f, 0.62f), Triple(0.5f, 0.5f, 0.5f), Triple(1f, 1f, 1f), Triple(0f, 0f, 0f)
        )) {
            val y = 0.2126f * red + 0.7152f * green + 0.0722f * blue
            val cb = (blue - y) / 1.8556f
            val cr = (red - y) / 1.5748f
            val shown = rgb(y, cb = cr, cr = cb)
            val fixed = apply(shown)
            assertEquals(red, fixed[0], 0.001f)
            assertEquals(green, fixed[1], 0.001f)
            assertEquals(blue, fixed[2], 0.001f)
        }
    }

    private fun rgb(y: Float, cb: Float, cr: Float): FloatArray {
        val red = y + 1.5748f * cr
        val blue = y + 1.8556f * cb
        return floatArrayOf(red, (y - 0.2126f * red - 0.0722f * blue) / 0.7152f, blue)
    }

    private fun apply(rgb: FloatArray): FloatArray = FloatArray(3) { row ->
        (0..2).map { TrailerColourFix.SWAP_CHROMA[row * 5 + it] * rgb[it] }.sum()
    }
}
