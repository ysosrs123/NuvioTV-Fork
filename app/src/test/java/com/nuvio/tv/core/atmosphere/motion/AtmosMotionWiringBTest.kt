package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AtmosMotionWiringBTest {
    private val assets = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets")

    private val themes = listOf(
        AtmosphereTheme.COSY, AtmosphereTheme.CINEMA, AtmosphereTheme.NEON,
        AtmosphereTheme.SAKURA, AtmosphereTheme.VALENTINES, AtmosphereTheme.EASTER, AtmosphereTheme.NOIR,
        AtmosphereTheme.BIOLUMINESCENT
    )

    private fun sprites(theme: AtmosphereTheme, southern: Boolean = true) =
        AtmosManifest.parse(File(assets, AtmosMotions.assetFolder(theme, southern) + "/manifest.json").readText())

    private fun motion(theme: AtmosphereTheme, tier: AtmosTier, seed: Int = 7, less: Boolean = false) =
        AtmosMotions.create(theme, tier, sprites(theme), seed, less)!!

    private class CountingSink : AtmosSink {
        var quads = 0
        var bad = 0
        var additive = false

        override fun additive(on: Boolean) { additive = on }

        override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) {
            count(alpha, x, y, w, h, rot, sx)
        }

        override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
            count(alpha, a, b, c, d, x, y, w, h)
        }

        private fun count(alpha: Float, vararg values: Float) {
            quads++
            if (values.any { !it.isFinite() } || !alpha.isFinite() || alpha < -1e-4f || alpha > 1.0001f) bad++
        }
    }

    private fun run(motion: AtmosMotion, seconds: Int, home: Boolean = true, sink: CountingSink = CountingSink()): CountingSink {
        motion.env.home = home
        motion.env.hasFocus = true
        motion.env.focusX = 18f
        motion.env.focusY = 284f
        motion.env.focusW = 157f
        motion.env.focusH = 88f
        val names = motion.moodNames
        for (frame in 0 until seconds * 60) {
            if (frame == 1500) motion.env.focusX = 184f
            if (frame % 600 == 0) motion.setMood(names[(frame / 600) % names.size], 5f)
            motion.step(1f / 60f)
            motion.draw(sink)
        }
        return sink
    }

    @Test
    fun `every theme runs for a minute through every mood with sane values`() {
        for (theme in themes) {
            for (tier in AtmosTier.entries) for (home in listOf(true, false)) for (less in listOf(false, true)) {
                val sink = run(motion(theme, tier, less = less), 60, home)
                assertEquals("$theme $tier home=$home less=$less", 0, sink.bad)
                assertTrue("$theme $tier home=$home draws", sink.quads > 0)
            }
        }
    }

    @Test
    fun `the northern easter is the sakura blossom with the sakura assets`() {
        val north = AtmosMotions.create(AtmosphereTheme.EASTER, AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.EASTER, false), 7, false, southern = false)!!
        assertTrue(north is SakuraMotion)
        assertEquals(SakuraMotion.MOOD_NAMES, north.moodNames)
        assertEquals("atmosphere/sakura", AtmosMotions.assetFolder(AtmosphereTheme.EASTER, southern = false))
        assertEquals("atmosphere/easter", AtmosMotions.assetFolder(AtmosphereTheme.EASTER))
        assertTrue(motion(AtmosphereTheme.EASTER, AtmosTier.PERFORMANCE) is EasterMotion)
        assertEquals(0, run(north, 30).bad)
    }

    @Test
    fun `the fire stick tier stays inside its quad budget`() {
        // every piece of the tier out at once, plus the still quads: Cinema's grain covers the whole wall on Who's watching
        val budget = mapOf(
            AtmosphereTheme.COSY to 28f,
            AtmosphereTheme.CINEMA to 68f,
            AtmosphereTheme.NEON to 56f,
            AtmosphereTheme.SAKURA to 27f,
            AtmosphereTheme.VALENTINES to 21f,
            AtmosphereTheme.EASTER to 14f,
            AtmosphereTheme.NOIR to 64f,
            AtmosphereTheme.BIOLUMINESCENT to 48f
        )
        for (theme in themes) for (home in listOf(true, false)) {
            val sink = run(motion(theme, AtmosTier.PERFORMANCE), 60, home)
            val perFrame = sink.quads / 3600f
            println("quads per frame $theme home=$home performance ${"%.1f".format(perFrame)}")
            assertTrue("$theme home=$home quads per frame $perFrame", perFrame <= budget.getValue(theme))
            val enhanced = run(motion(theme, AtmosTier.ENHANCED), 60, home).quads / 3600f
            println("quads per frame $theme home=$home enhanced ${"%.1f".format(enhanced)}")
        }
    }

    @Test
    fun `nothing is drawn while the app has faded the effects out`() {
        for (theme in themes) {
            val m = motion(theme, AtmosTier.ENHANCED, seed = 3)
            m.env.master = 0f
            m.env.hasFocus = true
            m.env.focusW = 157f
            m.env.focusH = 88f
            val sink = CountingSink()
            repeat(600) { m.step(1f / 60f); m.draw(sink) }
            assertEquals("$theme", 0, sink.quads)
        }
    }

    @Test
    fun `less of the amount draws fewer pieces`() {
        for (theme in themes) {
            fun quads(amount: Float): Int {
                val m = motion(theme, AtmosTier.ENHANCED, seed = 5)
                m.env.amount = amount
                val sink = CountingSink()
                repeat(1200) { m.step(1f / 60f); m.draw(sink) }
                return sink.quads
            }
            val less = quads(0.45f)
            val normal = quads(0.75f)
            val full = quads(1f)
            assertTrue("$theme $less < $normal", less < normal)
            assertTrue("$theme $normal < $full", normal < full)
        }
    }

    @Test
    fun `falling pieces start again at the top and never leave the stage for good`() {
        for (theme in listOf(AtmosphereTheme.SAKURA, AtmosphereTheme.VALENTINES, AtmosphereTheme.EASTER)) {
            for (tier in AtmosTier.entries) for (home in listOf(true, false)) {
                val m = motion(theme, tier) as AtmosPetalMotion
                val flutter = m.petals
                m.env.home = home
                for (frame in 0 until 60 * 60) {
                    if (frame % 600 == 0) m.setMood(m.moodNames[(frame / 600) % m.moodNames.size], 5f)
                    m.step(1f / 60f)
                    for (j in 0 until flutter.count) {
                        assertTrue("$theme y ${flutter.y[j]}", flutter.y[j] >= -60f && flutter.y[j] <= flutter.bottom() + flutter.size[j] + 10f)
                        assertTrue("$theme x ${flutter.x[j]}", flutter.x[j] >= -flutter.spawnLeft - 45f && flutter.x[j] <= STAGE_W + 65f)
                    }
                }
                assertTrue("$theme $tier respawns ${flutter.respawns}", flutter.respawns > flutter.count)
            }
        }
    }

    @Test
    fun `the wood pops within its window and the lively fire pops more`() {
        val sprites = sprites(AtmosphereTheme.COSY)
        val steady = CosyMotion(AtmosTier.PERFORMANCE, sprites, 11)
        repeat(60 * 120) { steady.step(1f / 60f) }
        assertTrue("pops in 120 s: ${steady.pops}", steady.pops in (120 / CosyMotion.POP_MAX).toInt()..(1 + 120 / CosyMotion.POP_MIN).toInt())
        val lively = CosyMotion(AtmosTier.PERFORMANCE, sprites, 11, mood = "lively")
        repeat(60 * 120) { lively.step(1f / 60f) }
        assertTrue("lively ${lively.pops} > steady ${steady.pops}", lively.pops > steady.pops)
    }

    @Test
    fun `the neon tube strikes when focus lands and only its glow wants the accent`() {
        val sprites = sprites(AtmosphereTheme.NEON)
        val neon = NeonMotion(AtmosTier.PERFORMANCE, sprites, 9)
        neon.env.hasFocus = true
        neon.env.focusX = 18f
        neon.env.focusY = 284f
        neon.env.focusW = 157f
        neon.env.focusH = 88f
        neon.step(1f / 60f)
        val first = neon.tubeStrikes
        repeat(60) { neon.step(1f / 60f) }
        assertEquals(first, neon.tubeStrikes)
        neon.env.focusX = 184f
        neon.step(1f / 60f)
        assertEquals(first + 1, neon.tubeStrikes)
        neon.focusLanded()
        assertEquals(first + 2, neon.tubeStrikes)

        assertTrue(neon.wantsAccent(sprites["tubeGlowCorner"]))
        assertTrue(neon.wantsAccent(sprites["tubeGlowEdge"]))
        assertFalse(neon.wantsAccent(sprites["tubeCoreEdge"]))
        assertEquals(2, neon.accentSprites.size)

        fun tubeQuads(focus: Boolean): Int {
            val m = NeonMotion(AtmosTier.PERFORMANCE, sprites, 9, mood = "lateNight")
            m.env.hasFocus = focus
            m.env.focusX = 18f
            m.env.focusY = 284f
            m.env.focusW = 157f
            m.env.focusH = 88f
            val sink = CountingSink()
            repeat(60) { m.step(1f / 60f); m.draw(sink); m.drawFocus(sink) }
            return sink.quads
        }
        assertEquals("16 tube quads a frame while a card has the focus", 16 * 60, tubeQuads(true) - tubeQuads(false))
    }

    @Test
    fun `cinema starts on the classic print`() {
        val cinema = CinemaMotion(AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.CINEMA), 1)
        assertEquals(listOf("classic", "cleanPrint", "oldPrint"), cinema.moodNames)
        assertEquals(0, run(cinema, 20).bad)
    }
}
