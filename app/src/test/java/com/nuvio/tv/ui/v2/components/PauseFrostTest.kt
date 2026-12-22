package com.nuvio.tv.ui.v2.components

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PauseFrostTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test
    fun `Arc's two glass looks and Original's Liquid Glass frost, the solid looks stay as they are`() {
        assertTrue(PauseFrost.frosts(ArcLook.FROSTED_GLASS, arc = true))
        assertTrue(PauseFrost.frosts(ArcLook.LIQUID_GLASS, arc = true))
        assertTrue(PauseFrost.frosts(ArcLook.LIQUID_GLASS, arc = false))
        assertFalse(PauseFrost.frosts(ArcLook.FROSTED_GLASS, arc = false))
        listOf(ArcLook.STANDARD, ArcLook.PURE_BLACK, ArcLook.OBSIDIAN).forEach {
            assertFalse(it.name, PauseFrost.frosts(it, arc = true))
            assertFalse(it.name, PauseFrost.frosts(it, arc = false))
        }
    }

    @Test
    fun `body strengths over the frost are the mock-up's`() {
        assertEquals(.50f, PauseFrost.bodyOver(ArcLook.LIQUID_GLASS, arc = true, smoke = .85f), 0f)
        assertEquals(.62f, PauseFrost.bodyOver(ArcLook.LIQUID_GLASS, arc = false, smoke = .85f), 0f)
        assertEquals(.62f, PauseFrost.bodyOver(ArcLook.FROSTED_GLASS, arc = true, smoke = .62f), 0f)
    }

    @Test
    fun `the body thins from smoke to glass as the frost comes in and back on play`() {
        assertEquals(1f, PauseFrost.bodyScale(.85f, .50f, 0f), 1e-6f)
        assertEquals(.50f, .85f * PauseFrost.bodyScale(.85f, .50f, 1f), 1e-5f)
        assertEquals(.675f, .85f * PauseFrost.bodyScale(.85f, .50f, .5f), 1e-5f)
        assertEquals(1f, PauseFrost.bodyScale(.62f, .62f, 1f), 1e-6f)
        assertEquals(190, PauseFrost.IN_MS)
        assertEquals(150, PauseFrost.OUT_MS)
    }

    @Test
    fun `a flat copy keeps the panels smoked, a real one blurs to the same colour on average`() {
        assertNull(PauseFrost.soften(IntArray(48 * 27) { 0xFF000000.toInt() }, 48, 27))
        val w = 48
        val h = 27
        val picture = IntArray(w * h) { i -> if ((i % w) < w / 2) 0xFF204060.toInt() else 0xFF6080A0.toInt() }
        val soft = PauseFrost.soften(picture, w, h)
        assertNotNull(soft)
        soft!!
        assertEquals(picture.size, soft.size)
        val before = picture.map { (it shr 8) and 0xFF }.average()
        val after = soft.map { (it shr 8) and 0xFF }.average()
        assertTrue(abs(before - after) < 2.0)
        assertTrue(soft[w / 2] != picture[w / 2] || soft[w / 2 - 1] != picture[w / 2 - 1])
    }

    @Test
    fun `a letterboxed film sits in its place inside the full-screen still`() {
        assertEquals(listOf(0, 33, 480, 236), PauseFrost.placement(0, 135, 1920, 810, .25f).toList())
    }

    @Test
    fun `an Amlogic box never copies the film unless the switch asks for it, and 0 is off everywhere`() {
        assertFalse(PauseFrost.on(property = null, amlogic = true))
        assertFalse(PauseFrost.on(property = "", amlogic = true))
        assertTrue(PauseFrost.on(property = "1", amlogic = true))
        assertTrue(PauseFrost.on(property = null, amlogic = false))
        assertFalse(PauseFrost.on(property = "0", amlogic = false))
        assertFalse(PauseFrost.on(property = "0", amlogic = true))
    }

    @Test
    fun `every copy of a video plane is guarded, and only the frosting looks ask for one`() {
        val frost = File(root, "com/nuvio/tv/ui/v2/components/PauseFrost.kt").readText()
        assertTrue(frost.contains("Build.VERSION_CODES.N || !on()) return null"))
        assertTrue(frost.contains("PauseFrost.frosts(arcLook(), arc = LocalV2Appearance.current != null)"))
        val trailer = File(root, "com/nuvio/tv/core/player/LetterboxDetector.kt").readText()
        assertTrue(trailer.substringAfter("suspend fun sample(surfaceView: SurfaceView)").substringBefore("PixelCopy.request")
            .contains("isAmlogicBox()) return null"))
        val copies = root.walkTopDown().filter { it.extension == "kt" && it.readText().contains("PixelCopy.request(") }
            .map { it.name }.sorted().toList()
        assertEquals(listOf("LetterboxDetector.kt", "PauseFrost.kt", "SoftCover.kt"), copies)
    }

    @Test
    fun `no copy in tunnelled playback, a switch to keep the smoke, and the panels read the frost`() {
        val player = File(root, "com/nuvio/tv/ui/screens/player/PlayerScreen.kt").readText()
        assertTrue(player.contains("tunnelled = { viewModel.controller.isTunnelingActiveForCurrentPlayback"))
        val frost = File(root, "com/nuvio/tv/ui/v2/components/PauseFrost.kt").readText()
        assertTrue(frost.contains("if (paused && frosts && PauseFrost.on() && !tunnelled())"))
        assertTrue(frost.contains("\"debug.arc.pausefrost\""))
        assertTrue(PauseFrost.ENABLED)
        val glass = File(root, "com/nuvio/tv/ui/v2/components/NuvioGlassSurface.kt").readText()
        assertTrue(glass.contains("else if (pauseFrost != null) it.backdropStill(pauseFrost.still, shape, shown = pauseFrost.amount)"))
        val surface = File(root, "com/nuvio/tv/ui/v2/components/ArcSurface.kt").readText()
        assertTrue(surface.contains("kind == SurfaceKind.PLAYER_PANEL && !spec.arc && PauseFrost.frosts(spec.look, arc = false)"))
    }
}
