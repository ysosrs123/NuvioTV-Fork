package com.nuvio.tv.data.mdblist

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.nuvio.tv.data.local.StorageFullException
import com.nuvio.tv.data.local.isTrackerHistoryFile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MdbListSnapshotStoreTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val folder: File = Files.createTempDirectory("mdblist-store").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stores = mutableMapOf<Int, DataStore<Preferences>>()
    private val store = MdbListSnapshotStore(folder, ::settings)
    private var diskFull = false

    private fun settings(profileId: Int): DataStore<Preferences> = stores.getOrPut(profileId) {
        PreferenceDataStoreFactory.create(scope = scope) {
            File(folder, MdbListSnapshotStore.storeName(profileId) + ".preferences_pb")
        }
    }

    private inner class FullDiskStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
        override val data: Flow<Preferences> get() = delegate.data
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            if (diskFull) throw StorageFullException("mdblist_sync", IOException("write failed: ENOSPC"))
            return delegate.updateData(transform)
        }
    }

    private val fullDiskStore = MdbListSnapshotStore(folder, { FullDiskStore(settings(it)) })

    @After
    fun tearDown() {
        scope.cancel()
        folder.deleteRecursively()
    }

    private fun snapshot(revision: String, movies: Int = 3) = MdbListSyncSnapshot(
        accountId = 42,
        watched = List(movies) { mdbListTestMovie(it.toLong() + 1) },
        isInitialized = true,
        storageRevision = revision
    )

    private suspend fun MdbListSnapshotStore.readHistory(profileId: Int = 1) = load(profileId) { readMdbListSnapshot(json, it) }

    private suspend fun MdbListSnapshotStore.writeHistory(profileId: Int, snapshot: MdbListSyncSnapshot, checkScope: () -> Unit = {}) =
        save(profileId, checkScope) { writeMdbListSnapshot(json, snapshot, it) }

    private fun historyFiles(profileId: Int = 1) = folder.list()!!
        .filter { it.startsWith(MdbListSnapshotStore.storeName(profileId) + ".") && it.endsWith(".history.json") }

    @Test
    fun `a history saved the old way moves to a file, reads the same and keeps its playback`() = runBlocking {
        val earlier = snapshot("old")
        settings(1).edit {
            it[MdbListSnapshotStore.SNAPSHOT] = json.encodeToString(earlier)
            it[MdbListSnapshotStore.PLAYBACK] = "[]"
        }
        assertEquals(earlier, store.readHistory())
        val saved = settings(1).data.first()
        assertNull(saved[MdbListSnapshotStore.SNAPSHOT])
        assertEquals("[]", saved[MdbListSnapshotStore.PLAYBACK])
        assertTrue(historyFiles().single().contains(saved[MdbListSnapshotStore.SNAPSHOT_FILE]!!))
        assertEquals(earlier, store.readHistory())
    }

    @Test
    fun `a save keeps only a pointer in the settings store`() = runBlocking {
        settings(1).edit { it[MdbListSnapshotStore.PLAYBACK] = "[]" }
        store.writeHistory(1, snapshot("a", movies = 2_000))
        val saved = settings(1).data.first().asMap()
        assertEquals(setOf(MdbListSnapshotStore.SNAPSHOT_FILE), saved.keys)
        assertTrue(File(folder, "mdblist_sync.preferences_pb").length() < 1_000)
        assertTrue(File(folder, historyFiles().single()).length() > 100_000)
    }

    @Test
    fun `a save points the store at the new file and removes the one before`() = runBlocking {
        store.writeHistory(1, snapshot("a"))
        val first = settings(1).data.first()[MdbListSnapshotStore.SNAPSHOT_FILE]
        store.writeHistory(1, snapshot("b"))
        val second = settings(1).data.first()[MdbListSnapshotStore.SNAPSHOT_FILE]
        assertTrue(first != second)
        assertEquals(listOf("mdblist_sync.$second.history.json"), historyFiles())
        assertTrue(isTrackerHistoryFile(historyFiles().single()))
        assertEquals(snapshot("b"), store.readHistory())
    }

    @Test
    fun `a save that fails at the pointer keeps the history before readable`() = runBlocking {
        store.writeHistory(1, snapshot("a"))
        var calls = 0
        try {
            store.writeHistory(1, snapshot("b")) { if (++calls == 2) throw CancellationException("account changed") }
            fail("the save should not go through")
        } catch (expected: CancellationException) {
        }
        assertEquals(snapshot("a"), store.readHistory())
        store.writeHistory(1, snapshot("c"))
        assertEquals(1, historyFiles().size)
        assertEquals(snapshot("c"), store.readHistory())
    }

    @Test
    fun `a save that runs out of memory part way leaves the history before`() = runBlocking {
        store.writeHistory(1, snapshot("a"))
        try {
            store.save(1, {}) { output ->
                output.write("{\"accountId\":42,\"watched\":[".toByteArray())
                throw OutOfMemoryError("test")
            }
            fail("the save should not go through")
        } catch (expected: OutOfMemoryError) {
        }
        assertEquals(1, historyFiles().size)
        assertTrue(folder.list()!!.none { it.endsWith(".part") })
        assertEquals(snapshot("a"), store.readHistory())
    }

    @Test
    fun `a save that finds the disk full at the pointer leaves no extra file`() = runBlocking {
        fullDiskStore.writeHistory(1, snapshot("a"))
        diskFull = true
        try {
            fullDiskStore.writeHistory(1, snapshot("b", movies = 500))
            fail("the save should not go through")
        } catch (expected: StorageFullException) {
        }
        diskFull = false
        assertEquals(1, historyFiles().size)
        assertEquals(snapshot("a"), fullDiskStore.readHistory())
    }

    @Test
    fun `the one-time move on a full disk still gives back the history`() = runBlocking {
        val earlier = snapshot("old")
        settings(1).edit { it[MdbListSnapshotStore.SNAPSHOT] = json.encodeToString(earlier) }
        diskFull = true
        assertEquals(earlier, fullDiskStore.readHistory())
        assertTrue(historyFiles().isEmpty())
        assertNotNull(settings(1).data.first()[MdbListSnapshotStore.SNAPSHOT])
        diskFull = false
        assertEquals(earlier, fullDiskStore.readHistory())
        assertNull(settings(1).data.first()[MdbListSnapshotStore.SNAPSHOT])
        assertEquals(1, historyFiles().size)
    }

    @Test
    fun `a damaged history reads as none, in a file or in the old place`() = runBlocking {
        store.writeHistory(1, snapshot("a"))
        File(folder, historyFiles().single()).writeText("{\"accountId\":42,\"watched\":[{")
        assertNull(store.readHistory())
        File(folder, historyFiles().single()).delete()
        assertNull(store.readHistory())

        settings(2).edit { it[MdbListSnapshotStore.SNAPSHOT] = "{\"accountId\":" }
        assertNull(store.readHistory(2))
        assertTrue(historyFiles(2).isEmpty())
    }

    @Test
    fun `removing clears the pointer, the old values and the files of that profile only`() = runBlocking {
        store.writeHistory(1, snapshot("a"))
        store.writeHistory(2, snapshot("p2"))
        settings(1).edit { it[MdbListSnapshotStore.PLAYBACK] = "[]" }
        store.remove(1) {}
        assertNull(store.readHistory())
        assertTrue(historyFiles(1).isEmpty())
        assertTrue(settings(1).data.first().asMap().isEmpty())
        assertEquals(snapshot("p2"), store.readHistory(2))
        assertEquals(1, historyFiles(2).size)
        assertTrue(isTrackerHistoryFile(historyFiles(2).single(), 2))
    }

    @Test
    fun `after a downgrade and a new upgrade the history the older app saved wins`() = runBlocking {
        store.writeHistory(1, snapshot("moved"))
        val newer = snapshot("saved-by-older-app", movies = 5)
        settings(1).edit { it[MdbListSnapshotStore.SNAPSHOT] = json.encodeToString(newer) }
        assertEquals(newer, store.readHistory())
        val saved = settings(1).data.first()
        assertNull(saved[MdbListSnapshotStore.SNAPSHOT])
        assertTrue(historyFiles().single().contains(saved[MdbListSnapshotStore.SNAPSHOT_FILE]!!))
        assertEquals(newer, store.readHistory())
    }

    @Test
    fun `a damaged history in the old place does not hide the file`() = runBlocking {
        store.writeHistory(1, snapshot("a"))
        settings(1).edit { it[MdbListSnapshotStore.SNAPSHOT] = "{\"accountId\":" }
        assertEquals(snapshot("a"), store.readHistory())
    }

    @Test
    fun `a move cut off between file and pointer moves again on the next start`() = runBlocking {
        val earlier = snapshot("old")
        settings(1).edit { it[MdbListSnapshotStore.SNAPSHOT] = json.encodeToString(earlier) }
        File(folder, "mdblist_sync.left-behind.history.json").writeText(json.encodeToString(snapshot("half")))
        File(folder, "mdblist_sync.cut.history.json.part").writeText("{\"accountId\":42,")
        assertEquals(earlier, store.readHistory())
        assertEquals(1, historyFiles().size)
        assertTrue(folder.list()!!.none { it.endsWith(".part") })
        assertEquals(earlier, store.readHistory())
    }

    @Test
    fun `a move whose pointer edit fails leaves no file behind`() = runBlocking {
        val failing = MdbListSnapshotStore(folder, { FailingEdits(settings(it)) })
        val earlier = snapshot("old")
        settings(1).edit { it[MdbListSnapshotStore.SNAPSHOT] = json.encodeToString(earlier) }
        repeat(3) { assertEquals(earlier, failing.readHistory()) }
        assertTrue(historyFiles().isEmpty())
        assertNotNull(settings(1).data.first()[MdbListSnapshotStore.SNAPSHOT])
    }

    @Test
    fun `a move on a second profile stays with that profile`() = runBlocking {
        val earlier = snapshot("p2-old")
        settings(2).edit { it[MdbListSnapshotStore.SNAPSHOT] = json.encodeToString(earlier) }
        store.writeHistory(1, snapshot("p1"))
        assertEquals(earlier, store.readHistory(2))
        assertNull(settings(2).data.first()[MdbListSnapshotStore.SNAPSHOT])
        assertEquals(1, historyFiles(2).size)
        assertTrue(isTrackerHistoryFile(historyFiles(2).single(), 2))
        assertEquals(snapshot("p1"), store.readHistory(1))
        assertEquals(1, historyFiles(1).size)
    }

    @Test
    fun `a history file that cannot be read reads as none`() = runBlocking {
        store.writeHistory(1, snapshot("a"))
        assertNull(store.load<MdbListSyncSnapshot>(1) { throw IOException("read failed") })
        assertNull(store.load<MdbListSyncSnapshot>(1) { throw OutOfMemoryError("test") })
        assertEquals(snapshot("a"), store.readHistory())
    }

    private inner class FailingEdits(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
        override val data: Flow<Preferences> get() = delegate.data
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            throw IOException("write failed")
    }

    @Test
    fun `a removed profile is not saved to`() = runBlocking {
        val guarded = MdbListSnapshotStore(folder, ::settings) { it == 2 }
        try {
            guarded.writeHistory(2, snapshot("x"))
            fail("the save should not go through")
        } catch (expected: CancellationException) {
        }
        assertNull(guarded.readHistory(2))
        assertTrue(historyFiles(2).isEmpty())
    }
}
