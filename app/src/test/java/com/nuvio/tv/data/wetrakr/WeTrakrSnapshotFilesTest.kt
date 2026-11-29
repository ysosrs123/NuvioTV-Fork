package com.nuvio.tv.data.wetrakr

import com.nuvio.tv.data.local.isTrackerHistoryFile
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeTrakrSnapshotFilesTest {
    private val folder: File = Files.createTempDirectory("wetrakr-history").toFile()
    private val files = WeTrakrSnapshotFiles(folder)

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun snapshot(titles: Int) = WeTrakrSnapshot(
        accountId = 42,
        watchedMovies = List(titles) { WeTrakrWatchedMovie(WeTrakrIds(wetrakr = it.toLong(), imdb = "tt$it"), "2026-01-01T00:00:00Z") },
        lists = mapOf(
            WeTrakrList.WATCHED to List(titles) {
                WeTrakrListEntry(WeTrakrTitle(WeTrakrType.MOVIE, WeTrakrIds(wetrakr = it.toLong()), "Título $it", 2020, "/p$it.jpg"))
            }
        ),
        isInitialized = true,
        storageRevision = "r1"
    )

    @Test
    fun `a saved history reads back the same`() {
        val saved = snapshot(2_000)
        files.write("wetrakr_sync", "a", saved)
        assertEquals(saved, files.read("wetrakr_sync", "a"))
    }

    @Test
    fun `the file holds the same text the old single string held`() {
        val saved = snapshot(3)
        files.write("wetrakr_sync", "a", saved)
        val text = folder.listFiles()!!.single().readText()
        assertEquals(weTrakrSnapshotJson.encodeToString(WeTrakrSnapshot.serializer(), saved), text)
        assertEquals(saved, Json { ignoreUnknownKeys = true }.decodeFromString(WeTrakrSnapshot.serializer(), text))
    }

    @Test
    fun `a missing or damaged file reads as nothing`() {
        assertNull(files.read("wetrakr_sync", "a"))
        folder.mkdirs()
        File(folder, "wetrakr_sync.a.history.json").writeText("{\"accountId\":42,\"watchedMovies\":[{")
        assertNull(files.read("wetrakr_sync", "a"))
    }

    @Test
    fun `older files of the same store go, other profiles stay`() {
        files.write("wetrakr_sync", "a", snapshot(1))
        files.write("wetrakr_sync", "b", snapshot(1))
        files.write("wetrakr_sync_p2", "c", snapshot(1))
        File(folder, "wetrakr_sync.z.history.json.part").writeText("x")
        files.deleteExcept("wetrakr_sync", "b")
        assertEquals(setOf("wetrakr_sync.b.history.json", "wetrakr_sync_p2.c.history.json"), folder.list()!!.toSet())
        files.deleteExcept("wetrakr_sync", null)
        assertEquals(setOf("wetrakr_sync_p2.c.history.json"), folder.list()!!.toSet())
    }

    @Test
    fun `history files are told apart by profile for the clean-up`() {
        assertTrue(isTrackerHistoryFile("wetrakr_sync_p2.abc.history.json", 2))
        assertTrue(isTrackerHistoryFile("wetrakr_sync_p2.abc.history.json.part", 2))
        assertFalse(isTrackerHistoryFile("wetrakr_sync_p12.abc.history.json", 2))
        assertFalse(isTrackerHistoryFile("wetrakr_sync.abc.history.json", 2))
        assertTrue(isTrackerHistoryFile("wetrakr_sync.abc.history.json"))
        assertFalse(isTrackerHistoryFile("wetrakr_sync_p2.preferences_pb", 2))
    }

    @Test
    fun `no part file is left after a save`() {
        files.write("wetrakr_sync", "a", snapshot(10))
        assertTrue(folder.list()!!.none { it.endsWith(".part") })
    }
}
