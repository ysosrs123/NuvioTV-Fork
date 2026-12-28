package com.nuvio.tv.core.image

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureMemoryReleaseTest {
    private val mb = 1024L * 1024L

    @Test
    fun `only boxes sold as 2 GB or less let pictures go before playback`() {
        assertTrue(PictureMemoryRelease.releasesBeforePlayback(1_900L * mb))
        assertTrue(PictureMemoryRelease.releasesBeforePlayback(0L))
        assertFalse(PictureMemoryRelease.releasesBeforePlayback(2_900L * mb))
        assertFalse(PictureMemoryRelease.releasesBeforePlayback(3_800L * mb))
    }

    @Test
    fun `during a film boxes of 3 GB or less let Home's pictures go, bigger boxes only after a warning`() {
        assertTrue(PictureMemoryRelease.releasesDuringFilm(1_900L * mb, warned = false))
        assertTrue(PictureMemoryRelease.releasesDuringFilm(2_921L * mb, warned = false))
        assertTrue(PictureMemoryRelease.releasesDuringFilm(0L, warned = false))
        assertFalse(PictureMemoryRelease.releasesDuringFilm(3_800L * mb, warned = false))
        assertTrue(PictureMemoryRelease.releasesDuringFilm(3_800L * mb, warned = true))
    }

    @Test
    fun `one picture release covers a burst of warnings`() {
        assertTrue(PictureMemoryRelease.warningReleaseDue(10_000L, Long.MIN_VALUE / 2))
        assertFalse(PictureMemoryRelease.warningReleaseDue(14_999L, 10_000L))
        assertTrue(PictureMemoryRelease.warningReleaseDue(15_000L, 10_000L))
    }

    @Test
    fun `a forced collection only before playback, on the last warning, and during a film with little in swap`() {
        val noSwapRead: () -> Long? = { throw AssertionError("swap is read only during a film") }
        assertTrue(PictureMemoryRelease.forcesCollection(PictureMemoryRelease.Reason.BEFORE_PLAYBACK, noSwapRead))
        assertTrue(PictureMemoryRelease.forcesCollection(PictureMemoryRelease.Reason.BETWEEN_FILMS, noSwapRead))
        assertTrue(PictureMemoryRelease.forcesCollection(PictureMemoryRelease.Reason.ON_LOW_MEMORY, noSwapRead))
        assertTrue(PictureMemoryRelease.forcesCollection(PictureMemoryRelease.Reason.ADDRESS_SPACE, noSwapRead))
        assertFalse(PictureMemoryRelease.forcesCollection(PictureMemoryRelease.Reason.ON_WARNING, noSwapRead))
        val duringFilm = PictureMemoryRelease.Reason.DURING_FILM
        assertTrue(PictureMemoryRelease.forcesCollection(duringFilm) { 0L })
        assertTrue(PictureMemoryRelease.forcesCollection(duringFilm) { null })
        assertTrue(PictureMemoryRelease.forcesCollection(duringFilm) { PictureMemoryRelease.SWAPPED_SKIP_GC_KB })
        assertFalse(PictureMemoryRelease.forcesCollection(duringFilm) { PictureMemoryRelease.SWAPPED_SKIP_GC_KB + 1 })
        assertFalse(PictureMemoryRelease.forcesCollection(duringFilm) { 106_372L })
    }

    @Test
    fun `an empty cache still collects when far too many files are open`() {
        val before = PictureMemoryRelease.Reason.BEFORE_PLAYBACK
        assertTrue(PictureMemoryRelease.worthwhile(0L, manyOpenFiles = true, reason = before))
        assertFalse(PictureMemoryRelease.worthwhile(0L, manyOpenFiles = false, reason = before))
        assertTrue(PictureMemoryRelease.worthwhile(1L, manyOpenFiles = false, reason = before))
        assertTrue(PictureMemoryRelease.worthwhile(0L, manyOpenFiles = false, reason = PictureMemoryRelease.Reason.BETWEEN_FILMS))
        assertFalse(PictureMemoryRelease.worthwhile(0L, manyOpenFiles = true, reason = PictureMemoryRelease.Reason.DURING_FILM))
        assertFalse(PictureMemoryRelease.worthwhile(0L, manyOpenFiles = true, reason = PictureMemoryRelease.Reason.ON_WARNING))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `closing the player before the delay keeps Home's pictures`() {
        val scope = TestScope()
        var released = 0
        PictureMemoryRelease.scheduleDuringFilm(scope) { released++ }
        scope.testScheduler.advanceTimeBy(4_000L)
        PictureMemoryRelease.cancelDuringFilm()
        scope.advanceUntilIdle()
        assertEquals(0, released)
        PictureMemoryRelease.scheduleDuringFilm(scope) { released++ }
        scope.advanceUntilIdle()
        assertEquals(1, released)
    }

    @Test
    fun `the release line says whether the open files went down afterwards`() {
        assertEquals(
            "Picture release: before playback, cache 20 MB, 3 s later 310, 17 s ago",
            PictureMemoryRelease.releaseLine("before playback, cache 20 MB", 310, 17_400L)
        )
        assertEquals(
            "Picture release: during film, cache 0 MB, not counted again, 1 s ago",
            PictureMemoryRelease.releaseLine("during film, cache 0 MB", null, 1_000L)
        )
    }
}
