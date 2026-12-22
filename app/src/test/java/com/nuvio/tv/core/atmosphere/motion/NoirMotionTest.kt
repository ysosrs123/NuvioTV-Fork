package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NoirMotionTest {
    private val SLATS = 13
    private val assets = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets")
    private val sprites = AtmosManifest.parse(File(assets, "atmosphere/noir/manifest.json").readText())

    private class SlatSink(private val slat: AtmosSprite) : AtmosSink {
        val corners = ArrayList<FloatArray>()
        val alphas = ArrayList<Float>()

        override fun additive(on: Boolean) {}

        override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) {}

        override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
            if (sprite !== slat) return
            corners += floatArrayOf(a, b, c, d, x, y)
            alphas += alpha
        }
    }

    private fun frame(m: NoirMotion): SlatSink = SlatSink(sprites["slat"]).also { m.draw(it) }

    @Test
    fun `the blinds stay where they are while the headlights pass`() {
        val m = NoirMotion(AtmosTier.ENHANCED, sprites, 4)
        m.env.home = false
        m.step(1f / 60f)
        val before = frame(m)
        m.passCar()
        val shapes = ArrayList<SlatSink>()
        repeat((NoirMotion.CAR_SECONDS * 60).toInt()) {
            m.step(1f / 60f)
            shapes += frame(m)
        }
        // Every shape drawn during the pass is one of the fixed slat pieces: brighter light may show a piece the
        // dim room hid, but no piece moves, so the set of distinct shapes stays within the grid.
        val distinct = HashSet<List<Float>>()
        (shapes + before).forEach { f -> f.corners.forEach { distinct += it.toList() } }
        assertTrue("distinct slat shapes ${distinct.size}", distinct.size <= SLATS * 2 * 4)
        before.corners.forEach { assertTrue(it.toList() in distinct) }
    }

    @Test
    fun `the brighter band travels across the bars as the beam turns`() {
        val m = NoirMotion(AtmosTier.ENHANCED, sprites, 4)
        m.env.home = false
        m.passCar()
        fun brightestX(): Float {
            val f = frame(m)
            val k = f.alphas.indices.maxBy { f.alphas[it] }
            val c = f.corners[k]
            return c[4] + (c[0] + c[2]) * 0.5f
        }
        repeat(20) { m.step(1f / 60f) }
        val early = brightestX()
        repeat(110) { m.step(1f / 60f) }
        val late = brightestX()
        assertTrue("band moves from right to left: $early then $late", late < early - 60f)
    }

    @Test
    fun `a car comes now and then and each one is counted for its sound`() {
        val m = NoirMotion(AtmosTier.PERFORMANCE, sprites, 9)
        var passing = 0
        repeat(60 * 180) {
            m.step(1f / 60f)
            if (m.carPassing) passing++
        }
        val cars = m.carPasses
        assertTrue("cars in three minutes: $cars", cars in 4..14)
        assertTrue("each pass lasts its ${NoirMotion.CAR_SECONDS} s", passing in (cars - 1) * 150..cars * 160)
    }

    @Test
    fun `the room has no headlight between cars`() {
        val m = NoirMotion(AtmosTier.PERFORMANCE, sprites, 2)
        assertEquals(0f, m.beamAt(600f, 120f))
        m.passCar()
        repeat(78) { m.step(1f / 60f) }
        assertTrue(m.beamAt(600f, 120f) >= 0f)
    }

    @Test
    fun `noir is created for its theme and starts in the rain`() {
        val m = AtmosMotions.create(AtmosphereTheme.NOIR, AtmosTier.PERFORMANCE, sprites, 1, false)
        assertTrue(m is NoirMotion)
        assertEquals("rain", m!!.moodName)
        assertEquals(listOf("rain", "lightRain", "lateNight"), m.moodNames)
    }
}
