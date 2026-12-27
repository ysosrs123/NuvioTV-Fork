package com.nuvio.tv.data.trakt

import com.nuvio.tv.core.player.PlayerSessionTracker
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class TraktForegroundRefreshTest {

    private val minute = 60_000L
    private val state = MutableStateFlow(TraktSyncState(snapshot = TraktSyncSnapshot(lastCheckedAtEpochMs = 0L)))
    private val playing = MutableStateFlow(false)
    private val checks = mutableListOf<Long>()
    private var failing = false

    private fun TestScope.start() {
        val repository = mockk<TraktSyncRepository> {
            every { state } returns this@TraktForegroundRefreshTest.state
            coEvery { refresh(any()) } answers {
                checks += testScheduler.currentTime
                if (!failing) this@TraktForegroundRefreshTest.state.value = TraktSyncState(snapshot = TraktSyncSnapshot(lastCheckedAtEpochMs = testScheduler.currentTime))
            }
        }
        val refresh = TraktForegroundRefresh(repository, playing) { testScheduler.currentTime }
        backgroundScope.launch { refresh.runWhileVisible() }
    }

    @Test
    fun `the next check is five minutes after the last one`() {
        assertEquals(5 * minute, traktForegroundCheckDelayMs(null, 10 * minute))
        assertEquals(4 * minute, traktForegroundCheckDelayMs(10 * minute, 11 * minute))
        assertEquals(0L, traktForegroundCheckDelayMs(0L, 30 * minute))
        assertEquals(5 * minute, traktForegroundCheckDelayMs(20 * minute, 10 * minute))
    }

    @Test
    fun `checks come every five minutes`() = runTest {
        start()
        advanceTimeBy(15 * minute + 1)
        runCurrent()

        assertEquals(listOf(5 * minute, 10 * minute, 15 * minute), checks)
    }

    @Test
    fun `a check made elsewhere moves the next tick instead of being doubled`() = runTest {
        start()
        advanceTimeBy(3 * minute)
        state.value = TraktSyncState(snapshot = TraktSyncSnapshot(lastCheckedAtEpochMs = 3 * minute))
        advanceTimeBy(5 * minute + 1)
        runCurrent()

        assertEquals(listOf(8 * minute), checks)
    }

    @Test
    fun `nothing is checked while something plays`() = runTest {
        playing.value = true
        start()
        advanceTimeBy(20 * minute)
        runCurrent()
        assertEquals(emptyList<Long>(), checks)

        playing.value = false
        runCurrent()
        assertEquals(listOf(20 * minute), checks)
    }

    @Test
    fun `nothing is checked while a paused film is open`() = runTest {
        val handOff = PlayerSessionTracker.closeHandOff
        PlayerSessionTracker.closeHandOff = { it.run() }
        val film = PlayerSessionTracker.open()
        try {
            start()
            advanceTimeBy(20 * minute)
            assertEquals(emptyList<Long>(), checks)
            film.close()
            advanceTimeBy(minute)
            assertEquals(1, checks.size)
        } finally {
            film.close()
            PlayerSessionTracker.closeHandOff = handOff
        }
    }

    @Test
    fun `checks that fail back off to five minutes and come back to normal after one works`() = runTest {
        failing = true
        start()
        advanceTimeBy(22 * minute + 1)
        runCurrent()
        assertEquals(listOf(5, 6, 8, 12, 17, 22).map { it * minute }, checks)

        failing = false
        advanceTimeBy(5 * minute)
        runCurrent()
        checks.clear()
        advanceTimeBy(10 * minute)
        runCurrent()
        assertEquals(2, checks.size)
        assertEquals(5 * minute, checks[1] - checks[0])
    }
}
