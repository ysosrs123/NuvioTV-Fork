package com.nuvio.tv.ui.components

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftStillTest {
    @Test
    fun `a copy of one flat colour counts as a failed copy`() {
        assertTrue(SoftStill.isFlat(IntArray(240 * 135)))
        assertTrue(SoftStill.isFlat(IntArray(240 * 135) { 0xFF000000.toInt() }))
        assertTrue(SoftStill.isFlat(IntArray(0)))
        val page = IntArray(240 * 135) { 0xFF000000.toInt() }.also { it[5000] = 0xFFFFFFFF.toInt() }
        assertFalse(SoftStill.isFlat(page))
    }

    @Test
    fun `the copy is small and keeps the picture's shape`() {
        assertEquals(IntSize(480, 270), SoftStill.targetSize(1920, 1080))
        assertEquals(IntSize(480, 270), SoftStill.targetSize(3840, 2160))
        assertEquals(IntSize(480, 208), SoftStill.targetSize(1140, 495))
        assertEquals(IntSize(200, 100), SoftStill.targetSize(200, 100))
        assertEquals(1, SoftStill.targetSize(10000, 1).height)
    }

    @Test
    fun `the lens face is 720 px across and the soft still 480, whatever the interface size`() {
        assertEquals(720, SoftStill.FACE_WIDTH)
        assertEquals(IntSize(720, 405), SoftStill.targetSize(3840, 2160, SoftStill.FACE_WIDTH))
        assertEquals(IntSize(720, 405), SoftStill.targetSize(1920, 1080, SoftStill.FACE_WIDTH))
        assertEquals(IntSize(480, 270), SoftStill.softSize(720, 405))
        assertEquals(IntSize(300, 200), SoftStill.softSize(300, 200))
    }

    @Test
    fun `the face waits for the pop-up to settle`() {
        assertTrue(SoftStill.FACE_SETTLE_FRAMES in 2..3)
        assertEquals(44f, SoftStill.liveBlurRadius(1920f), .01f)
        assertEquals(88f, SoftStill.liveBlurRadius(3840f), .01f)
    }

    @Test
    fun `the face is asked for only while a lens wants it`() {
        val sink = PageStillSink()
        assertEquals(0, sink.faceWanted)
        sink.wantFace()
        sink.wantFace()
        sink.unwantFace()
        assertEquals(1, sink.faceWanted)
        sink.unwantFace()
        sink.unwantFace()
        assertEquals(0, sink.faceWanted)
    }

    @Test
    fun `shrinking averages every pixel once`() {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val src = intArrayOf(white, black, white, black, white, black, white, black)
        val out = SoftStill.downscale(src, 4, 2, 2, 1)
        assertEquals(2, out.size)
        assertEquals(0xFF, out[0] ushr 24)
        assertEquals(0x7F, (out[0] shr 16) and 0xFF)
        assertEquals(out[0], out[1])
        val grey = 0xFF808080.toInt()
        assertArrayEquals(IntArray(4) { grey }, SoftStill.downscale(IntArray(36) { grey }, 6, 6, 2, 2))
    }

    @Test
    fun `an even picture stays exactly the same`() {
        val grey = 0xFF808080.toInt()
        val src = IntArray(12 * 7) { grey }
        assertArrayEquals(src, SoftStill.boxBlur(src, 12, 7, 3))
    }

    @Test
    fun `a sharp line spreads into its neighbours`() {
        val w = 15
        val h = 5
        val src = IntArray(w * h) { i -> if (i % w == 7) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        val out = SoftStill.boxBlur(src, w, h, 2)
        val row = 2 * w
        val red = { x: Int -> (out[row + x] shr 16) and 0xFF }
        assertTrue(red(7) in 1..254)
        assertTrue(red(5) > 0 && red(9) > 0)
        assertEquals(0, red(0))
        assertEquals(0xFF, out[row + 7] ushr 24)
    }

    @Test
    fun `blurring by alpha keeps a colour's own hue at a transparent edge`() {
        val red = 0xFFFF0000.toInt()
        val src = intArrayOf(red, red, red, 0, 0, 0)
        val out = SoftStill.unpremultiply(SoftStill.boxBlur(SoftStill.premultiply(src), 6, 1, 1))
        val edge = out[3]
        assertTrue((edge ushr 24) in 1..254)
        assertEquals(0xFF, (edge shr 16) and 0xFF)
        assertEquals(0, (edge shr 8) and 0xFF)
        assertEquals(0, edge and 0xFF)
    }

    @Test
    fun `opaque pixels are unchanged by the alpha round trip`() {
        val src = intArrayOf(0xFF123456.toInt(), 0xFFABCDEF.toInt())
        assertArrayEquals(src, SoftStill.unpremultiply(SoftStill.premultiply(src)))
    }

    @Test
    fun `no radius returns a copy`() {
        val src = intArrayOf(1, 2, 3, 4)
        val out = SoftStill.boxBlur(src, 2, 2, 0)
        assertArrayEquals(src, out)
        assertTrue(out !== src)
    }

    @Test
    fun `the stored off-screen answer is kept per device and system build`() {
        assertEquals("1a2b:blank", SoftStill.storedValue(true, "1a2b"))
        assertEquals("1a2b:ok", SoftStill.storedValue(false, "1a2b"))
        try {
            SoftStill.offScreenBlank = false
            SoftStill.probed = false
            SoftStill.applyStored("ffff:blank", "1a2b")
            assertFalse(SoftStill.offScreenBlank)
            assertFalse(SoftStill.probed)
            SoftStill.applyStored(null, "1a2b")
            assertFalse(SoftStill.probed)
            SoftStill.applyStored("1a2b:ok", "1a2b")
            assertTrue(SoftStill.probed)
            assertFalse(SoftStill.offScreenBlank)
            SoftStill.applyStored(SoftStill.storedValue(true, "1a2b"), "1a2b")
            assertTrue(SoftStill.offScreenBlank)
        } finally {
            SoftStill.offScreenBlank = false
            SoftStill.probed = false
        }
    }

    @Test
    fun `only the solid square counts as an off-screen render that works`() {
        val fill = 0xFF336699.toInt()
        assertFalse(SoftStill.probeBlank(IntArray(16 * 16) { fill }))
        assertTrue(SoftStill.probeBlank(IntArray(16 * 16)))
        assertTrue(SoftStill.probeBlank(IntArray(0)))
        assertTrue(SoftStill.probeBlank(IntArray(16 * 16) { fill }.also { it[40] = 0 }))
    }

    @Test
    fun `the page softens from the pop-up's first frame, never before the cover and at most the wait after it`() {
        assertEquals(1_080L, SoftStill.rampStart(coverAt = 1_000L, panelShownAt = 1_080L))
        assertEquals(1_000L, SoftStill.rampStart(coverAt = 1_000L, panelShownAt = 900L))
        assertEquals(1_300L, SoftStill.rampStart(coverAt = 1_000L, panelShownAt = 0L))
        assertEquals(1_300L, SoftStill.rampStart(coverAt = 1_000L, panelShownAt = 1_900L))
    }

    @Test
    fun `the wait for the pop-up is shorter than its entrance, and the ramp matches the entrance`() {
        assertTrue(SoftStill.PANEL_WAIT_MS < SoftStill.ENTRANCE_MS + 100L)
        assertTrue(SoftStill.ENTRANCE_MS in 230..250)
        assertFalse(SoftStill.PANEL_RAMP)
    }

    @Test
    fun `the pop-up raises the panel signal and is still the only one that covers the page`() {
        val root = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
        val dialog = java.io.File(root, "com/nuvio/tv/ui/components/NuvioDialog.kt").readText()
        assertTrue(dialog.contains("pageStill.panelShown()"))
        val callers = root.walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("""\.cover\(\)""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(listOf("NuvioDialog.kt"), callers)
    }

    @Test
    fun `every look takes the early copy and fades it in over the panel's entrance, only where the page softens`() {
        assertTrue(SoftStill.everyLookCopy(softens = true, rampOn = true))
        assertFalse(SoftStill.everyLookCopy(softens = false, rampOn = true))
        assertFalse(SoftStill.everyLookCopy(softens = true, rampOn = false))
        assertEquals(SoftStill.ENTRANCE_MS, SoftStill.fadeMs(everyLook = true))
        assertEquals(SoftStill.IN_MS, SoftStill.fadeMs(everyLook = false))
        val root = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
        val cover = java.io.File(root, "com/nuvio/tv/ui/components/SoftCover.kt").readText()
        assertTrue(cover.contains("SoftStill.everyLookCopy(softensNow.value, SoftStill.panelRampOn)"))
        assertTrue(cover.contains("val entering = if (early[0] == null || everyLook) null else launch {"))
        val backdrop = java.io.File(root, "com/nuvio/tv/ui/v2/components/PopupGlassBackdrop.kt").readText()
        assertTrue(backdrop.contains("softens = backdrop != null && backdrop.liveTrailers == 0 && LocalResolvedAppearance.current?.playbackActive != true"))
    }
}
