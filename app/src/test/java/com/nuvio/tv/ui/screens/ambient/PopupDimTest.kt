package com.nuvio.tv.ui.screens.ambient

import android.os.SystemClock
import android.view.KeyEvent
import com.nuvio.tv.core.player.ScreensaverController
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PopupDimTest {
    private var now = 0L
    private lateinit var clock: ScreensaverController
    private lateinit var ambient: AmbientIdleController

    @Before
    fun setUp() {
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } answers { now }
        clock = ScreensaverController(mockk(relaxed = true))
        ambient = AmbientIdleController(clock, flowOf(80))
    }

    @After
    fun tearDown() = unmockkStatic(SystemClock::class)

    private fun idle() {
        now += TIMEOUT
        clock.maybeEngage(TIMEOUT)
    }

    @Test
    fun `a pop-up that passes its keys on is dimmed, any other window still holds the dim off`() {
        clock.setWindowFocused(false)
        idle()
        assertFalse(clock.overlayVisible.value)

        ambient.setPopupFocused("list", true)
        idle()
        assertTrue(clock.overlayVisible.value)
        assertEquals(0.2f, runBlocking { ambient.popupAlpha.first() }, 0.001f)
    }

    @Test
    fun `a pop-up closing after another took over leaves that one counted`() {
        clock.setWindowFocused(false)
        ambient.setPopupFocused("first", true)
        ambient.setPopupFocused("second", true)
        ambient.setPopupFocused("first", false)
        idle()
        assertTrue(clock.overlayVisible.value)
    }

    @Test
    fun `the press that wakes the screen does not reach the pop-up, the next one does`() {
        clock.setWindowFocused(false)
        ambient.setPopupFocused("list", true)
        idle()
        assertTrue(ambient.takesPopupKey(KeyEvent.ACTION_DOWN, 0))
        assertFalse(clock.overlayVisible.value)
        assertTrue(ambient.takesPopupKey(KeyEvent.ACTION_DOWN, 1))
        assertTrue(ambient.takesPopupKey(KeyEvent.ACTION_UP, 0))
        assertFalse(ambient.takesPopupKey(KeyEvent.ACTION_DOWN, 0))
        assertFalse(ambient.takesPopupKey(KeyEvent.ACTION_UP, 0))
    }

    @Test
    fun `a lost key-up does not cost the next press`() {
        clock.setWindowFocused(false)
        ambient.setPopupFocused("list", true)
        idle()
        assertTrue(ambient.takesPopupKey(KeyEvent.ACTION_DOWN, 0))
        assertFalse(ambient.takesPopupKey(KeyEvent.ACTION_DOWN, 0))
    }

    private companion object {
        const val TIMEOUT = 120_000L
    }
}
