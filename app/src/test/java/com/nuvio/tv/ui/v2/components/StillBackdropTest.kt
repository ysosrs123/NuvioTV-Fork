package com.nuvio.tv.ui.v2.components

import com.nuvio.tv.ui.components.SoftStill
import com.nuvio.tv.ui.v2.profile.PosterWallGeometry
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StillBackdropTest {
    private fun key(
        artworkUrl: String? = "https://art/a.jpg",
        posters: List<String> = emptyList(),
        look: ArcLook = ArcLook.LIQUID_GLASS,
        accent: Int = 0xFF3366AA.toInt(),
        pageWidth: Int = 3840,
        blurDp: Float = 24f
    ) = StillBake.Key(artworkUrl, "HERO", posters, look, false, accent, pageWidth, 2160, 4f, blurDp, .025f, true)

    @Test
    fun `the still maps onto a card by scale and the shift between the two corners, the same in right-to-left`() {
        assertArrayEquals(floatArrayOf(6f, -1200f, -300f), StillBake.mapping(6f, 0f, 0f, 1200f, 300f), 0.0001f)
        assertArrayEquals(floatArrayOf(6f, -1180f, -290f), StillBake.mapping(6f, 20f, 10f, 1200f, 300f), 0.0001f)
        val source = File(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory },
            "com/nuvio/tv/ui/v2/components/StillBackdrop.kt").readText()
        assertFalse(source.contains("LayoutDirection.Rtl"))
    }

    @Test
    fun `the box blur spreads within a tenth of the live blur at Enhanced, Maximum and half strength`() {
        listOf(16f, 24f, 8f, 12f).forEach { dp ->
            val live = StillBake.sigma(dp)
            val box = StillBake.boxSigma(StillBake.boxRadius(dp))
            assertTrue("$dp dp: $box against $live", abs(box - live) / live <= .10f)
        }
        assertEquals(9, StillBake.boxRadius(24f))
        assertEquals(6, StillBake.boxRadius(16f))
    }

    @Test
    fun `the still is 640 by 360 for a 960 by 540 dp page on either screen and stays under 1 MB`() {
        val size = StillBake.size(960f, 540f)
        assertEquals(640, size.width)
        assertEquals(360, size.height)
        assertTrue(size.width * size.height * 4 <= 1_000_000)
        assertEquals(StillBake.size(3840f / 4f, 2160f / 4f), StillBake.size(1920f / 2f, 1080f / 2f))
        assertEquals(402, StillBake.size(600f, 400f).width)
    }

    @Test
    fun `the still is made again only when something it shows changes`() {
        assertEquals(key(), key())
        assertNotEquals(key(), key(artworkUrl = "https://art/b.jpg"))
        assertNotEquals(key(), key(posters = listOf("p")))
        assertNotEquals(key(), key(look = ArcLook.FROSTED_GLASS))
        assertNotEquals(key(), key(accent = 0xFF00FF00.toInt()))
        assertNotEquals(key(), key(pageWidth = 1920))
        assertNotEquals(key(), key(blurDp = 12f))
    }

    @Test
    fun `only the two glass looks with live blur on Android 12 and up take the still`() {
        assertTrue(StillBake.eligible(ArcLook.LIQUID_GLASS, true, 31, playback = false, smoke = false, switchedOff = false, overLiveBlur = true))
        assertTrue(StillBake.eligible(ArcLook.FROSTED_GLASS, true, 34, playback = false, smoke = false, switchedOff = false, overLiveBlur = true))
        ArcLook.values().filterNot { it.isGlass }.forEach {
            assertFalse(it.name, StillBake.eligible(it, true, 34, playback = false, smoke = false, switchedOff = false, overLiveBlur = true))
        }
        assertFalse(StillBake.eligible(ArcLook.LIQUID_GLASS, false, 34, playback = false, smoke = false, switchedOff = false, overLiveBlur = true))
        assertFalse(StillBake.eligible(ArcLook.LIQUID_GLASS, true, 30, playback = false, smoke = false, switchedOff = false, overLiveBlur = true))
        assertFalse(StillBake.eligible(ArcLook.LIQUID_GLASS, true, 34, playback = true, smoke = false, switchedOff = false, overLiveBlur = true))
        assertFalse(StillBake.eligible(ArcLook.LIQUID_GLASS, true, 34, playback = false, smoke = true, switchedOff = false, overLiveBlur = true))
        assertFalse(StillBake.eligible(ArcLook.LIQUID_GLASS, true, 34, playback = false, smoke = false, switchedOff = true, overLiveBlur = true))
    }

    @Test
    fun `live blur stays by default, and boxes without it keep the still`() {
        assertFalse(StillBake.OVER_LIVE_BLUR)
        listOf(ArcLook.LIQUID_GLASS, ArcLook.FROSTED_GLASS).forEach {
            assertFalse(it.name, StillBake.eligible(it, true, 34, playback = false, smoke = false, switchedOff = false, family = true))
            assertTrue(it.name, StillBake.eligible(it, false, 30, playback = false, smoke = false, switchedOff = false, family = true))
            assertFalse(it.name, StillBake.eligible(it, false, 30, playback = false, smoke = false, switchedOff = true, family = true))
        }
    }

    @Test
    fun `the glass keeps its frosted body and tint and only swaps the blur for the still`() {
        val source = File(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory },
            "com/nuvio/tv/ui/v2/components/NuvioGlassSurface.kt").readText()
        assertTrue(source.contains("val frosted = tokens.liveBlur && source != null"))
        assertTrue(source.contains("if (pageStill != null) it.backdropStill(pageStill, shape"))
        val bodyAlpha = source.substringAfter("val bodyAlpha = remember(").substringBefore("\n    }")
        assertFalse(bodyAlpha.contains("pageStill"))
    }

    @Test
    fun `a flat page still blurs to the same colour`() {
        val colour = 0xFF20364A.toInt()
        val w = 64
        val h = 36
        var px = SoftStill.premultiply(IntArray(w * h) { colour })
        repeat(3) { px = SoftStill.boxBlur(px, w, h, StillBake.boxRadius(24f)) }
        val out = SoftStill.unpremultiply(px)
        listOf(16, 8, 0).forEach { shift ->
            val mean = out.map { (it shr shift) and 0xFF }.average()
            assertTrue(abs(mean - ((colour shr shift) and 0xFF)) <= 1.0)
        }
    }

    @Test
    fun `the wall and the still share one tile layout, mirrored in right-to-left`() {
        val ltr = PosterWallGeometry.tiles(1920f, 1f, rtl = false)
        val rtl = PosterWallGeometry.tiles(1920f, 1f, rtl = true)
        assertEquals(PosterWallGeometry.COLUMNS * PosterWallGeometry.ROWS, ltr.size)
        val tile = 1920f / PosterWallGeometry.TILES_ACROSS
        assertEquals(0f, ltr[0].left, .01f)
        assertEquals(-75f, ltr[0].top, .01f)
        assertEquals(tile + 12f, ltr[3].left, .01f)
        assertEquals(-15f, ltr[3].top, .01f)
        assertEquals(-75f + tile * 1.5f + 14f, ltr[1].top, .01f)
        ltr.zip(rtl).forEach { (a, b) -> assertEquals(1920f - a.right, b.left, .01f) }
        assertEquals("b", PosterWallGeometry.posterAt(listOf("a", "b", "c"), column = 0, row = 1))
        assertEquals("a", PosterWallGeometry.posterAt(listOf("a", "b", "c"), column = 1, row = 0))
        val wall = File(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory },
            "com/nuvio/tv/ui/v2/profile/ProfilePosterWall.kt").readText()
        assertTrue(wall.contains("PosterWallGeometry.posterAt(posters, column, row)"))
        assertFalse(wall.contains("maxWidth / 7"))
    }

    @Test
    fun `with the glass family on, boxes without live blur take the still too, at Enhanced's blur`() {
        assertTrue(StillBake.eligible(ArcLook.LIQUID_GLASS, false, 28, playback = false, smoke = false, switchedOff = false, family = true))
        assertTrue(StillBake.eligible(ArcLook.FROSTED_GLASS, false, 30, playback = false, smoke = false, switchedOff = false, family = true))
        assertFalse(StillBake.eligible(ArcLook.LIQUID_GLASS, false, 28, playback = false, smoke = false, switchedOff = false, family = false))
        assertFalse(StillBake.eligible(ArcLook.PURE_BLACK, false, 28, playback = false, smoke = false, switchedOff = false, family = true))
        assertFalse(StillBake.eligible(ArcLook.OBSIDIAN, false, 28, playback = false, smoke = false, switchedOff = false, family = true))
        assertFalse(StillBake.eligible(ArcLook.LIQUID_GLASS, false, 28, playback = true, smoke = false, switchedOff = false, family = true))
        assertEquals(16f, GlassFamily.blurDp(false, 0f), 0f)
        assertEquals(24f, GlassFamily.blurDp(true, 24f), 0f)
        assertEquals(.015f, GlassFamily.noise(false, 0f), 0f)
    }

    @Test
    fun `the family is off, so boxes without live blur keep their plain cards and near-solid pop-ups`() {
        assertFalse(GlassFamily.ENABLED)
        assertFalse(GlassFamily.on)
        assertFalse(StillBake.eligible(ArcLook.LIQUID_GLASS, false, 30, playback = false, smoke = false, switchedOff = false, family = GlassFamily.on))
        assertFalse(StillBake.eligible(ArcLook.FROSTED_GLASS, false, 30, playback = false, smoke = false, switchedOff = false, family = GlassFamily.on))
        val source = File(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory },
            "com/nuvio/tv/ui/v2/components/NuvioGlassSurface.kt").readText()
        assertTrue(source.contains("(tokens.liveBlur || familyOn))"))
    }

    @Test
    fun `the family keeps today's solid pop-up until the page has softened, and the bevel only on Liquid cards`() {
        val source = File(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory },
            "com/nuvio/tv/ui/v2/components/NuvioGlassSurface.kt").readText()
        assertTrue(source.contains("(1f - modalSoft.value) * GlassFamily.MODAL_UNDERLAY"))
        assertTrue(source.contains("val liquidBevel = liquid && role == GlassRole.PANEL && stillPage != null && (familyOn || tokens.liveBlur)"))
        assertTrue(source.contains("val familyOn = GlassFamily.on && glassStyle && !playback && !inPlayer"))
        val solid = 1f - (1f - GlassFamily.MODAL_UNDERLAY) * (1f - .62f)
        assertTrue(solid >= .96f)
    }
}
