package com.nuvio.tv.data.local

import android.content.Context
import com.nuvio.tv.WindowsFileLockRetryRule
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.WatchedItemsSyncService
import com.nuvio.tv.core.tracking.TrackingProgressProviderRegistry
import com.nuvio.tv.domain.model.WatchedItem
import io.github.jan.supabase.postgrest.Postgrest
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files

class WatchedSnapshotReuseTest {
    @get:Rule val fileLockRetry = WindowsFileLockRetryRule()

    private fun item(id: String, timestamp: Long = 1) = WatchedItem(id, "movie", "fixture", watchedAt = timestamp)

    private class Fixture(val prefs: WatchedItemsPreferences, val service: WatchedItemsSyncService) {
        var userId: String? = "account-a"
        var pulls = 0
        var remote: Result<List<WatchedItem>> = Result.success(emptyList())
    }

    private fun actual(block: suspend (Fixture) -> Unit) = runBlocking {
        withTimeout(30_000) {
            val dir = Files.createTempDirectory("watched-snapshot-reuse-").toFile()
            val context = mockk<Context>()
            every { context.filesDir } returns dir
            every { context.applicationContext } returns context
            val factory = ProfileDataStoreFactory(context)
            try {
                val manager = mockk<ProfileManager>()
                every { manager.activeProfileId } returns MutableStateFlow(1)
                val prefs = WatchedItemsPreferences(factory, manager)
                val auth = mockk<AuthManager>(relaxed = true)
                coEvery { auth.refreshSessionIfJwtExpired(any()) } returns false
                val postgrest = mockk<Postgrest>()
                coEvery { postgrest.rpc(any(), any<JsonObject>()) } throws IllegalStateException("fixture cursor unavailable")
                val settings = mockk<TraktSettingsDataStore>()
                coEvery { settings.getWatchProgressSource(1) } returns WatchProgressSource.NUVIO_SYNC
                val service = spyk(
                    WatchedItemsSyncService(
                        auth, postgrest, prefs, TrackingProgressProviderRegistry(emptySet()), settings, manager,
                        mockk(relaxed = true), mockk(relaxed = true)
                    )
                )
                val fixture = Fixture(prefs, service)
                every { auth.currentUserId } answers { fixture.userId }
                coEvery { service.pullFromRemote(1) } coAnswers { fixture.pulls++; fixture.remote }
                block(fixture)
            } finally {
                factory.clearProfileScopedData()
                dir.deleteRecursively()
            }
        }
    }

    @Test fun `a source switch after this run's snapshot does not pull the whole list again`() = actual { f ->
        f.remote = Result.success(listOf(item("a"), item("b")))
        assertTrue(f.service.syncSnapshotFromRemote(1).isSuccess)
        assertEquals(1, f.pulls)
        val again = f.service.syncSnapshotFromRemoteUnlessCurrent(1).getOrThrow()
        assertEquals(1, f.pulls)
        assertFalse(again.usedSnapshot)
        assertEquals(listOf(item("a"), item("b")), f.prefs.getAllItems(1))
    }

    @Test fun `a list cleared since the snapshot is pulled again`() = actual { f ->
        f.remote = Result.success(listOf(item("a")))
        f.service.syncSnapshotFromRemote(1).getOrThrow()
        f.prefs.clearAllKeepingPendingProviderMarks(1)
        assertTrue(f.service.syncSnapshotFromRemoteUnlessCurrent(1).getOrThrow().usedSnapshot)
        assertEquals(2, f.pulls)
        assertEquals(listOf(item("a")), f.prefs.getAllItems(1))
    }

    @Test fun `after a sign-out or another account the list is pulled again`() = actual { f ->
        f.remote = Result.success(listOf(item("a")))
        f.service.syncSnapshotFromRemote(1).getOrThrow()
        f.userId = null
        assertTrue(f.service.syncSnapshotFromRemoteUnlessCurrent(1).getOrThrow().usedSnapshot)
        f.userId = "account-b"
        assertTrue(f.service.syncSnapshotFromRemoteUnlessCurrent(1).getOrThrow().usedSnapshot)
        assertEquals(3, f.pulls)
        f.service.syncSnapshotFromRemoteUnlessCurrent(1).getOrThrow()
        assertEquals(3, f.pulls)
    }

    @Test fun `without a snapshot in this run, or after a failed one, the list is pulled`() = actual { f ->
        f.remote = Result.failure(IllegalStateException("fixture offline"))
        assertTrue(f.service.syncSnapshotFromRemote(1).isFailure)
        f.remote = Result.success(listOf(item("a")))
        assertTrue(f.service.syncSnapshotFromRemoteUnlessCurrent(1).getOrThrow().usedSnapshot)
        assertEquals(2, f.pulls)
        f.service.syncSnapshotFromRemoteUnlessCurrent(1).getOrThrow()
        assertEquals(2, f.pulls)
    }

    @Test fun `an unchanged remote list keeps the stored list and a changed one replaces it`() = actual { f ->
        f.prefs.markAsWatched(item("a"), 1)
        f.prefs.markAsWatched(item("b"), 1)
        assertFalse(f.prefs.replaceWithRemoteItems(listOf(item("b"), item("a")), profileId = 1))
        assertEquals(setOf(item("a"), item("b")), f.prefs.getAllItems(1).toSet())
        assertFalse(f.prefs.replaceWithRemoteItems(listOf(item("a"), item("c", 2)), profileId = 1))
        assertEquals(setOf(item("a"), item("c", 2)), f.prefs.getAllItems(1).toSet())
    }
}
