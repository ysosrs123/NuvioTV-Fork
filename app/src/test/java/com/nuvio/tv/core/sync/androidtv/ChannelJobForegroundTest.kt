package com.nuvio.tv.core.sync.androidtv

import com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.profileManagerMock
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.verify
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChannelJobForegroundTest {
    private val holdFirst = AtomicBoolean(false)
    private val firstHeld = CountDownLatch(1)
    private val letFirstGo = CountDownLatch(1)

    private val manager = mockk<AndroidTvChannelManager>(relaxed = true) {
        every { isSupported() } answers {
            if (holdFirst.compareAndSet(true, false)) {
                firstHeld.countDown()
                letFirstGo.await(WAIT_MS, TimeUnit.MILLISECONDS)
            }
            true
        }
    }

    private val service = AndroidTvChannelSyncService(
        mockk(relaxed = true),
        manager,
        mockk<ContinueWatchingEnrichmentCache>(relaxed = true) {
            every { snapshotVersion } returns MutableStateFlow(0)
        },
        mockk<LayoutPreferenceDataStore>(relaxed = true) {
            every { useEpisodeThumbnailsInCw } returns flowOf(false)
        },
        mockk<TraktSettingsDataStore>(relaxed = true) {
            every { continueWatchingDaysCap } returns flowOf(1)
            every { dismissedNextUpKeys } returns flowOf(emptySet())
        },
        mockk(relaxed = true),
        mockk(relaxed = true),
        profileManagerMock(MutableStateFlow(1), MutableStateFlow(false)),
        mockk(relaxed = true)
    )

    @Before
    fun setUp() {
        mockkObject(TvChannelRefreshJobService.Companion)
        every { TvChannelRefreshJobService.schedulePeriodic(any()) } just runs
        every { TvChannelRefreshJobService.cancelWhileInFront(any()) } just runs
    }

    @After
    fun tearDown() {
        letFirstGo.countDown()
        unmockkObject(TvChannelRefreshJobService.Companion)
    }

    private fun holdTheFirst(call: () -> Unit) {
        holdFirst.set(true)
        call()
        assertTrue(firstHeld.await(WAIT_MS, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `a start in the background schedules the job`() {
        service.start()
        verify(timeout = WAIT_MS, exactly = 1) { TvChannelRefreshJobService.schedulePeriodic(any()) }
        verify(exactly = 0) { TvChannelRefreshJobService.cancelWhileInFront(any()) }
    }

    @Test
    fun `a start that lands after Arc came to the front schedules nothing`() {
        holdTheFirst { service.start() }
        service.onForegroundChanged(true)
        verify(timeout = WAIT_MS, exactly = 1) { TvChannelRefreshJobService.cancelWhileInFront(any()) }
        letFirstGo.countDown()
        verify(timeout = WAIT_MS, exactly = 2) { TvChannelRefreshJobService.cancelWhileInFront(any()) }
        verify(exactly = 0) { TvChannelRefreshJobService.schedulePeriodic(any()) }
    }

    @Test
    fun `a quick look in and out leaves the job scheduled`() {
        holdTheFirst { service.onForegroundChanged(true) }
        service.onForegroundChanged(false)
        verify(timeout = WAIT_MS, exactly = 1) { TvChannelRefreshJobService.schedulePeriodic(any()) }
        letFirstGo.countDown()
        verify(timeout = WAIT_MS, exactly = 2) { TvChannelRefreshJobService.schedulePeriodic(any()) }
        verify(exactly = 0) { TvChannelRefreshJobService.cancelWhileInFront(any()) }
    }

    @Test
    fun `a quick step out and back leaves the job cancelled`() {
        service.onForegroundChanged(true)
        verify(timeout = WAIT_MS, exactly = 1) { TvChannelRefreshJobService.cancelWhileInFront(any()) }
        holdTheFirst { service.onForegroundChanged(false) }
        service.onForegroundChanged(true)
        verify(timeout = WAIT_MS, exactly = 2) { TvChannelRefreshJobService.cancelWhileInFront(any()) }
        letFirstGo.countDown()
        verify(timeout = WAIT_MS, exactly = 3) { TvChannelRefreshJobService.cancelWhileInFront(any()) }
        verify(exactly = 0) { TvChannelRefreshJobService.schedulePeriodic(any()) }
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
