package com.nuvio.tv.core.cloud

import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.data.remote.dto.TorboxCloudFileDto
import com.nuvio.tv.data.remote.dto.TorboxCloudItemDto
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CloudLibraryListTest {
    @Test fun `the list is read away from the calling thread`() = runBlocking {
        var reader: Thread? = null
        val provider = object : CloudLibraryProviderApi {
            override val provider = DebridProviders.Torbox
            override suspend fun listItems(apiKey: String): Result<List<CloudLibraryItem>> {
                reader = Thread.currentThread()
                return Result.success(emptyList())
            }
            override suspend fun resolvePlayback(apiKey: String, item: CloudLibraryItem, file: CloudLibraryFile) =
                CloudLibraryPlaybackResult.NotPlayable
        }
        assertEquals(emptyList<CloudLibraryItem>(), provider.listItemsInBackground("key").getOrThrow())
        assertNotEquals(Thread.currentThread(), reader)
    }

    @Test fun `a file named like its folder takes the next better name`() {
        fun shown(file: TorboxCloudFileDto, parent: String) =
            TorboxCloudItemDto(id = 1, name = parent, files = listOf(file)).toCloudLibraryItem("torbox", "TorBox", CloudLibraryItemType.Torrent)!!
                .files.single().name
        assertEquals("Film.S01E02.mkv", shown(TorboxCloudFileDto(id = 1, shortName = "Film.S01E02.mkv"), "Film.S01"))
        assertEquals("episode two.mkv", shown(TorboxCloudFileDto(id = 1, shortName = "Film S01", name = "Film S01/episode two.mkv"), "Film S01"))
        assertEquals("Été.mkv", shown(TorboxCloudFileDto(id = 1, shortName = "ete", absolutePath = "/x/Été.mkv"), "Pack"))
        assertEquals("Film.S01.mkv", shown(TorboxCloudFileDto(id = 1, shortName = "Film.S01.mkv"), "Film S01"))
        assertEquals("...", shown(TorboxCloudFileDto(id = 1, shortName = "..."), "Pack"))
    }

    @Test fun `the same names come out with and without the folder read beforehand`() {
        val file = TorboxCloudFileDto(id = 1, shortName = "Pack", name = "Pack/one.mkv")
        val item = TorboxCloudItemDto(id = 1, name = " Pack ", files = listOf(file)).toCloudLibraryItem("t", "T", CloudLibraryItemType.Torrent)!!
        assertEquals(file.toCloudLibraryFile("Pack"), item.files.single())
        assertEquals("Pack", file.toCloudLibraryFile()!!.name)
    }
}
