package com.nuvio.tv.data.trakt

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.repository.TraktAuthService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktSyncAccountTest {

    private class Storage : TraktSyncStorage {
        val payloads = mutableMapOf<Int, String>()
        var saves = 0
        override suspend fun load(profileId: Int): String? = payloads[profileId]
        override suspend fun save(profileId: Int, payload: String) {
            saves += 1
            payloads[profileId] = payload
        }
        override suspend fun remove(profileId: Int) {
            payloads.remove(profileId)
        }
    }

    private class Remote(var shows: List<TraktSyncShow>) : TraktSyncRemote {
        override suspend fun fetchActivities() = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z")
        override suspend fun fetchWatchedMovies() = emptyList<TraktSyncMovie>()
        override suspend fun fetchWatchedShows() = shows
        override suspend fun fetchPlayback() = emptyList<TraktSyncPlayback>()
        override suspend fun fetchDroppedShows() = emptyList<TraktSyncMedia>()
        override suspend fun fetchRatings() = emptyList<TraktSyncRating>()
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
    private val storage = Storage()
    private var account: String? = "first"
    private var fetchedAccount: String? = null

    private fun repository(remote: TraktSyncRemote): TraktSyncRepository {
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        val auth = mockk<TraktAuthService> {
            coEvery { getCurrentAuthState() } answers {
                TraktAuthState(accessToken = "token", refreshToken = "refresh", userSlug = account)
            }
            coEvery { fetchUserSettings() } answers {
                account = fetchedAccount
                fetchedAccount
            }
        }
        return TraktSyncRepository(TraktSyncEngine(remote), storage, auth, profiles)
    }

    private fun stored(account: String?) = json.encodeToString(
        TraktSyncSnapshot(
            schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
            isInitialized = true,
            activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z"),
            watchedShows = listOf(truthBeTold),
            ratings = emptyList(),
            lastCheckedAtEpochMs = System.currentTimeMillis(),
            account = account
        )
    )

    @Test
    fun `a saved snapshot of another Trakt account is not shown`() = runBlocking {
        storage.payloads[1] = stored("first")
        account = "second"

        val repository = repository(Remote(listOf(sugar)))
        repository.ensureLoaded()

        assertFalse(repository.state.value.snapshot.isInitialized)
        assertTrue(repository.projection.value.watchedShowEpisodes.isEmpty())
    }

    @Test
    fun `a new account in the same session starts from an empty snapshot`() = runBlocking {
        storage.payloads[1] = stored("first")
        val repository = repository(Remote(listOf(sugar)))
        repository.ensureLoaded()
        assertTrue(repository.projection.value.watchedShowEpisodes.containsKey("tt7821582"))

        account = "second"
        repository.refresh(TrackingRefreshIntent.USER_INITIATED)

        assertEquals(listOf(sugar), repository.state.value.snapshot.watchedShows)
        assertEquals("second", repository.state.value.snapshot.account)
        assertFalse(repository.projection.value.watchedShowEpisodes.containsKey("tt7821582"))
    }

    @Test
    fun `a check that finds nothing new does not rewrite the snapshot`() = runBlocking {
        storage.payloads[1] = stored("first")
        val repository = repository(Remote(listOf(sugar)))

        repository.refresh(TrackingRefreshIntent.USER_INITIATED)

        assertEquals(0, storage.saves)
        assertEquals(listOf(truthBeTold), repository.state.value.snapshot.watchedShows)
    }

    @Test
    fun `a saved snapshot without an account stamp is not shown once the account is known`() = runBlocking {
        storage.payloads[1] = stored(null)

        val repository = repository(Remote(listOf(sugar)))
        repository.ensureLoaded()

        assertFalse(repository.state.value.snapshot.isInitialized)
    }

    @Test
    fun `restored tokens without a user name ask Trakt for it before the snapshot is used`() = runBlocking {
        storage.payloads[1] = stored("first")
        account = null
        fetchedAccount = "second"
        val repository = repository(Remote(listOf(sugar)))
        repository.ensureLoaded()

        repository.refresh(TrackingRefreshIntent.USER_INITIATED)

        assertEquals("second", repository.state.value.snapshot.account)
        assertEquals(listOf(sugar), repository.state.value.snapshot.watchedShows)
    }
}
