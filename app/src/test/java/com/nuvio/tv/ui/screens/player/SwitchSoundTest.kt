package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchSoundTest {
    private val formats = setOf(5, 6, 14)
    private fun watch(steady: Int = SwitchSound.NEEDED, before: Set<Int> = formats) = SwitchSound(before, steady)

    @Test
    fun `the sound opens once the mode is reported and the link has stayed up`() {
        val watch = watch()
        assertFalse(watch.sample(0L, 1, formats, modeReported = false))
        assertFalse(watch.sample(600L, 1, formats, modeReported = true))
        assertFalse(watch.sample(700L, 1, formats, modeReported = true))
        assertTrue(watch.sample(800L, 1, formats, modeReported = true))
    }

    @Test
    fun `an output that has not proven itself waits, and counts the switch`() {
        val watch = watch(steady = 1)
        for (now in 0L..2_000L step 100L) assertFalse(watch.sample(now, 1, formats, modeReported = true))
        assertEquals(2, watch.steadyAfter(watchedWhole = true))
    }

    @Test
    fun `a drop at any time keeps the sound off for this switch and starts the count again`() {
        val unplugged = watch()
        unplugged.sample(400L, 0, emptySet(), modeReported = false)
        for (now in 1_000L..3_000L step 100L) assertFalse(unplugged.sample(now, 1, formats, modeReported = true))
        assertTrue(unplugged.dropped)
        assertEquals(0, unplugged.steadyAfter(watchedWhole = true))
        val formatsGone = watch()
        formatsGone.sample(400L, 1, emptySet(), modeReported = false)
        assertEquals(0, formatsGone.steadyAfter(watchedWhole = false))
    }

    @Test
    fun `a late drop, after the sound was opened, is still seen`() {
        val watch = watch()
        for (now in 0L..1_000L step 100L) watch.sample(now, 1, formats, modeReported = true)
        watch.sample(1_900L, 0, emptySet(), modeReported = true)
        assertTrue(watch.dropped)
    }

    @Test
    fun `a box that never reports its HDMI link waits`() {
        val watch = watch()
        for (now in 0L..2_000L step 100L) assertFalse(watch.sample(now, null, formats, modeReported = true))
    }

    @Test
    fun `formats that are only partly back do not count`() {
        val watch = watch()
        for (now in 0L..2_000L step 100L) assertFalse(watch.sample(now, 1, setOf(5), modeReported = true))
        assertFalse(watch.dropped)
    }

    @Test
    fun `a TV without Dolby or DTS has nothing to lose, the link alone decides`() {
        val watch = watch(before = emptySet())
        watch.sample(0L, 1, emptySet(), modeReported = true)
        assertTrue(watch.sample(200L, 1, emptySet(), modeReported = true))
    }

    @Test
    fun `a switch cut short by a corrected rate says nothing, and the count has an end`() {
        assertNull(watch(steady = 2).steadyAfter(watchedWhole = false))
        assertEquals(SwitchSound.NEEDED, watch().steadyAfter(watchedWhole = true))
    }
}
