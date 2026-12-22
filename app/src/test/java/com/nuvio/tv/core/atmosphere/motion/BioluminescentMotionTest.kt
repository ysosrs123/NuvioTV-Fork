package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BioluminescentMotionTest {
    private val assets = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets")
    private val sprites = AtmosManifest.parse(File(assets, "atmosphere/bioluminescent/manifest.json").readText())

    private fun motion(): BioluminescentMotion = BioluminescentMotion(AtmosTier.PERFORMANCE, sprites, 3).also {
        it.env.hasFocus = true
        it.env.focusW = 157f
        it.env.focusH = 88f
    }

    @Test
    fun `the first focus only lands and each next card sends one ring`() {
        val m = motion()
        m.step(1f / 60f)
        assertEquals(0, m.ripples)
        repeat(30) { m.step(1f / 60f) }
        assertEquals(0, m.ripples)
        m.env.focusSerial++
        m.step(1f / 60f)
        assertEquals(1, m.ripples)
        m.env.focusSerial++
        m.step(1f / 60f)
        assertEquals(2, m.ripples)
    }

    @Test
    fun `the ring travels outward and fades away`() {
        val m = motion()
        m.ripple()
        repeat(30) { m.step(1f / 60f) }
        val near = m.lightAt(640f + 0.5f * BioluminescentMotion.RIPPLE_SPEED, 262f)
        val far = m.lightAt(640f + 2.5f * BioluminescentMotion.RIPPLE_SPEED, 262f)
        assertTrue("light on the ring $near, far ahead of it $far", near > 0.5f && far < 0.05f)
        repeat((BioluminescentMotion.RIPPLE_SECONDS * 60).toInt()) { m.step(1f / 60f) }
        assertEquals(0f, m.lightAt(640f + 1.5f * BioluminescentMotion.RIPPLE_SPEED, 262f))
    }

    private fun focusOn(m: BioluminescentMotion, x: Float, y: Float, w: Float = 100f, h: Float = 150f) {
        m.env.placeKnown = true
        m.env.placeX = x
        m.env.placeY = y
        m.env.placeW = w
        m.env.placeH = h
        m.env.focusSerial++
        m.step(1f / 60f)
    }

    @Test
    fun `the ring starts from the card that just took the focus`() {
        val m = motion()
        m.step(1f / 60f)
        for (left in listOf(40f, 420f, 780f)) {
            focusOn(m, left, 300f)
            repeat(10) { m.step(1f / 60f) }
            val y = 278f
            val r = (11f / 60f) * BioluminescentMotion.RIPPLE_SPEED
            assertTrue("ring around ${left + 50f}", m.lightAt(left + 50f + r, y) > 0.5f && m.lightAt(left + 50f - r, y) > 0.5f)
            repeat((BioluminescentMotion.RIPPLE_SECONDS * 60).toInt()) { m.step(1f / 60f) }
        }
        assertEquals(3, m.ripples)
    }

    @Test
    fun `the ring rises from the card's top, held up to where the picture ends`() {
        val m = motion()
        m.step(1f / 60f)
        focusOn(m, 400f, 200f)
        val r = (1f / 60f) * BioluminescentMotion.RIPPLE_SPEED
        assertTrue(m.lightAt(450f, 200f - r) > 0.5f)
        repeat((BioluminescentMotion.RIPPLE_SECONDS * 60).toInt()) { m.step(1f / 60f) }
        focusOn(m, 400f, 420f)
        assertTrue(m.lightAt(450f, 278f - r) > 0.5f)
        assertTrue(m.lightAt(450f, 420f - r) < 0.05f)
    }

    @Test
    fun `the newest ring keeps to a card still sliding into place, then stays put`() {
        val m = motion()
        m.step(1f / 60f)
        focusOn(m, 300f, 300f)
        m.env.placeX = 500f
        repeat(6) { m.step(1f / 60f) }
        val r = (7f / 60f) * BioluminescentMotion.RIPPLE_SPEED
        assertTrue(m.lightAt(550f + r, 278f) > 0.5f)
        repeat(30) { m.step(1f / 60f) }
        m.env.placeX = 100f
        repeat(6) { m.step(1f / 60f) }
        val r2 = (43f / 60f) * BioluminescentMotion.RIPPLE_SPEED
        assertTrue(m.lightAt(550f + r2, 278f) > 0.5f)
        assertTrue(m.lightAt(150f - r2, 278f) < 0.05f)
    }

    @Test
    fun `until the card is measured the ring starts mid-screen, and Who's watching starts it low in the middle`() {
        val m = motion()
        m.ripple()
        assertTrue(m.lightAt(640f, 262f) > 0.5f)
        m.env.home = false
        m.env.placeKnown = true
        m.env.placeX = 100f
        m.env.placeW = 100f
        m.ripple()
        assertTrue(m.lightAt(STAGE_W / 2f, STAGE_H - 60f) > 0.5f)
    }

    @Test
    fun `quick moves count every ring and nothing is drawn on the card`() {
        val m = motion()
        repeat(10) { m.ripple(); m.step(0.05f) }
        assertEquals(10, m.ripples)
        var quads = 0
        val sink = object : AtmosSink {
            override fun additive(on: Boolean) {}
            override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) { quads++ }
            override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) { quads++ }
        }
        m.drawFocus(sink)
        assertEquals(0, quads)
        assertFalse(m.drawsOnCard)
        assertTrue(m.followsCard)
    }

    @Test
    fun `bioluminescent is created for its theme and follows the focused card`() {
        val m = AtmosMotions.create(AtmosphereTheme.BIOLUMINESCENT, AtmosTier.PERFORMANCE, sprites, 1, false)
        assertTrue(m is BioluminescentMotion)
        assertEquals("calm", m!!.moodName)
        assertTrue(AtmosMotions.hasFocusDetail(AtmosphereTheme.BIOLUMINESCENT))
    }
}
