package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AtmosMotionTest {
    private val assets = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets")

    private fun sprites(theme: AtmosphereTheme) =
        AtmosManifest.parse(File(assets, AtmosMotions.assetFolder(theme) + "/manifest.json").readText())

    private class CountingSink : AtmosSink {
        var quads = 0
        var bad = 0
        var additive = false
        var additiveQuads = 0

        override fun additive(on: Boolean) { additive = on }

        override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) {
            count(alpha, x, y, w, h, rot, sx)
        }

        override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
            count(alpha, a, b, c, d, x, y, w, h)
        }

        private fun count(alpha: Float, vararg values: Float) {
            quads++
            if (additive) additiveQuads++
            if (values.any { !it.isFinite() } || !alpha.isFinite() || alpha < -1e-4f || alpha > 1.0001f) bad++
        }
    }

    private fun run(motion: AtmosMotion, seconds: Int, home: Boolean = true): CountingSink {
        val sink = CountingSink()
        motion.env.home = home
        val names = motion.moodNames
        for (frame in 0 until seconds * 60) {
            if (frame % 600 == 0) motion.setMood(names[(frame / 600) % names.size], 5f)
            motion.step(1f / 60f)
            motion.draw(sink)
        }
        return sink
    }

    @Test
    fun `the random sequence is the reference one`() {
        val seeded = AtmosRandom(2026)
        val expected = doubleArrayOf(0.45540769933722913, 0.30849614599719644, 0.6611574492417276, 0.6184752183035016)
        expected.forEach { assertEquals(it, seeded.next().toDouble(), 1e-6) }
        val one = AtmosRandom(1)
        assertEquals(0.6270739405881613, one.next().toDouble(), 1e-6)
        assertEquals(0.002735721180215478, one.next().toDouble(), 1e-6)
    }

    @Test
    fun `the hero mask follows the scrim and never covers the rows`() {
        assertEquals(0f, AtmosMath.heroMaskX(0f, 0f), 1e-4f)
        assertEquals(0.34f, AtmosMath.heroMaskX(0f, 0.34f), 1e-4f)
        assertEquals(1f, AtmosMath.heroMaskX(0.65f * STAGE_W, 0f), 1e-4f)
        assertEquals(1f, AtmosMath.heroMaskX(900f, 0f), 1e-4f)
        assertTrue(AtmosMath.heroMaskX(300f, 0f) < AtmosMath.heroMaskX(500f, 0f))
        assertEquals(1f, AtmosMath.heroMaskY(100f), 1e-4f)
        assertEquals(0f, AtmosMath.heroMaskY(AtmosMath.HERO_FADE_END), 1e-4f)
        assertEquals(0f, AtmosMath.heroMaskY(400f), 1e-4f)
    }

    @Test
    fun `the profile mask keeps effects off the avatars, the buttons and the title`() {
        assertEquals(0f, AtmosMath.profilesMask(480f, 350f), 1e-4f)
        assertEquals(0f, AtmosMath.profilesMask(480f, 496f), 1e-4f)
        assertEquals(0f, AtmosMath.profilesMask(480f, 104f), 1e-4f)
        assertEquals(1f, AtmosMath.profilesMask(60f, 60f), 1e-3f)
    }

    @Test
    fun `thinning fades the boundary piece instead of dropping it`() {
        assertEquals(1f, AtmosMath.share(1f, 9, 10), 0f)
        assertEquals(0f, AtmosMath.share(0.5f, 5, 10), 0f)
        assertEquals(1f, AtmosMath.share(0.5f, 4, 10), 0f)
        assertEquals(0.5f, AtmosMath.share(0.45f, 4, 10), 1e-4f)
    }

    @Test
    fun `a mood eases every number to the next set and lands on it`() {
        val mood = AtmosMood(listOf("a", "b"), arrayOf(floatArrayOf(0f, 10f), floatArrayOf(1f, 20f)), "a")
        mood.set("b", 2f)
        mood.step(1f)
        assertEquals(0.5f, mood.p[0], 1e-4f)
        assertEquals(15f, mood.p[1], 1e-4f)
        mood.step(5f)
        assertEquals(1f, mood.p[0], 0f)
        assertEquals(20f, mood.p[1], 0f)
        assertEquals("b", mood.name)
        mood.set("nothing", 2f)
        assertEquals("b", mood.name)
    }

    @Test
    fun `christmas and storm run for a minute through every mood with sane values`() {
        for (theme in listOf(AtmosphereTheme.CHRISTMAS, AtmosphereTheme.STORM)) {
            for (tier in AtmosTier.entries) for (home in listOf(true, false)) for (less in listOf(false, true)) {
                val motion = AtmosMotions.create(theme, tier, sprites(theme), 7, less)!!
                val sink = run(motion, 60, home)
                assertEquals("$theme $tier home=$home less=$less", 0, sink.bad)
                assertTrue("$theme $tier draws", sink.quads > 0)
            }
        }
    }

    @Test
    fun `the fire stick tier stays inside its piece budget`() {
        val snow = run(AtmosMotions.create(AtmosphereTheme.CHRISTMAS, AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.CHRISTMAS), 7, false)!!, 60)
        assertTrue("snow quads per frame ${snow.quads / 3600f}", snow.quads / 3600f <= 60f)
        val rain = run(AtmosMotions.create(AtmosphereTheme.STORM, AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.STORM), 7, false)!!, 60)
        assertTrue("rain quads per frame ${rain.quads / 3600f}", rain.quads / 3600f <= 140f)
    }

    @Test
    fun `nothing is drawn while the app has faded the effects out`() {
        val motion = AtmosMotions.create(AtmosphereTheme.STORM, AtmosTier.ENHANCED, sprites(AtmosphereTheme.STORM), 3, false)!!
        motion.env.master = 0f
        val sink = CountingSink()
        repeat(600) { motion.step(1f / 60f); motion.draw(sink) }
        assertEquals(0, sink.quads)
    }

    @Test
    fun `less of the amount draws fewer pieces`() {
        fun quads(amount: Float): Int {
            val motion = AtmosMotions.create(AtmosphereTheme.CHRISTMAS, AtmosTier.ENHANCED, sprites(AtmosphereTheme.CHRISTMAS), 5, false)!!
            motion.env.amount = amount
            val sink = CountingSink()
            repeat(1200) { motion.step(1f / 60f); motion.draw(sink) }
            return sink.quads
        }
        assertTrue(quads(0.45f) < quads(0.75f))
        assertTrue(quads(0.75f) < quads(1f))
    }

    private fun strikesInAnHour(mood: String, pace: Float, seed: Int = 11): Int {
        val storm = StormMotion(AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.STORM), seed, mood = mood)
        storm.env.pace = pace
        repeat(20 * 3600) { storm.step(0.05f) }
        return storm.strikes
    }

    @Test
    fun `the amount of effects sets how often lightning strikes`() {
        val less = strikesInAnHour("downpour", 0.55f)
        val normal = strikesInAnHour("downpour", 1f)
        val more = strikesInAnHour("downpour", 1.7f)
        assertTrue("downpour less $less", less in 62..98)
        assertTrue("downpour normal $normal", normal in 115..175)
        assertTrue("downpour more $more", more in 200..290)
        assertTrue(more > normal * 1.4f && normal > less * 1.5f)
    }

    @Test
    fun `a passing storm still strikes, fewer than a downpour, and drizzle keeps only far flashes`() {
        val passing = strikesInAnHour("passing", 1f)
        assertTrue("passing normal $passing", passing in 48..78)
        assertTrue(passing < strikesInAnHour("downpour", 1f) / 2)
        assertTrue(strikesInAnHour("passing", 1.7f) > passing * 1.4f)

        val drizzle = StormMotion(AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.STORM), 11, mood = "drizzle")
        repeat(20 * 3600) { drizzle.step(0.05f) }
        assertEquals(0, drizzle.strikes)
        assertTrue("far flashes in drizzle ${drizzle.farFlashes}", drizzle.farFlashes in 55..110)
    }

    @Test
    fun `strikes come back within about half a minute when the drizzle turns to a downpour`() {
        for (seed in 1..20) {
            val storm = StormMotion(AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.STORM), seed, mood = "drizzle")
            repeat(60 * 30) { storm.step(1f / 60f) }
            storm.setMood("downpour", 8f)
            var waited = 0f
            while (storm.strikes == 0 && waited < 120f) {
                storm.step(1f / 60f)
                waited += 1f / 60f
            }
            assertTrue("seed $seed waited $waited s", waited >= StormMotion.STRIKE_RESUME_MIN - 0.1f && waited <= 37f)
        }
    }

    @Test
    fun `strikes keep their distance and come no sooner than promised`() {
        val storm = StormMotion(AtmosTier.ENHANCED, sprites(AtmosphereTheme.STORM), 4, mood = "downpour")
        storm.env.pace = 1.7f
        val names = StormMotion.MOOD_NAMES
        var time = 0f
        var promised = 0f
        var last = -100f
        var seen = 0
        for (frame in 0 until 60 * 7200) {
            if (frame % (60 * 150) == 0) storm.setMood(names[(frame / (60 * 150)) % names.size], 8f)
            if (frame % (60 * 400) == 0) storm.env.pace = if (storm.env.pace > 1f) 0.55f else 1.7f
            val before = storm.strikes
            storm.step(1f / 60f)
            time += 1f / 60f
            if (storm.strikes > before) {
                assertTrue("strike at $time promised quiet until $promised", time >= promised - 1e-3f)
                if (seen > 0) assertTrue("gap ${time - last}", time - last >= StormMotion.STRIKE_GAP_MIN - 1e-3f)
                last = time
                seen++
                promised = 0f
            }
            promised = maxOf(promised, time + minOf(storm.quietFor, StormMotion.STRIKE_RESUME_MIN - 0.5f))
        }
        assertTrue("strikes: $seen", seen > 100)
    }

    @Test
    fun `a downpour strikes within its window and less flashing draws no channel`() {
        val storm = StormMotion(AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.STORM), 11, mood = "downpour")
        repeat(60 * 100) { storm.step(1f / 60f) }
        assertTrue("strikes in 100 s: ${storm.strikes}", storm.strikes in 2..8)

        val calm = StormMotion(AtmosTier.PERFORMANCE, sprites(AtmosphereTheme.STORM), 11, mood = "drizzle")
        repeat(60 * 200) { calm.step(1f / 60f) }
        assertEquals(0, calm.strikes)
    }

    @Test
    fun `every theme has a motion that can be made from its own files`() {
        for (theme in AtmosphereTheme.entries) {
            assertTrue("$theme", AtmosMotions.has(theme))
            assertTrue("$theme", File(File(assets, AtmosMotions.assetFolder(theme)), "manifest.json").isFile)
            AtmosMotions.create(theme, AtmosTier.PERFORMANCE, sprites(theme), 1, false)
        }
    }
}
