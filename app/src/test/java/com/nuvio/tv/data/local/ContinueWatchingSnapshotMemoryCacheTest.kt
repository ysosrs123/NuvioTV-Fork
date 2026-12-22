package com.nuvio.tv.data.local

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ContinueWatchingSnapshotMemoryCacheTest {

    private fun inProgress(id: String) =
        CachedInProgressItem(id, "movie", id, null, null, null, id, null, null, null, 10, 100, 1, 10f)

    private fun <T> withCache(block: suspend (ContinueWatchingEnrichmentCache, ContinueWatchingSnapshotStorage, File) -> T): T =
        runBlocking {
            val dir = Files.createTempDirectory("cw-memory-").toFile()
            try {
                val context = mockk<Context>()
                every { context.filesDir } returns dir
                val manager = mockk<ProfileManager>()
                every { manager.activeProfileId } returns MutableStateFlow(1)
                val storage = ContinueWatchingSnapshotStorage(context)
                block(ContinueWatchingEnrichmentCache(context, manager, storage), storage, dir)
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun `an unchanged snapshot file is parsed once`() = withCache { cache, _, dir ->
        cache.saveInProgressSnapshot(listOf(inProgress("tt1")), force = true, profileId = 1)
        assertEquals(listOf("tt1"), cache.getInProgressSnapshot(1).map { it.contentId })

        val file = File(dir, "cw_enrichment/inprogress_1.json")
        val stamp = file.lastModified()
        file.writeText(file.readText().replace("tt1", "tt9"))
        file.setLastModified(stamp)

        assertEquals(listOf("tt1"), cache.getInProgressSnapshot(1).map { it.contentId })
    }

    @Test
    fun `a new save is read back at once`() = withCache { cache, _, _ ->
        cache.saveInProgressSnapshot(listOf(inProgress("tt1")), force = true, profileId = 1)
        cache.getInProgressSnapshot(1)
        cache.saveInProgressSnapshot(listOf(inProgress("tt2")), force = true, profileId = 1)

        assertEquals(listOf("tt2"), cache.getInProgressSnapshot(1).map { it.contentId })
    }

    @Test
    fun `profiles keep their own parsed snapshots`() = withCache { cache, _, _ ->
        cache.saveInProgressSnapshot(listOf(inProgress("tt1")), force = true, profileId = 1)
        cache.saveInProgressSnapshot(listOf(inProgress("tt2")), force = true, profileId = 2)

        assertEquals(listOf("tt1"), cache.getInProgressSnapshot(1).map { it.contentId })
        assertEquals(listOf("tt2"), cache.getInProgressSnapshot(2).map { it.contentId })
        assertEquals(listOf("tt1"), cache.getInProgressSnapshot(1).map { it.contentId })
    }

    @Test
    fun `a cleared or retired profile reads nothing`() = withCache { cache, storage, _ ->
        cache.saveInProgressSnapshot(listOf(inProgress("tt1")), force = true, profileId = 1)
        cache.saveInProgressSnapshot(listOf(inProgress("tt2")), force = true, profileId = 2)
        cache.getInProgressSnapshot(1)
        cache.getInProgressSnapshot(2)

        cache.clearAll(1)
        storage.clearProfile(2, retire = true)

        assertTrue(cache.getInProgressSnapshot(1).isEmpty())
        assertTrue(cache.getInProgressSnapshot(2).isEmpty())
    }

    @Test
    fun `a snapshot file deleted outside the cache reads nothing`() = withCache { cache, _, dir ->
        cache.saveInProgressSnapshot(listOf(inProgress("tt1")), force = true, profileId = 1)
        cache.getInProgressSnapshot(1)

        File(dir, "cw_enrichment/inprogress_1.json").delete()

        assertTrue(cache.getInProgressSnapshot(1).isEmpty())
    }

    @Test
    fun `trimming rows is read back at once`() = withCache { cache, _, _ ->
        cache.saveInProgressSnapshot(listOf(inProgress("tt1"), inProgress("tt2")), force = true, profileId = 1)
        cache.getInProgressSnapshot(1)

        cache.retainSnapshotEntries(1, setOf("tt2"))

        assertEquals(listOf("tt2"), cache.getInProgressSnapshot(1).map { it.contentId })
    }
}
