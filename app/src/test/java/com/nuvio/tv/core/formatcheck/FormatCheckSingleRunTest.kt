package com.nuvio.tv.core.formatcheck

import com.nuvio.tv.data.repository.ArcLiveScreens
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatCheckSingleRunTest {

    @After
    fun tearDown() {
        FormatCheckSession.endRun()
        FormatCheckSession.setActive(false)
        FormatCheckSession.beginClip()
    }

    @Test
    fun `dropped frames are the worst single pass, not the sum of every loop`() {
        FormatCheckSession.setActive(true)
        FormatCheckSession.beginClip()
        FormatCheckSession.onDroppedFrames(3)
        repeat(6) {
            FormatCheckSession.onClipLooped()
            FormatCheckSession.onDroppedFrames(2)
            FormatCheckSession.onDroppedFrames(1)
        }
        assertEquals(3, FormatCheckSession.observation.value.droppedFrames)
        FormatCheckSession.onClipLooped()
        FormatCheckSession.onDroppedFrames(9)
        FormatCheckSession.onDroppedFrames(5)
        assertEquals(14, FormatCheckSession.observation.value.droppedFrames)
    }

    @Test
    fun `a new clip starts its drop count again`() {
        FormatCheckSession.setActive(true)
        FormatCheckSession.beginClip()
        FormatCheckSession.onDroppedFrames(20)
        FormatCheckSession.beginClip()
        FormatCheckSession.onDroppedFrames(1)
        assertEquals(1, FormatCheckSession.observation.value.droppedFrames)
    }

    @Test
    fun `the screen in front takes the run`() {
        assertTrue(FormatCheckSession.takeRun(hostInFront = true))
    }

    @Test
    fun `a second screen hearing the same start gets no run of its own`() {
        assertTrue(FormatCheckSession.takeRun(hostInFront = true))
        assertFalse(FormatCheckSession.takeRun(hostInFront = true))
    }

    @Test
    fun `a screen that is not in front never takes the run`() {
        assertFalse(FormatCheckSession.takeRun(hostInFront = false))
        assertTrue(FormatCheckSession.takeRun(hostInFront = true))
    }

    @Test
    fun `a new run can start once the last one ended`() {
        assertTrue(FormatCheckSession.takeRun(hostInFront = true))
        FormatCheckSession.endRun()
        assertTrue(FormatCheckSession.takeRun(hostInFront = true))
    }

    @Test
    fun `one screen alive writes no line`() {
        assertNull(ArcLiveScreens.describe(emptyList()))
        assertNull(ArcLiveScreens.describe(listOf("AppIconDefault" to "RESUMED")))
    }

    @Test
    fun `two screens alive are named with their state`() {
        assertEquals(
            "Screens alive: 2 (AppIconDefault CREATED, MainActivity RESUMED)",
            ArcLiveScreens.describe(listOf("AppIconDefault" to "CREATED", "MainActivity" to "RESUMED"))
        )
    }
}
