package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PausedMemoryPlanTest {

    private val minute = 60_000L

    // A long pause on a 2 GB box out of swap: 14 min 35 s.
    private val longPauseMs = 14 * minute + 35_000L
    private val pausedAt = 1_000_000L

    private fun pausedUnderPressure() = PausedMemoryPlan().apply {
        onPaused(pausedAt)
        onBoxPressure()
    }

    @Test
    fun `a long pause past a two minute live window drops the buffer`() {
        val plan = pausedUnderPressure()
        assertTrue(plan.wantsLiveDrop(pausedAt + longPauseMs, live = true, dynamic = true) { 2 * minute })
    }

    @Test
    fun `no box pressure in this pause, nothing is dropped`() {
        val plan = PausedMemoryPlan().apply { onPaused(pausedAt) }
        assertFalse(plan.wantsLiveDrop(pausedAt + longPauseMs, live = true, dynamic = true) { 2 * minute })
    }

    @Test
    fun `pressure while playing does not count for the pause that follows`() {
        val plan = PausedMemoryPlan()
        plan.onBoxPressure()
        plan.onPaused(pausedAt)
        assertFalse(plan.wantsLiveDrop(pausedAt + longPauseMs, live = true, dynamic = true) { 2 * minute })
    }

    @Test
    fun `a pause shorter than the window and the live point slack keeps the buffer`() {
        val plan = pausedUnderPressure()
        val window = 2 * minute
        assertFalse(plan.wantsLiveDrop(pausedAt + window + PausedMemoryPlan.LIVE_EDGE_SLACK_MS - 1, true, true) { window })
        assertTrue(plan.wantsLiveDrop(pausedAt + window + PausedMemoryPlan.LIVE_EDGE_SLACK_MS, true, true) { window })
    }

    @Test
    fun `a timeshift window is never dropped, however long the pause`() {
        assertFalse(PausedMemoryPlan.liveBufferStale(true, true, windowMs = 2 * 60 * minute, pausedMs = 3 * 60 * minute))
        assertFalse(PausedMemoryPlan.liveBufferStale(true, true, PausedMemoryPlan.TIMESHIFT_WINDOW_MS, pausedMs = 60 * minute))
        assertTrue(PausedMemoryPlan.liveBufferStale(true, true, PausedMemoryPlan.TIMESHIFT_WINDOW_MS - 1, pausedMs = 60 * minute))
    }

    @Test
    fun `an event playlist grows with the pause and is never dropped`() {
        val startWindow = 5 * minute
        for (paused in listOf(minute, 5 * minute, longPauseMs)) {
            assertFalse(PausedMemoryPlan.liveBufferStale(true, true, windowMs = startWindow + paused, pausedMs = paused))
        }
    }

    @Test
    fun `films, static playlists and unknown windows keep their buffer`() {
        val plan = pausedUnderPressure()
        val at = pausedAt + longPauseMs
        assertFalse(plan.wantsLiveDrop(at, live = false, dynamic = false) { 2 * minute })
        assertFalse(plan.wantsLiveDrop(at, live = true, dynamic = false) { 2 * minute })
        assertFalse(plan.wantsLiveDrop(at, live = true, dynamic = true) { null })
        assertFalse(PausedMemoryPlan.liveBufferStale(true, true, windowMs = 0L, pausedMs = longPauseMs))
    }

    @Test
    fun `the window is not read for a film`() {
        var reads = 0
        pausedUnderPressure().wantsLiveDrop(pausedAt + longPauseMs, live = false, dynamic = false) { reads++; 2 * minute }
        PausedMemoryPlan().apply { onPaused(pausedAt) }.wantsLiveDrop(pausedAt + longPauseMs, true, true) { reads++; 2 * minute }
        assertEquals(0, reads)
    }

    @Test
    fun `once a pause, and again after play`() {
        val plan = pausedUnderPressure()
        val at = pausedAt + longPauseMs
        assertTrue(plan.wantsLiveDrop(at, true, true) { 2 * minute })
        plan.markLiveDropped()
        assertFalse(plan.wantsLiveDrop(at + minute, true, true) { 2 * minute })
        plan.onPlaying()
        plan.onPaused(at + 2 * minute)
        plan.onBoxPressure()
        assertFalse(plan.wantsLiveDrop(at + 3 * minute, true, true) { 2 * minute })
        assertTrue(plan.wantsLiveDrop(at + 5 * minute, true, true) { 2 * minute })
    }

    @Test
    fun `caches and a GC go a minute into a pause under pressure, once`() {
        val plan = pausedUnderPressure()
        assertFalse(plan.wantsCacheDrop(pausedAt + PausedMemoryPlan.LONG_PAUSE_MS - 1))
        assertTrue(plan.wantsCacheDrop(pausedAt + PausedMemoryPlan.LONG_PAUSE_MS))
        plan.markCachesDropped()
        assertFalse(plan.wantsCacheDrop(pausedAt + longPauseMs))
    }

    @Test
    fun `caches stay without pressure in this pause, and go again in the next pause under pressure`() {
        val plan = PausedMemoryPlan().apply { onPaused(pausedAt) }
        assertFalse(plan.wantsCacheDrop(pausedAt + longPauseMs))
        plan.onBoxPressure()
        assertTrue(plan.wantsCacheDrop(pausedAt + longPauseMs))
        plan.markCachesDropped()
        plan.onPlaying()
        val next = pausedAt + longPauseMs + minute
        plan.onPaused(next)
        assertFalse(plan.wantsCacheDrop(next + 2 * minute))
        plan.onBoxPressure()
        assertTrue(plan.wantsCacheDrop(next + 2 * minute))
    }

    @Test
    fun `a loaded speech model goes a minute into a pause under pressure, and play asks for it back once`() {
        val plan = pausedUnderPressure()
        assertFalse(plan.wantsSpeechRelease(pausedAt + PausedMemoryPlan.LONG_PAUSE_MS - 1, modelLoaded = true))
        assertTrue(plan.wantsSpeechRelease(pausedAt + PausedMemoryPlan.LONG_PAUSE_MS, modelLoaded = true))
        plan.markSpeechReleased()
        assertFalse(plan.wantsSpeechRelease(pausedAt + longPauseMs, modelLoaded = true))
        assertTrue(plan.onPlaying())
        assertFalse(plan.onPlaying())
    }

    @Test
    fun `no model loaded, nothing to release and nothing to load on play`() {
        val plan = pausedUnderPressure()
        assertFalse(plan.wantsSpeechRelease(pausedAt + longPauseMs, modelLoaded = false))
        assertFalse(plan.onPlaying())
    }

    @Test
    fun `the speech model stays without pressure in this pause`() {
        val plan = PausedMemoryPlan().apply { onPaused(pausedAt) }
        assertFalse(plan.wantsSpeechRelease(pausedAt + longPauseMs, modelLoaded = true))
    }

    @Test
    fun `a seek bar, a thumbnail seek or a held scrub is not a plain pause`() {
        assertTrue(PausedMemoryPlan.plainPause(scrubHold = false, scrubGliding = false, seekOverlay = false, previewSeekPending = false))
        assertFalse(PausedMemoryPlan.plainPause(scrubHold = true, scrubGliding = false, seekOverlay = false, previewSeekPending = false))
        assertFalse(PausedMemoryPlan.plainPause(scrubHold = false, scrubGliding = true, seekOverlay = false, previewSeekPending = false))
        assertFalse(PausedMemoryPlan.plainPause(scrubHold = false, scrubGliding = false, seekOverlay = true, previewSeekPending = false))
        assertFalse(PausedMemoryPlan.plainPause(scrubHold = false, scrubGliding = false, seekOverlay = false, previewSeekPending = true))
    }

    @Test
    fun `a speech release that finishes after play then pause still gives the model back`() {
        val plan = pausedUnderPressure()
        val at = pausedAt + PausedMemoryPlan.LONG_PAUSE_MS
        assertTrue(plan.wantsSpeechRelease(at, modelLoaded = true))
        plan.markSpeechReleased()
        val pause = plan.currentPause()
        assertTrue(plan.stillThePause(pause))
        // Play, then pause again, both before the release has finished closing the model.
        plan.onPlaying()
        plan.onPaused(at + 1_000L)
        assertFalse(plan.stillThePause(pause))
        // Play arriving after the release finished: onPlaying asks for it back.
        val plan2 = pausedUnderPressure()
        plan2.markSpeechReleased()
        assertTrue(plan2.stillThePause(plan2.currentPause()))
        assertTrue(plan2.onPlaying())
    }

    @Test
    fun `the pause is counted from its start, not from the pressure`() {
        val plan = PausedMemoryPlan()
        plan.onPaused(pausedAt)
        plan.onPaused(pausedAt + 5 * minute)
        assertEquals(6 * minute, plan.pausedForMs(pausedAt + 6 * minute))
        plan.onPlaying()
        assertEquals(0L, plan.pausedForMs(pausedAt + 6 * minute))
    }
}
