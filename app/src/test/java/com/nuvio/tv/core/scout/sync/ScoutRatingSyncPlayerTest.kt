package com.nuvio.tv.core.scout.sync

import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.data.local.ScoutStore
import com.nuvio.tv.data.simkl.SimklSyncRepository
import com.nuvio.tv.data.simkl.SimklSyncState
import com.nuvio.tv.domain.model.ScoutProfile
import com.nuvio.tv.domain.model.ScoutSettings
import com.nuvio.tv.profileManagerMock
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScoutRatingSyncPlayerTest {
    private var imports = 0

    private inline fun <reified T : TrackerRatingClient> client(id: TrackingProviderId): T = mockk<T> {
        every { providerId } returns id
        every { connected() } returns true
        coEvery { ratings() } coAnswers { imports++; emptyList() }
    }

    @Test
    fun `tracker ratings are read after the film, a rating given goes out during it`() = runTest {
        val store = mockk<ScoutStore>(relaxed = true) {
            every { profile } returns flowOf(ScoutProfile(settings = ScoutSettings(sendToTrackers = true, useTrackerRatings = true)))
            every { outboxSize(any()) } returns MutableStateFlow(1)
            coEvery { outbox(any()) } returns emptyMap()
            coEvery { lastPulled(any(), any()) } returns 0L
        }
        val simkl = mockk<SimklSyncRepository> { every { state } returns MutableStateFlow(SimklSyncState(hasLoaded = true)) }
        val sync = ScoutRatingSync(
            store, profileManagerMock(), simkl, client<TraktRatingClient>(TrackingProviderId.TRAKT),
            client<SimklRatingClient>(TrackingProviderId.SIMKL), client<MdbListRatingClient>(TrackingProviderId.MDBLIST),
            client<WeTrakrRatingClient>(TrackingProviderId.WETRAKR)
        )
        val handOff = PlayerSessionTracker.closeHandOff
        PlayerSessionTracker.closeHandOff = { it.run() }
        val film = PlayerSessionTracker.open()
        val dispatcher = StandardTestDispatcher(testScheduler)
        mockkStatic(Dispatchers::class)
        try {
            every { Dispatchers.IO } returns dispatcher
            backgroundScope.launch { sync.follow() }
            advanceTimeBy(5 * 60_000L)
            assertEquals(0, imports)
            coVerify(atLeast = 1) { store.outbox(1) }
            film.close()
            advanceTimeBy(60_000L)
            assertEquals(4, imports)
        } finally {
            film.close()
            PlayerSessionTracker.closeHandOff = handOff
            unmockkStatic(Dispatchers::class)
        }
    }
}
