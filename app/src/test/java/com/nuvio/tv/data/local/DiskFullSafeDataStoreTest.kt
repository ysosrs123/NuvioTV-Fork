package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class DiskFullSafeDataStoreTest {
    private val gson = Gson()

    private class Store<T>(initial: T) : DataStore<T> {
        val state = MutableStateFlow(initial)
        var failure: IOException? = null
        override val data: Flow<T> get() = state
        override suspend fun updateData(transform: suspend (t: T) -> T): T {
            val next = transform(state.value)
            failure?.let { throw it }
            state.value = next
            return next
        }
    }

    private fun diskFull() = IOException(
        "write failed: ENOSPC (No space left on device)",
        RuntimeException("write failed: ENOSPC (No space left on device)")
    )

    @Test fun `a full disk stops the caller and keeps the stored value`() = runTest {
        val inner = Store("saved").apply { failure = diskFull() }
        var nextStepRan = false
        try {
            DiskFullSafeDataStore(inner, "test").updateData { "new" }
            nextStepRan = true
        } catch (error: StorageFullException) {
            assertTrue(error.cause is IOException)
        }
        assertFalse(nextStepRan)
        assertEquals("saved", inner.state.value)
    }

    @Test fun `a full disk in a bare launch ends that job without an uncaught error`() = runTest {
        val uncaught = mutableListOf<Throwable>()
        val scope = CoroutineScope(
            Job() + StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> uncaught += error }
        )
        val inner = Store("saved").apply { failure = diskFull() }
        var nextStepRan = false
        val job = scope.launch {
            DiskFullSafeDataStore(inner, "test").updateData { "new" }
            nextStepRan = true
        }
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(nextStepRan)
        assertTrue(uncaught.isEmpty())
        assertTrue(scope.coroutineContext[Job]!!.isActive)
    }

    @Test fun `a save that works is passed through`() = runTest {
        val inner = Store("saved")
        assertEquals("new", DiskFullSafeDataStore(inner, "test").updateData { "new" })
        assertEquals("new", inner.state.value)
    }

    @Test fun `other write errors still reach the caller`() = runTest {
        val other = IOException("write failed: EIO (I/O error)")
        try {
            DiskFullSafeDataStore(Store("saved").apply { failure = other }, "test").updateData { "new" }
            fail("expected the error")
        } catch (error: IOException) {
            assertSame(other, error)
        }
    }

    @Test fun `disk full is recognised through a wrapping error`() {
        assertTrue(diskFull().isDiskFull())
        assertTrue(RuntimeException("wrapper", diskFull()).isDiskFull())
        assertTrue(IOException("write failed: EDQUOT (Quota exceeded)").isDiskFull())
        assertFalse(IOException("write failed: EIO (I/O error)").isDiskFull())
    }

    @Test fun `a full disk during the watch progress migration leaves the old entries in place`() = runTest {
        val harness = harness(legacy())
        harness.archive.failure = diskFull()
        harness.recent.failure = diskFull()

        expectStorageFull { harness.preferences.getAllRawEntries() }

        assertEquals(250, keys(harness.metadata).size)
        assertNull(harness.metadata.state.value[watchProgressStorageVersionKey])

        harness.archive.failure = null
        harness.recent.failure = null
        assertEquals(250, harness.preferences.getAllRawEntries().size)
    }

    @Test fun `a full disk on the last step of the migration loses nothing`() = runTest {
        val harness = harness(legacy())
        harness.metadata.failure = diskFull()

        expectStorageFull { harness.preferences.getAllRawEntries() }

        assertEquals(250, keys(harness.metadata).size)
        harness.metadata.failure = null
        assertEquals(250, harness.preferences.getAllRawEntries().size)
    }

    @Test fun `a full disk while an entry moves to the archive keeps it in the recent store`() = runTest {
        val harness = harness(legacy())
        harness.preferences.getAllRawEntries()
        val before = keys(harness.recent) + keys(harness.archive)
        assertEquals(250, before.size)
        harness.archive.failure = diskFull()

        expectStorageFull { harness.preferences.saveProgress(progress("new", lastWatched = 10_000L)) }

        assertEquals(before, keys(harness.recent) + keys(harness.archive))
    }

    @Test fun `a full disk on the recent store after the archive write loses nothing`() = runTest {
        val harness = harness(legacy())
        harness.preferences.getAllRawEntries()
        val before = keys(harness.recent) + keys(harness.archive)
        harness.recent.failure = diskFull()

        expectStorageFull { harness.preferences.saveProgress(progress("new", lastWatched = 10_000L)) }

        assertTrue((keys(harness.recent) + keys(harness.archive)).containsAll(before))
    }

    private suspend fun expectStorageFull(block: suspend () -> Unit) {
        var finished = false
        try {
            block()
            finished = true
        } catch (error: CancellationException) {
            assertTrue(error is StorageFullException)
        }
        assertFalse("the save must not look successful", finished)
    }

    private class Harness(
        val preferences: WatchProgressPreferences,
        val metadata: Store<Preferences>,
        val recent: Store<Preferences>,
        val archive: Store<Preferences>
    )

    private fun harness(entries: Map<String, WatchProgress>): Harness {
        val metadata = Store<Preferences>(emptyPreferences().toMutablePreferences().apply {
            this[watchProgressEntriesKey] = gson.toJson(entries)
        }.toPreferences())
        val recent = Store<Preferences>(emptyPreferences())
        val archive = Store<Preferences>(emptyPreferences())
        val stores = mapOf<String, DataStore<Preferences>>(
            WATCH_PROGRESS_METADATA_FEATURE to DiskFullSafeDataStore(metadata, "metadata"),
            WATCH_PROGRESS_RECENT_FEATURE to DiskFullSafeDataStore(recent, "recent"),
            WATCH_PROGRESS_ARCHIVE_FEATURE to DiskFullSafeDataStore(archive, "archive")
        )
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(any(), any()) } answers { stores.getValue(secondArg<String>()) }
        val profileManager = mockk<ProfileManager>()
        every { profileManager.activeProfileId } returns MutableStateFlow(1)
        return Harness(WatchProgressPreferences(factory, profileManager), metadata, recent, archive)
    }

    private fun keys(store: Store<Preferences>): Set<String> =
        gson.fromJson(store.state.value[watchProgressEntriesKey] ?: "{}", JsonObject::class.java).keySet()

    private fun legacy(): Map<String, WatchProgress> =
        (0 until 250).associate { "item$it" to progress("item$it", lastWatched = it.toLong()) }

    private fun progress(contentId: String, lastWatched: Long) = WatchProgress(
        contentId = contentId,
        contentType = "movie",
        name = contentId,
        poster = null,
        backdrop = null,
        logo = null,
        videoId = contentId,
        season = null,
        episode = null,
        episodeTitle = null,
        position = 1_000L,
        duration = 10_000L,
        lastWatched = lastWatched
    )
}
