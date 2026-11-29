package com.nuvio.tv.data.wetrakr

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.nuvio.tv.data.local.StorageFullException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WeTrakrSnapshotStoreTest {
    private val folder: File = Files.createTempDirectory("wetrakr-store").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stores = mutableMapOf<Int, DataStore<Preferences>>()
    private val store = WeTrakrSnapshotStore(WeTrakrSnapshotFiles(folder), ::settings)

    private fun settings(profileId: Int): DataStore<Preferences> = stores.getOrPut(profileId) {
        PreferenceDataStoreFactory.create(scope = scope) {
            File(folder, WeTrakrSnapshotStore.storeName(profileId) + ".preferences_pb")
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
        folder.deleteRecursively()
    }

    private fun snapshot(revision: String, movies: Int = 3) = WeTrakrSnapshot(
        accountId = 42,
        watchedMovies = List(movies) { WeTrakrWatchedMovie(WeTrakrIds(wetrakr = it.toLong()), "2026-01-01T00:00:00Z") },
        pendingPlays = listOf(WeTrakrPendingPlay(WeTrakrType.MOVIE, WeTrakrIds(wetrakr = 7), atEpochMs = 1L)),
        isInitialized = true,
        storageRevision = revision
    )

    private var diskFull = false

    private inner class FullDiskStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
        override val data: Flow<Preferences> get() = delegate.data
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            if (diskFull) throw StorageFullException("wetrakr_sync", IOException("write failed: ENOSPC"))
            return delegate.updateData(transform)
        }
    }

    private val fullDiskStore = WeTrakrSnapshotStore(WeTrakrSnapshotFiles(folder), { FullDiskStore(settings(it)) })

    private fun historyFiles(profileId: Int = 1) = folder.list()!!
        .filter { it.startsWith(WeTrakrSnapshotStore.storeName(profileId) + ".") && it.endsWith(".history.json") }

    @Test
    fun `a history saved the old way moves to a file and reads the same`() = runBlocking {
        val earlier = snapshot("old")
        settings(1).edit {
            it[WeTrakrSnapshotStore.SNAPSHOT] = weTrakrSnapshotJson.encodeToString(WeTrakrSnapshot.serializer(), earlier)
        }
        assertEquals(earlier, store.load(1))
        val saved = settings(1).data.first()
        assertNull(saved[WeTrakrSnapshotStore.SNAPSHOT])
        assertEquals(1, historyFiles().size)
        assertTrue(historyFiles().single().contains(saved[WeTrakrSnapshotStore.SNAPSHOT_FILE]!!))
        assertEquals(earlier, store.load(1))
    }

    @Test
    fun `a save points the store at the new file and removes the one before`() = runBlocking {
        store.save(1, snapshot("a")) {}
        val first = settings(1).data.first()[WeTrakrSnapshotStore.SNAPSHOT_FILE]
        store.save(1, snapshot("b")) {}
        val second = settings(1).data.first()[WeTrakrSnapshotStore.SNAPSHOT_FILE]
        assertTrue(first != second)
        assertEquals(listOf("wetrakr_sync.$second.history.json"), historyFiles())
        assertEquals(snapshot("b"), store.load(1))
    }

    @Test
    fun `a save that fails at the pointer keeps the history before readable`() = runBlocking {
        store.save(1, snapshot("a")) {}
        var calls = 0
        try {
            store.save(1, snapshot("b")) { if (++calls == 2) throw WeTrakrAccountChangedException() }
            fail("the save should not go through")
        } catch (expected: WeTrakrAccountChangedException) {
        }
        assertEquals(snapshot("a"), store.load(1))
        assertEquals(2, historyFiles().size)
        store.save(1, snapshot("c")) {}
        assertEquals(1, historyFiles().size)
        assertEquals(snapshot("c"), store.load(1))
    }

    @Test
    fun `a pointer saved after its caller gave up still names a whole file`() = runBlocking {
        store.save(1, snapshot("a")) {}
        var calls = 0
        runCatching { store.save(1, snapshot("b")) { if (++calls == 2) throw WeTrakrAccountChangedException() } }
        val orphan = historyFiles().single { !it.contains(settings(1).data.first()[WeTrakrSnapshotStore.SNAPSHOT_FILE]!!) }
        val orphanId = orphan.removePrefix("wetrakr_sync.").removeSuffix(".history.json")
        settings(1).edit { it[WeTrakrSnapshotStore.SNAPSHOT_FILE] = orphanId }
        assertEquals(snapshot("b"), store.load(1))
    }

    @Test
    fun `a save that finds the disk full at the pointer leaves no extra file`() = runBlocking {
        fullDiskStore.save(1, snapshot("a")) {}
        diskFull = true
        try {
            fullDiskStore.save(1, snapshot("b", movies = 500)) {}
            fail("the save should not go through")
        } catch (expected: StorageFullException) {
        }
        diskFull = false
        assertEquals(1, historyFiles().size)
        assertEquals(snapshot("a"), fullDiskStore.load(1))
    }

    @Test
    fun `the one-time move on a full disk still gives back the history`() = runBlocking {
        val earlier = snapshot("old")
        settings(1).edit {
            it[WeTrakrSnapshotStore.SNAPSHOT] = weTrakrSnapshotJson.encodeToString(WeTrakrSnapshot.serializer(), earlier)
        }
        diskFull = true
        assertEquals(earlier, fullDiskStore.load(1))
        assertTrue(historyFiles().isEmpty())
        assertNotNull(settings(1).data.first()[WeTrakrSnapshotStore.SNAPSHOT])
        diskFull = false
        assertEquals(earlier, fullDiskStore.load(1))
        assertNull(settings(1).data.first()[WeTrakrSnapshotStore.SNAPSHOT])
        assertEquals(1, historyFiles().size)
    }

    @Test
    fun `a load never removes files`() = runBlocking {
        store.save(1, snapshot("a")) {}
        File(folder, "wetrakr_sync.other.history.json").writeText("{}")
        store.load(1)
        assertEquals(2, historyFiles().size)
    }

    @Test
    fun `a damaged file reads as no history, a missing one too`() = runBlocking {
        store.save(1, snapshot("a")) {}
        File(folder, historyFiles().single()).writeText("{\"accountId\":42,\"watchedMovies\":[{")
        assertNull(store.load(1))
        File(folder, historyFiles().single()).delete()
        assertNull(store.load(1))
    }

    @Test
    fun `removing clears the pointer, the old value and the files of that profile only`() = runBlocking {
        store.save(1, snapshot("a")) {}
        store.save(2, snapshot("p2")) {}
        store.remove(1) {}
        assertNull(store.load(1))
        assertTrue(historyFiles(1).isEmpty())
        assertNull(settings(1).data.first()[WeTrakrSnapshotStore.SNAPSHOT_FILE])
        assertEquals(snapshot("p2"), store.load(2))
        assertEquals(1, historyFiles(2).size)
    }

    @Test
    fun `a removed profile is not saved to`() = runBlocking {
        val guarded = WeTrakrSnapshotStore(WeTrakrSnapshotFiles(folder), ::settings) { it == 2 }
        try {
            guarded.save(2, snapshot("x")) {}
            fail("the save should not go through")
        } catch (expected: WeTrakrAccountChangedException) {
        }
        assertNull(guarded.load(2))
    }
}
