package com.nuvio.tv.core.usenet

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsenetSearchTrackerTest {
    private var now = 1_000L
    private val tracker = UsenetSearchTracker { now }

    @Test fun `no search yet is not answered`() {
        assertFalse(tracker.answeredSince("movie:tt1", 0L))
    }

    @Test fun `answered once the search that started after the screen ends`() {
        val screenStart = now
        now += 100
        tracker.started("movie:tt1")
        assertFalse(tracker.answeredSince("movie:tt1", screenStart))
        now += 2_000
        tracker.ended("movie:tt1")
        assertTrue(tracker.answeredSince("movie:tt1", screenStart))
    }

    @Test fun `a search that ended before the screen opened does not count`() {
        tracker.started("movie:tt1")
        tracker.ended("movie:tt1")
        now += 60_000
        assertFalse(tracker.answeredSince("movie:tt1", now))
    }

    @Test fun `a prefetch join search keeps the title waiting until it ends`() {
        val screenStart = now
        tracker.started("movie:tt1")
        tracker.started("movie:tt1")
        now += 500
        tracker.ended("movie:tt1")
        assertFalse(tracker.answeredSince("movie:tt1", screenStart))
        now += 500
        tracker.ended("movie:tt1")
        assertTrue(tracker.answeredSince("movie:tt1", screenStart))
    }

    @Test fun `running while any search for the title is open`() {
        assertFalse(tracker.running("movie:tt1"))
        tracker.started("movie:tt1")
        tracker.started("movie:tt1")
        tracker.ended("movie:tt1")
        assertTrue(tracker.running("movie:tt1"))
        assertFalse(tracker.running("movie:tt2"))
        tracker.ended("movie:tt1")
        assertFalse(tracker.running("movie:tt1"))
    }

    @Test fun `titles are tracked apart and extra ends do not go below zero`() {
        tracker.started("movie:tt1")
        tracker.ended("movie:tt2")
        assertFalse(tracker.answeredSince("movie:tt2", 0L))
        tracker.ended("movie:tt1")
        tracker.ended("movie:tt1")
        tracker.started("movie:tt1")
        assertFalse(tracker.answeredSince("movie:tt1", 0L))
    }
}
