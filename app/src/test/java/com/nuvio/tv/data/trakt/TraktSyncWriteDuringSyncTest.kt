package com.nuvio.tv.data.trakt

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.repository.TraktAuthService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktSyncWriteDuringSyncTest {

    private class Storage(initial: String) : TraktSyncStorage {
        val payloads = mutableMapOf(1 to initial)
        override suspend fun load(profileId: Int): String? = payloads[profileId]
        override suspend fun save(profileId: Int, payload: String) {
            payloads[profileId] = payload
        }
        override suspend fun remove(profileId: Int) {
            payloads.remove(profileId)
        }
    }

    private class SlowRemote : TraktSyncRemote {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        override suspend fun fetchActivities() =
            TraktSyncActivities(all = "2026-12-10T09:00:00.000Z", episodesWatchedAt = "2026-12-10T09:00:00.000Z")
        override suspend fun fetchWatchedMovies() = emptyList<TraktSyncMovie>()
        override suspend fun fetchWatchedShows(): List<TraktSyncShow> {
            started.complete(Unit)
            release.await()
            return listOf(sugar)
        }
        override suspend fun fetchPlayback() = emptyList<TraktSyncPlayback>()
        override suspend fun fetchDroppedShows() = emptyList<TraktSyncMedia>()
        override suspend fun fetchRatings() = emptyList<TraktSyncRating>()
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    @Test
    fun `a write during a running sync shows at once and stays after it`() = runBlocking {
        val storage = Storage(
            json.encodeToString(
                TraktSyncSnapshot(
                    schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
                    isInitialized = true,
                    activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z", episodesWatchedAt = "2026-12-09T09:00:00.000Z"),
                    watchedShows = listOf(sugar),
                    ratings = emptyList()
                )
            )
        )
        val remote = SlowRemote()
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        val auth = mockk<TraktAuthService> {
            coEvery { getCurrentAuthState() } returns TraktAuthState(accessToken = "token", refreshToken = "refresh")
        }
        val repository = TraktSyncRepository(TraktSyncEngine(remote), storage, auth, profiles)
        repository.ensureLoaded()

        val sync = launch(Dispatchers.Default) { repository.refresh(TrackingRefreshIntent.USER_INITIATED) }
        withTimeout(2_000L) { remote.started.await() }

        withTimeout(1_000L) {
            repository.commit(
                TraktMutationReceipt.HistoryAdded(
                    shows = listOf(TraktReceiptShow(sugar.media, listOf(2 to 1))),
                    watchedAtMs = ms("2026-12-10T10:00:00Z")
                )
            )
        }
        assertTrue(2 to 1 in repository.projection.value.watchedShowEpisodes.getValue("tt16418808"))

        remote.release.complete(Unit)
        sync.join()

        assertEquals(setOf(1 to 7, 1 to 8, 2 to 1), repository.projection.value.watchedShowEpisodes["tt16418808"])
        val stored = json.decodeFromString<TraktSyncSnapshot>(storage.payloads.getValue(1))
        assertEquals(3, stored.watchedShows.single().episodes.size)
    }
}
