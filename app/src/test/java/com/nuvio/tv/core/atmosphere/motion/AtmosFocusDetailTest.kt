package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AtmosFocusDetailTest {
    private val assets = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "assets")

    private fun sprites(theme: AtmosphereTheme) =
        AtmosManifest.parse(File(assets, AtmosMotions.assetFolder(theme) + "/manifest.json").readText())

    private class Seen : AtmosSink {
        val names = ArrayList<AtmosSprite>()
        var bad = 0
        var top = Float.MAX_VALUE
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE

        override fun additive(on: Boolean) {}

        override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) {
            names += sprite
            if (!alpha.isFinite() || alpha < -1e-4f || alpha > 1.0001f || !x.isFinite() || !y.isFinite() || w < 0f || h < 0f) bad++
            top = minOf(top, y)
            left = minOf(left, x)
            right = maxOf(right, x)
        }

        override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
            names += sprite
        }
    }

    private fun motion(theme: AtmosphereTheme, tier: AtmosTier = AtmosTier.PERFORMANCE): AtmosMotion =
        AtmosMotions.create(theme, tier, sprites(theme), 11, false)!!

    private fun focus(motion: AtmosMotion, width: Float = 157f, height: Float = 236f) {
        val env = motion.env
        env.home = true
        env.master = 1f
        env.hasFocus = true
        env.focusSerial++
        env.focusX = 0f
        env.focusY = 0f
        env.focusW = width
        env.focusH = height
    }

    private fun drawn(motion: AtmosMotion): Seen = Seen().also { motion.drawFocus(it) }

    @Test
    fun `nothing is drawn on a card without the focus, off Home or while faded out`() {
        for (theme in AtmosphereTheme.entries) {
            val m = motion(theme)
            repeat(120) { m.step(1f / 60f) }
            assertEquals("$theme", 0, drawn(m).names.size)
            assertEquals("$theme", theme in setOf(AtmosphereTheme.CHRISTMAS, AtmosphereTheme.STORM, AtmosphereTheme.NEON, AtmosphereTheme.BIOLUMINESCENT), m.hasFocusDetail)
            assertEquals("$theme", AtmosMotions.hasFocusDetail(theme), m.hasFocusDetail)
            focus(m)
            repeat(120) { m.step(1f / 60f) }
            m.env.master = 0f
            assertEquals("$theme", 0, drawn(m).names.size)
            m.env.master = 1f
            m.env.home = false
            assertEquals("$theme", 0, drawn(m).names.size)
        }
    }

    @Test
    fun `every theme's card detail draws sound numbers on small and large cards`() {
        for (theme in AtmosphereTheme.entries) {
            for (tier in AtmosTier.entries) {
                for (width in floatArrayOf(20f, 157f, 420f)) {
                    val m = motion(theme, tier)
                    focus(m, width)
                    repeat(60 * 50) {
                        m.step(1f / 60f)
                        assertEquals("$theme $width", 0, drawn(m).bad)
                    }
                }
            }
        }
    }

    @Test
    fun `snow settles on the focused card, spans it and starts again on the next card`() {
        val christmas = sprites(AtmosphereTheme.CHRISTMAS)
        val m: AtmosMotion = ChristmasMotion(AtmosTier.PERFORMANCE, christmas, 11)
        focus(m)
        m.step(1f / 60f)
        assertTrue(christmas["capLeft"] !in drawn(m).names)
        repeat(60 * 45) { m.step(1f / 60f) }
        val full = drawn(m)
        assertTrue(christmas["capLeft"] in full.names)
        assertTrue(christmas["capRight"] in full.names)
        assertTrue(full.names.count { it === christmas["capMid0"] || it === christmas["capMid1"] } >= 2)
        assertTrue(full.left >= 0f && full.right <= 157f)
        focus(m)
        m.step(1f / 60f)
        assertTrue(christmas["capLeft"] !in drawn(m).names)
    }

    @Test
    fun `the storm splashes land along the card's top edge`() {
        val m = motion(AtmosphereTheme.STORM)
        focus(m)
        var seen = 0
        repeat(60 * 20) {
            m.step(1f / 60f)
            val sink = drawn(m)
            seen += sink.names.size
            if (sink.names.isNotEmpty()) assertTrue(sink.left >= 0f && sink.right <= 157f)
        }
        assertTrue(seen > 0)
    }

    @Test
    fun `the neon tube runs round the focused card`() {
        val m = motion(AtmosphereTheme.NEON)
        focus(m)
        repeat(60) { m.step(1f / 60f) }
        assertEquals(16, drawn(m).names.size)
    }
}
