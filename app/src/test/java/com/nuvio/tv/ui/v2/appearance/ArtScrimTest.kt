package com.nuvio.tv.ui.v2.appearance

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtScrimTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test
    fun `the artwork lands where Crop with a top end alignment puts it`() {
        assertArrayEquals(floatArrayOf(2f, 2f, 0f, 0f), ArtScrim.cropTopEnd(1920, 1080, 3840f, 2160f, rtl = false), 0f)
        assertArrayEquals(floatArrayOf(1.5f, 1.5f, 0f, 0f), ArtScrim.cropTopEnd(1280, 720, 1920f, 1080f, rtl = false), 0f)
        assertArrayEquals(floatArrayOf(1.92f, 1.92f, 0f, 0f), ArtScrim.cropTopEnd(1000, 1000, 1920f, 1080f, rtl = false), 1e-4f)
        assertArrayEquals(floatArrayOf(1.35f, 1.35f, -780f, 0f), ArtScrim.cropTopEnd(2000, 800, 1920f, 1080f, rtl = false), 1e-4f)
        assertArrayEquals(floatArrayOf(1.35f, 1.35f, 0f, 0f), ArtScrim.cropTopEnd(2000, 800, 1920f, 1080f, rtl = true), 1e-4f)
        assertArrayEquals(floatArrayOf(1f, 1f, 0f, 0f), ArtScrim.cropTopEnd(0, 800, 1920f, 1080f, rtl = false), 0f)
    }

    @Test
    fun `Sources keeps its shade and shows the artwork through it the same way`() {
        assertArrayEquals(floatArrayOf(0f, .15f, .30f, .50f, .70f, .85f, 1f), ArtScrim.SOURCES_STOPS, 0f)
        assertArrayEquals(floatArrayOf(1f, .85f, .40f, .15f, .40f, .85f, 1f), ArtScrim.SOURCES_SHADE, 0f)
        assertArrayEquals(floatArrayOf(0f, .075f, .3f, .425f, .3f, .075f, 0f), ArtScrim.sourcesArtAlpha(.5f), 1e-6f)
        assertArrayEquals(floatArrayOf(0f, .105f, .42f, .595f, .42f, .105f, 0f), ArtScrim.sourcesArtAlpha(.7f), 1e-6f)
    }

    @Test
    fun `the one draw is off unless the switch asks for it, and never on old systems`() {
        assertFalse(ArtScrim.ENABLED)
        assertFalse(ArtScrim.on(sdk = 34))
        assertTrue(ArtScrim.on(wanted = true, sdk = 28))
        assertTrue(ArtScrim.on(wanted = true, sdk = 34))
        assertFalse(ArtScrim.on(wanted = true, sdk = 27))
    }

    @Test
    fun `without loaded artwork the details page keeps its page colour and shade`() {
        val fold = DetailArtFold(on = true)
        fold.artAlpha = { 1f }
        fold.shadeAlpha = { 1f }
        assertFalse(fold.covers())
        assertFalse(fold.folds())
        assertFalse(DetailArtFold(on = false).covers())
    }

    @Test
    fun `the screens use the one draw and keep the old layers behind the switch`() {
        val details = File(root, "com/nuvio/tv/ui/screens/detail/MetaDetailsScreen.kt").readText()
        assertTrue(details.contains("drawBehind { if (!artFold.covers()) drawRect(pageColour) }"))
        assertTrue(details.contains(".drawLeftGradient(leftGradient) { if (artFold?.folds() == true) 0f else gradientAlphaState.value }"))
        assertTrue(details.contains(".drawLeftGradient(shade) { if (artFold.folds()) 0f else 1f }"))
        assertTrue(details.contains("if (gradientAlpha <= 0f) return@drawBehind"))
        assertTrue(details.contains("if (art != null && shade != null && artFold?.folds() == true)"))
        assertTrue(details.contains("artFold.trailer = isAnyTrailerPlaying"))
        assertTrue(details.contains("SideEffect { artFold.handoff = handoffShown }"))
        val sources = File(root, "com/nuvio/tv/ui/screens/stream/StreamScreen.kt").readText()
        assertTrue(sources.contains("val folded = oneDraw && (backdropModel == null || art != null)"))
        assertTrue(sources.contains("if (folded) Modifier.drawWithContent { } else Modifier.graphicsLayer { alpha = imageAlpha }"))
        assertTrue(sources.contains("ArtScrim.SOURCES_SHADE"))
        val glass = File(root, "com/nuvio/tv/ui/v2/components/NuvioGlassSurface.kt").readText()
        assertTrue(glass.contains("return if (state != null && v2GlassSourceActive()) hazeSource(state) else this"))
    }
}
