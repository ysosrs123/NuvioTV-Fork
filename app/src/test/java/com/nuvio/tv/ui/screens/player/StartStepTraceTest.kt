package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StartStepTraceTest {
    @Test fun stepsAreTimedFromTheClickAndAnUnfinishedStepShowsOpen() {
        val trace = StartStepTrace(t0Ms = 1_000L, clickMs = 1_000L, openedAtMs = 1_400L)
        trace.begin("format_probe", 1_400L)
        trace.end("format_probe", 1_750L)
        trace.begin("frame_rate_switch", 3_000L)
        trace.stall(5_000L, 5_812L)
        assertEquals(
            "START_STEPS: outcome=first_frame_rendered totalMs=23410 from=click " +
                "steps=[format_probe 400-750, frame_rate_switch 2000-open, screen_stall 4000-4812]",
            trace.line("first_frame_rendered", 24_410L)
        )
    }

    @Test fun endClosesTheNewestOpenStepOfThatNameOnly() {
        val trace = StartStepTrace(0L, null, 0L)
        trace.begin("saved_progress", 10L)
        trace.end("saved_progress", 20L)
        trace.begin("saved_progress", 30L)
        trace.end("saved_progress", 45L)
        trace.end("saved_progress", 99L)
        trace.end("never_begun", 50L)
        assertEquals(
            listOf(StartStepTrace.Entry("saved_progress", 10L, 20L), StartStepTrace.Entry("saved_progress", 30L, 45L)),
            trace.entries()
        )
        assertTrue(trace.line("x", 100L).contains("from=start"))
    }

    @Test fun theTimeWithoutAPictureIsReadWhileItLastsAndAfter() {
        val trace = StartStepTrace(t0Ms = 1_000L, clickMs = null, openedAtMs = 1_000L)
        assertEquals(null, trace.lengthOf(StartStepTrace.NO_PICTURE, 2_000L))
        trace.begin(StartStepTrace.NO_PICTURE, 4_000L)
        trace.begin("picture_release", 4_500L)
        trace.end("picture_release", 5_000L)
        assertEquals(5_700L, trace.lengthOf(StartStepTrace.NO_PICTURE, 9_700L))
        assertEquals(500L, trace.lengthOf("picture_release", 9_700L))
    }

    @Test fun theRingKeepsTheNewestFortyAndCountsTheRest() {
        val trace = StartStepTrace(0L, null, 0L)
        repeat(45) { trace.begin("s$it", it.toLong()) }
        val entries = trace.entries()
        assertEquals(StartStepTrace.CAPACITY, entries.size)
        assertEquals("s5", entries.first().name)
        assertEquals("s44", entries.last().name)
        assertEquals(5, trace.dropped)
        assertTrue(trace.line("x", 50L).endsWith("] dropped=5"))
    }

    @Test fun onlyASlowOrFailedStartIsWritten() {
        assertFalse(StartStepTrace.worthWriting(8_000L, failed = false))
        assertTrue(StartStepTrace.worthWriting(8_001L, failed = false))
        assertTrue(StartStepTrace.worthWriting(1_200L, failed = true))
    }

    @Test fun aRebuildInTheSameStartAddsToItAndALaterStartBeginsAfresh() {
        val first = StartStepTrace.next(null, clickMs = 1_000L, usedClickMs = null, nowMs = 1_500L)
        assertEquals(1_000L, first.t0Ms)
        assertSame(first, StartStepTrace.next(first, clickMs = 1_000L, usedClickMs = null, nowMs = 20_000L))
        val later = StartStepTrace.next(null, clickMs = 1_000L, usedClickMs = 1_000L, nowMs = 90_000L)
        assertEquals(90_000L, later.t0Ms)
        val stale = StartStepTrace.next(first, clickMs = 1_000L, usedClickMs = null, nowMs = 1_500L + StartStepTrace.KEEP_WITHIN_MS)
        assertNotSame(first, stale)
        val otherClick = StartStepTrace.next(first, clickMs = 30_000L, usedClickMs = null, nowMs = 31_000L)
        assertEquals(30_000L, otherClick.t0Ms)
        val opened = StartStepTrace(5_000L, null, 5_000L)
        assertSame(opened, StartStepTrace.next(opened, clickMs = 1_000L, usedClickMs = 1_000L, nowMs = 9_000L))
    }

    @Test fun lastStepIsTheOpenOneElseTheLastBegunAndNeverAStall() {
        val trace = StartStepTrace(t0Ms = 0L, clickMs = null, openedAtMs = 0L)
        assertEquals(null, trace.lastStep())
        trace.begin("format_probe", 100L)
        trace.begin("subtitles", 200L)
        trace.end("subtitles", 300L)
        trace.stall(400L, 1_400L)
        assertEquals("format_probe", trace.lastStep())
        trace.end("format_probe", 1_500L)
        assertEquals("subtitles", trace.lastStep())
    }
}
