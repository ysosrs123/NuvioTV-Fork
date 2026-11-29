package com.nuvio.tv.core.atmosphere.motion

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesMaskTest {
    @After
    fun reset() = AtmosMath.profiles.clear()

    /** Who's watching on a 1080p screen as V2ProfileLanding lays it out, in stage units. */
    private fun layOut(count: Int): List<Float> {
        val gap = if (count >= 5) 20f else 32f
        val available = 960f - 128f - gap * (count - 1)
        val portrait = minOf(144f, 540f * .205f, available / count - 22f)
        val itemWidth = portrait + 22f
        val rowWidth = count * itemWidth + (count - 1) * gap
        val left = 480f - rowWidth / 2f
        val top = 212.8f
        val l = AtmosMath.profiles
        l.title.set(380f, 120.8f, 580f, 160.8f)
        l.avatars.set(left, top, left + rowWidth, top + portrait + 64f)
        l.buttons.set(330f, 404f, 630f, 452f)
        l.hint.set(300f, 497f, 660f, 516f)
        return List(count) { left + it * (itemWidth + gap) + itemWidth / 2f }
    }

    @Test
    fun `every avatar, the title, the buttons and the hint stay clear for one to six profiles`() {
        for (count in 1..6) {
            val centres = layOut(count)
            val avatarY = 212.8f + 55f
            centres.forEach { assertEquals("$count profiles, avatar at $it", 0f, AtmosMath.profilesMask(it, avatarY), 0f) }
            assertEquals("$count title", 0f, AtmosMath.profilesMask(480f, 140f), 0f)
            assertEquals("$count buttons", 0f, AtmosMath.profilesMask(480f, 428f), 0f)
            assertEquals("$count hint", 0f, AtmosMath.profilesMask(480f, 507f), 0f)
        }
    }

    @Test
    fun `the wall around the content keeps its full effects`() {
        for (count in 1..6) {
            layOut(count)
            listOf(20f to 20f, 940f to 20f, 20f to 520f, 940f to 520f).forEach { (x, y) ->
                assertEquals("$count profiles at $x,$y", 1f, AtmosMath.profilesMask(x, y), 0f)
            }
        }
        val centres = layOut(1)
        assertEquals(1f, AtmosMath.profilesMask(centres[0] - 200f, 300f), 0f)
    }

    @Test
    fun `the clear area fades out instead of stopping at an edge`() {
        layOut(3)
        val row = AtmosMath.profiles.avatars
        val y = (row.top + row.bottom) / 2f
        val near = AtmosMath.profilesMask(row.left - 20f, y)
        val far = AtmosMath.profilesMask(row.left - 45f, y)
        assertTrue(near > 0f && near < far && far < 1f)
    }

    @Test
    fun `before the screen is measured the fixed shape is used`() {
        assertEquals(0f, AtmosMath.profilesMask(480f, 350f), 0f)
        assertEquals(1f, AtmosMath.profilesMask(20f, 20f), 1e-6f)
    }

    @Test
    fun `a box measures distance from its edges`() {
        val box = AtmosBox()
        box.set(10f, 10f, 20f, 20f)
        assertTrue(box.on)
        assertEquals(0f, box.distance(15f, 15f), 0f)
        assertEquals(5f, box.distance(25f, 15f), 1e-6f)
        assertEquals(5f, box.distance(23f, 24f), 1e-6f)
        box.set(10f, 10f, 10f, 20f)
        assertTrue(!box.on)
    }
}
