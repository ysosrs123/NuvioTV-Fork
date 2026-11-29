package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefusalWatchTest {
    private val long = RefusalWatch.LONG_PAUSE_MS

    @Test
    fun a416ToARequestWithoutARangeIsTheServers() {
        val watch = RefusalWatch()
        assertFalse(watch.evidence(0L).rangeless416)
        watch.onAnswer(416, hadRange = false, nowMs = 10L)
        assertTrue(watch.evidence(20L).rangeless416)
    }

    @Test
    fun a416ToARangeArcAskedForStaysOpen() {
        val watch = RefusalWatch()
        watch.onAnswer(416, hadRange = true, nowMs = 10L)
        assertFalse(watch.evidence(20L).rangeless416)

        watch.onAnswer(416, hadRange = false, nowMs = 30L)
        assertFalse(watch.evidence(40L).rangeless416)
    }

    @Test
    fun aNewStartForgetsTheOldOne() {
        val watch = RefusalWatch()
        watch.onAnswer(416, hadRange = true, nowMs = 10L)
        watch.onAnswer(206, hadRange = true, nowMs = 20L)
        watch.onPlayWhenReady(false, 30L)
        watch.reset()
        watch.onAnswer(416, hadRange = false, nowMs = 40L)
        val evidence = watch.evidence(40L + long)
        assertTrue(evidence.rangeless416)
        assertFalse(evidence.quietLongPause)
    }

    @Test
    fun aLinkThatPlayedAndSatPausedForLongCounts() {
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 0L)
        watch.onPlayWhenReady(false, 1_000L)
        watch.onPlayWhenReady(true, 1_000L + long)
        assertTrue(watch.evidence(1_000L + long + 57_000L).quietLongPause)
    }

    @Test
    fun aShortPauseDoesNotCount() {
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 0L)
        watch.onPlayWhenReady(false, 1_000L)
        watch.onPlayWhenReady(true, 1_000L + long - 1L)
        assertFalse(watch.evidence(1_000L + long + 57_000L).quietLongPause)
    }

    @Test
    fun aLinkThatNeverAnsweredDoesNotCount() {
        val watch = RefusalWatch()
        watch.onPlayWhenReady(false, 1_000L)
        watch.onPlayWhenReady(true, 1_000L + 2 * long)
        assertFalse(watch.evidence(1_000L + 2 * long).quietLongPause)
    }

    @Test
    fun anAnswerAfterThePauseEndsIt() {
        val watch = RefusalWatch()
        watch.onAnswer(200, hadRange = false, nowMs = 0L)
        watch.onPlayWhenReady(false, 1_000L)
        watch.onPlayWhenReady(true, 1_000L + long)
        watch.onAnswer(206, hadRange = true, nowMs = 2_000L + long)
        assertFalse(watch.evidence(3_000L + long).quietLongPause)
    }

    @Test
    fun aRedirectOrARefusalAfterThePauseDoesNotEndIt() {
        val watch = RefusalWatch()
        watch.onAnswer(200, hadRange = false, nowMs = 0L)
        watch.onPlayWhenReady(false, 1_000L)
        watch.onPlayWhenReady(true, 1_000L + long)
        watch.onAnswer(302, hadRange = true, nowMs = 2_000L + long)
        watch.onAnswer(400, hadRange = true, nowMs = 2_100L + long)
        assertTrue(watch.evidence(3_000L + long).quietLongPause)
    }

    @Test
    fun anAnswerDuringThePauseStartsTheClockAgain() {
        val watch = RefusalWatch()
        watch.onAnswer(200, hadRange = false, nowMs = 0L)
        watch.onPlayWhenReady(false, 1_000L)
        watch.onAnswer(206, hadRange = true, nowMs = long)
        watch.onPlayWhenReady(true, 1_000L + long)
        assertFalse(watch.evidence(2_000L + long).quietLongPause)
    }

    @Test
    fun aRefusalWhileStillPausedCounts() {
        val watch = RefusalWatch()
        watch.onAnswer(200, hadRange = false, nowMs = 0L)
        watch.onPlayWhenReady(false, 1_000L)
        assertFalse(watch.evidence(1_000L + long - 1L).quietLongPause)
        assertTrue(watch.evidence(1_000L + long).quietLongPause)
    }

    @Test
    fun aShortPauseAfterTheLongOneKeepsIt() {
        val watch = RefusalWatch()
        watch.onAnswer(200, hadRange = false, nowMs = 0L)
        watch.onPlayWhenReady(false, 1_000L)
        watch.onPlayWhenReady(true, 1_000L + long)
        watch.onPlayWhenReady(false, 2_000L + long)
        watch.onPlayWhenReady(true, 3_000L + long)
        assertTrue(watch.evidence(4_000L + long).quietLongPause)
    }
}
