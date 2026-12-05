package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StormFlashTest {
    private val sprites = AtmosManifest.parse(
        File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets/" + AtmosMotions.assetFolder(AtmosphereTheme.STORM) + "/manifest.json").readText()
    )

    private class Run(
        val onsets: List<Float>,
        val drawn: List<Float>,
        val strokes: Int,
        val events: Int,
        val fullStrokes: List<Int>,
        val farStrokes: List<Int>,
        val fullPeaks: List<Float>
    )

    /** The strongest light drawn on top of the picture in one frame: sky glow, hero lift, channel or a drop's glint. */
    private class BrightestSink : AtmosSink {
        private var additive = false
        var brightest = 0f

        override fun additive(on: Boolean) { additive = on }

        override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) {
            if (additive && alpha > brightest) brightest = alpha
        }

        override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
            if (additive && alpha > brightest) brightest = alpha
        }
    }

    private class Rises {
        private var bright = false
        val at = ArrayList<Float>()

        fun see(time: Float, value: Float) {
            if (!bright && value >= BRIGHT) {
                bright = true
                at += time
            } else if (bright && value <= DARK) {
                bright = false
            }
        }
    }

    /**
     * Steps and draws a storm frame by frame and notes every rise from dark to bright, as a viewer would see it, both
     * in the light the motion keeps and in what it draws. Steps are held to 0.05 s as the effect layer holds them,
     * so on a slow box the storm runs slower than the clock the flashes are counted on.
     */
    private fun watch(fps: Int, less: Boolean, seed: Int, seconds: Int): Run {
        val storm = StormMotion(AtmosTier.PERFORMANCE, sprites, seed, mood = "downpour", lessFlashing = less)
        storm.env.pace = 1.7f
        val dt = minOf(1f / fps, 0.05f)
        val sink = BrightestSink()
        val drawn = Rises()
        val onsets = ArrayList<Float>()
        val fullStrokes = ArrayList<Int>()
        val farStrokes = ArrayList<Int>()
        val fullPeaks = ArrayList<Float>()
        var bright = false
        var peakUntil = -1f
        var peak = 0f
        for (frame in 0 until seconds * fps) {
            val time = frame / fps.toFloat()
            if (frame % (fps * 120) == 0) storm.setMood(StormMotion.MOOD_NAMES[(frame / (fps * 120)) % 3], 8f)
            val strikes = storm.strikes
            val far = storm.farFlashes
            val lit = storm.strokesLit
            storm.step(dt)
            sink.brightest = 0f
            storm.draw(sink)
            drawn.see(time, sink.brightest)
            if (storm.strikes > strikes) {
                fullStrokes += storm.strokesLit - lit
                peakUntil = time + 0.1f
                peak = 0f
            }
            if (storm.farFlashes > far) farStrokes += storm.strokesLit - lit
            val light = storm.light
            if (time <= peakUntil) {
                peak = maxOf(peak, light)
                if (time + 1f / fps > peakUntil) fullPeaks += peak
            }
            if (!bright && light >= BRIGHT) {
                bright = true
                onsets += time
            } else if (bright && light <= DARK) {
                bright = false
            }
        }
        return Run(onsets, drawn.at, storm.strokesLit, storm.strikes + storm.farFlashes, fullStrokes, farStrokes, fullPeaks)
    }

    private fun assertUnderThreeASecond(run: Run, what: String) {
        for ((kind, rises) in listOf("light" to run.onsets, "drawn" to run.drawn)) {
            for (i in 0 until rises.size - 2) {
                val span = rises[i + 2] - rises[i]
                assertTrue("$what $kind: three flashes inside $span s at ${rises[i]} s", span > 1f)
            }
        }
    }

    @Test
    fun `lightning never flashes three times in one second, at 60 or 30 frames a second`() {
        for (fps in listOf(60, 30)) for (seed in 1..2) {
            val run = watch(fps, less = false, seed = seed, seconds = 3600)
            val what = "$fps fps seed $seed"
            assertUnderThreeASecond(run, what)
            assertTrue("$what onsets ${run.onsets.size}", run.onsets.size > 400)
            assertEquals("$what: every stroke is seen as its own flash", run.strokes, run.onsets.size)
            assertEquals("$what: and drawn as one", run.strokes, run.drawn.size)
            assertTrue("$what: full strikes ${run.fullStrokes.size}", run.fullStrokes.size > 60)
            assertTrue("$what: ${run.fullStrokes.toSet()}", run.fullStrokes.all { it in 2..4 })
            assertTrue("$what: some strikes have three or four strokes", run.fullStrokes.count { it >= 3 } > run.fullStrokes.size / 3)
            assertTrue("$what: ${run.farStrokes.toSet()}", run.farStrokes.all { it in 1..2 })
            assertTrue("$what: peaks ${run.fullPeaks.min()}", run.fullPeaks.all { it >= 0.99f })
        }
    }

    @Test
    fun `less flashing keeps one soft swell per flash, at 60 or 30 frames a second`() {
        for (fps in listOf(60, 30)) {
            val run = watch(fps, less = true, seed = 3, seconds = 3600)
            val what = "less $fps fps"
            assertUnderThreeASecond(run, what)
            assertEquals(what, run.events, run.onsets.size)
            assertEquals(what, run.events, run.strokes)
            assertEquals(what, run.events, run.drawn.size)
            assertTrue("$what peaks ${run.fullPeaks.maxOrNull()}", run.fullPeaks.all { it < 0.23f })
        }
    }

    @Test
    fun `a slow box at 20 or 15 frames a second never sees three flashes in one second either`() {
        for (fps in listOf(20, 15)) for (less in listOf(false, true)) {
            val run = watch(fps, less = less, seed = 6, seconds = 3600)
            val what = "$fps fps less=$less"
            assertUnderThreeASecond(run, what)
            assertTrue("$what drawn ${run.drawn.size}", run.drawn.size > 100)
            assertTrue("$what: no more rises than strokes", run.drawn.size <= run.strokes && run.onsets.size <= run.strokes)
        }
    }

    @Test
    fun `a pace change shows within half a minute and never brings a strike sooner than promised`() {
        for (seed in 1..10) {
            val storm = StormMotion(AtmosTier.PERFORMANCE, sprites, seed, mood = "passing")
            storm.env.pace = 0.55f
            repeat(20 * 30) { storm.step(0.05f) }
            val strikes = storm.strikes
            val waited = storm.quietFor
            storm.env.pace = 1.7f
            var t = 0f
            while (storm.strikes == strikes && t < 200f) {
                storm.step(0.05f)
                t += 0.05f
            }
            val soonest = minOf(waited, StormMotion.STRIKE_RESUME_MIN)
            val latest = maxOf(soonest, waited * 0.55f / 1.7f)
            assertTrue("seed $seed came after $t s, was due in $waited s", t >= soonest - 0.1f && t <= latest + 0.1f)
        }
    }

    @Test
    fun `a stroke holds for a frame at 30 a second and the dark between strokes shows`() {
        assertTrue(StormMotion.STROKE_HOLD > 1f / 30f && StormMotion.FIRST_HOLD > 1f / 30f)
        val darkBetween = StormMotion.STROKE_GAP - StormMotion.FIRST_HOLD - StormMotion.FALL_LENGTH
        assertTrue("dark for $darkBetween s", darkBetween > 2f / 30f)
        assertTrue(StormMotion.RESTRIKE_AT >= StormMotion.FLASH_WINDOW)
        assertTrue(StormMotion.FLASH_WINDOW - 1f > 2f / 30f)
    }

    private class LiftSink : AtmosSink {
        var additive = false
        var lifts = 0
        var bad = 0

        override fun additive(on: Boolean) { additive = on }

        override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) {
            if (additive && w >= 1400f) lifts++
            if (!alpha.isFinite() || alpha < 0f || alpha > 1f) bad++
        }

        override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) {}
    }

    private fun lifts(less: Boolean, home: Boolean): LiftSink {
        val storm = StormMotion(AtmosTier.ENHANCED, sprites, 5, mood = "downpour", lessFlashing = less)
        storm.env.home = home
        storm.env.pace = 1.7f
        val sink = LiftSink()
        repeat(60 * 300) {
            storm.step(1f / 60f)
            storm.draw(sink)
        }
        assertTrue(storm.strikes > 5)
        assertEquals(0, sink.bad)
        return sink
    }

    @Test
    fun `a strike lifts the whole hero for an instant with one quad, less flashing and Who's watching do not`() {
        val home = lifts(less = false, home = true)
        assertTrue("lift frames ${home.lifts}", home.lifts in 20..2000)
        assertEquals(0, lifts(less = true, home = true).lifts)
        assertEquals(0, lifts(less = false, home = false).lifts)
    }

    companion object {
        private const val BRIGHT = 0.08f
        private const val DARK = 0.03f
    }
}
