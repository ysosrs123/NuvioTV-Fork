package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.core.atmosphere.AtmospherePhase
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AtmosMotionWiringATest {
    private val assets = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets")

    private fun sprites(theme: AtmosphereTheme) =
        AtmosManifest.parse(File(assets, AtmosMotions.assetFolder(theme) + "/manifest.json").readText())

    private val newYearSprites by lazy { sprites(AtmosphereTheme.NEW_YEAR) }

    private class Sink(private val watch: Set<AtmosSprite> = emptySet()) : AtmosSink {
        var quads = 0
        var bad = 0
        var watched = 0
        var frameQuads = 0
        var maxFrame = 0

        override fun additive(on: Boolean) {}

        override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) {
            count(sprite, alpha, x, y, w, h, rot, sx)
        }

        override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
            count(sprite, alpha, a, b, c, d, x, y, w, h)
        }

        fun endFrame() {
            if (frameQuads > maxFrame) maxFrame = frameQuads
            frameQuads = 0
        }

        private fun count(sprite: AtmosSprite, alpha: Float, vararg values: Float) {
            quads++
            frameQuads++
            if (sprite in watch) watched++
            if (values.any { !it.isFinite() } || !alpha.isFinite() || alpha < -1e-4f || alpha > 1.0001f) bad++
        }
    }

    private fun make(name: String, tier: AtmosTier, less: Boolean, seed: Int = 7): AtmosMotion = when (name) {
        "eve" -> NewYearMotion(tier, newYearSprites, seed, NewYearMotion.Mode.EVE, lessFlashing = less)
        "midnight" -> NewYearMotion(tier, newYearSprites, seed, NewYearMotion.Mode.MIDNIGHT, lessFlashing = less)
        "day" -> NewYearMotion(tier, newYearSprites, seed, NewYearMotion.Mode.DAY, lessFlashing = less)
        "spooky" -> SpookyMotion(tier, sprites(AtmosphereTheme.SPOOKY), seed)
        "halloween" -> SpookyMotion(tier, sprites(AtmosphereTheme.SPOOKY), seed, strong = true)
        "lunar" -> LunarNewYearMotion(tier, sprites(AtmosphereTheme.LUNAR_NEW_YEAR), seed)
        else -> LunarNewYearMotion(tier, sprites(AtmosphereTheme.LUNAR_NEW_YEAR), seed, strong = true)
    }

    private val all = listOf("eve", "midnight", "day", "spooky", "halloween", "lunar", "lunarStrong")

    private fun run(motion: AtmosMotion, seconds: Int, sink: Sink = Sink(), home: Boolean = true): Sink {
        motion.env.home = home
        motion.env.hasFocus = true
        motion.env.focusX = 18f
        motion.env.focusY = 284f
        motion.env.focusW = 157f
        motion.env.focusH = 88f
        val names = motion.moodNames
        for (frame in 0 until seconds * 60) {
            if (frame % 600 == 0) motion.setMood(names[(frame / 600) % names.size], 5f)
            motion.step(1f / 60f)
            motion.draw(sink)
            sink.endFrame()
        }
        return sink
    }

    @Test
    fun `new year, spooky and lunar new year run a minute through every mood with sane values`() {
        for (name in all) for (tier in AtmosTier.entries) for (home in listOf(true, false)) for (less in listOf(false, true)) {
            val sink = run(make(name, tier, less), 60, home = home)
            assertEquals("$name $tier home=$home less=$less", 0, sink.bad)
            assertTrue("$name $tier home=$home less=$less draws", sink.quads > 0)
        }
    }

    @Test
    fun `the fire stick tier stays inside its quad budget`() {
        val bounds = mapOf("eve" to 130, "midnight" to 130, "day" to 24, "spooky" to 16, "halloween" to 16, "lunar" to 30, "lunarStrong" to 30)
        for (name in all) for (home in listOf(true, false)) {
            val sink = run(make(name, AtmosTier.PERFORMANCE, false), 60, home = home)
            assertTrue("$name home=$home most quads in a frame ${sink.maxFrame}", sink.maxFrame <= bounds.getValue(name))
        }
    }

    @Test
    fun `nothing is drawn while the app has faded the effects out`() {
        for (name in all) {
            val motion = make(name, AtmosTier.ENHANCED, false)
            motion.env.master = 0f
            val sink = Sink()
            repeat(1800) { motion.step(1f / 60f); motion.draw(sink) }
            assertEquals(name, 0, sink.quads)
        }
    }

    @Test
    fun `less of the amount draws fewer pieces`() {
        fun quads(name: String, amount: Float): Int {
            val motion = make(name, AtmosTier.ENHANCED, false, seed = 5)
            motion.env.amount = amount
            return run(motion, 30).quads
        }
        for (name in listOf("midnight", "day", "spooky", "lunar")) {
            assertTrue(name, quads(name, 0.45f) < quads(name, 1f))
        }
    }

    @Test
    fun `bursts stay under three a second and less flashing drops the hard flashes`() {
        val hard = setOf(newYearSprites["flash"], newYearSprites["glitter0"], newYearSprites["glitter1"])
        for (tier in AtmosTier.entries) {
            val show = NewYearMotion(tier, newYearSprites, 9, NewYearMotion.Mode.MIDNIGHT)
            var last = 0
            val window = IntArray(60)
            var worst = 0
            val sink = Sink(hard)
            show.env.home = true
            for (frame in 0 until 120 * 60) {
                show.step(1f / 60f)
                show.draw(sink)
                window[frame % 60] = show.bursts - last
                last = show.bursts
                worst = maxOf(worst, window.sum())
            }
            assertTrue("$tier bursts in 120 s: ${show.bursts}", show.bursts >= 40)
            assertTrue("$tier most bursts in one second: $worst", worst < 3)
            assertTrue("$tier hard flashes drawn", sink.watched > 0)

            val soft = NewYearMotion(tier, newYearSprites, 9, NewYearMotion.Mode.MIDNIGHT, lessFlashing = true)
            val softSink = Sink(hard)
            var washPeak = 0f
            soft.env.home = true
            repeat(120 * 60) {
                soft.step(1f / 60f)
                soft.draw(softSink)
                washPeak = maxOf(washPeak, soft.washAlpha)
            }
            assertEquals("$tier flash or crackle with less flashing", 0, softSink.watched)
            assertTrue("$tier soft wash peak $washPeak", washPeak in 0.01f..0.1601f)
            assertEquals(show.bursts, soft.bursts)
        }
    }

    @Test
    fun `the new year modes follow the calendar phase`() {
        assertEquals(NewYearMotion.Mode.EVE, NewYearMotion.modeFor(AtmospherePhase.NORMAL))
        assertEquals(NewYearMotion.Mode.EVE, NewYearMotion.modeFor(AtmospherePhase.NEW_YEAR_EVE))
        assertEquals(NewYearMotion.Mode.EVE, NewYearMotion.modeFor(AtmospherePhase.NEW_YEAR_COUNTDOWN))
        assertEquals(NewYearMotion.Mode.MIDNIGHT, NewYearMotion.modeFor(AtmospherePhase.NEW_YEAR_MIDNIGHT))
        assertEquals(NewYearMotion.Mode.DAY, NewYearMotion.modeFor(AtmospherePhase.NEW_YEAR_DAY))
        val day = AtmosMotions.create(AtmosphereTheme.NEW_YEAR, AtmosTier.PERFORMANCE, newYearSprites, 3, false,
            phase = AtmospherePhase.NEW_YEAR_DAY) as NewYearMotion
        assertEquals(NewYearMotion.Mode.DAY, day.mode)
        repeat(60 * 60) { day.step(1f / 60f) }
        assertEquals(0, day.bursts)

        fun bursts(mode: NewYearMotion.Mode): Int {
            val motion = NewYearMotion(AtmosTier.PERFORMANCE, newYearSprites, 3, mode)
            repeat(120 * 60) { motion.step(1f / 60f) }
            return motion.bursts
        }
        assertTrue(bursts(NewYearMotion.Mode.EVE) < bursts(NewYearMotion.Mode.MIDNIGHT))
    }

    @Test
    fun `the wash follows each burst and fades`() {
        val motion = NewYearMotion(AtmosTier.PERFORMANCE, newYearSprites, 4, NewYearMotion.Mode.MIDNIGHT)
        var seen = 0f
        repeat(30 * 60) {
            motion.step(1f / 60f)
            seen = maxOf(seen, motion.washAlpha)
            assertTrue(motion.washColour in NewYearMotion.COLOUR_NAMES.indices)
        }
        assertTrue("wash peak $seen", seen > 0.25f && seen <= 0.34f)
    }

    @Test
    fun `strong days start on the strong mood and bats come out`() {
        val halloween = SpookyMotion(AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.SPOOKY), 2, strong = true)
        assertTrue(halloween.strong)
        repeat(60 * 60) { halloween.step(1f / 60f) }
        assertTrue("flights ${halloween.flights}", halloween.flights >= 1)
        val created = AtmosMotions.create(AtmosphereTheme.LUNAR_NEW_YEAR, AtmosTier.PERFORMANCE,
            sprites(AtmosphereTheme.LUNAR_NEW_YEAR), 2, false, strong = true) as LunarNewYearMotion
        assertTrue(created.strong)
        assertEquals(listOf("fewLanterns", "festival", "strong"), created.moodNames)
    }
}
