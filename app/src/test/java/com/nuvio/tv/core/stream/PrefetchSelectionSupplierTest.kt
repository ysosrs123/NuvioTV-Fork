package com.nuvio.tv.core.stream

import com.nuvio.tv.core.streams.StreamBadgePresentation
import com.nuvio.tv.data.local.*
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.AddonRepository
import io.mockk.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

class PrefetchSelectionSupplierTest {
    @Test fun `a ranking that throws leaves nothing found, not a search without end`() = runBlocking {
        val settings = mockk<PlayerSettingsDataStore>()
        every { settings.playerSettings } returns kotlinx.coroutines.flow.flow { throw IllegalStateException("settings") }
        val supplier = PrefetchSelectionSupplier(settings, mockk(), mockk(), mockk(), mockk(), mockk(relaxed = true))
        val thrown = runCatching { supplier.rankForPrefetch(emptyList(), "title", null, null, uiKey = "test", runtimeMs = null) }
        assertEquals("settings", thrown.exceptionOrNull()?.message)
        assertEquals(SourcePrefetchPhase.EMPTY, supplier.uiSignals.value?.phase)
    }

    @Test fun `ranking preserves the chosen direct stream without opening a grab URL`() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 100
        try {
            val settings = mockk<PlayerSettingsDataStore>()
            every { settings.playerSettings } returns flowOf(PlayerSettings(
                streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
                streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
                streamAutoPlayReuseBingeGroup = false
            ))
            val addons = mockk<AddonRepository>()
            every { addons.getInstalledAddons() } returns flowOf(emptyList())
            val debrid = mockk<DebridSettingsDataStore>()
            every { debrid.settings } returns flowOf(DebridSettings())
            val badges = mockk<StreamBadgePresentation>()
            coEvery { badges.badgesFor(any()) } returns emptyList()
            val supplier = PrefetchSelectionSupplier(settings, addons, mockk(), debrid, badges, mockk(relaxed = true))
            val stream = Stream("Test", "Test", null,
                "http://127.0.0.1:${server.localPort}/grab", null, null, null, null, null, "Test", null)
            val result = supplier.rankForPrefetch(listOf(AddonStreams("Test", null, listOf(stream))), "title", null, null, uiKey = "test", runtimeMs = null)
            assertEquals(stream, result?.winner)
            assertEquals(SourcePrefetchPhase.RANKED, supplier.uiSignals.value?.phase)
            try {
                server.accept().use { fail("Ranking opened a media connection") }
            } catch (_: SocketTimeoutException) { /* No speculative connection. */ }
        } finally { server.close() }
    }

    @Test fun `first stream prefetch follows the stream list sort`() = runBlocking {
        val settings = mockk<PlayerSettingsDataStore>()
        every { settings.playerSettings } returns flowOf(PlayerSettings(
            streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
            streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
            streamAutoPlayReuseBingeGroup = false
        ))
        val addons = mockk<AddonRepository>()
        every { addons.getInstalledAddons() } returns flowOf(emptyList())
        val debrid = mockk<DebridSettingsDataStore>()
        every { debrid.settings } returns flowOf(DebridSettings())
        val badges = mockk<StreamBadgePresentation>()
        coEvery { badges.badgesFor(any()) } returns emptyList()
        val supplier = PrefetchSelectionSupplier(settings, addons, mockk(), debrid, badges, mockk(relaxed = true))
        val low = Stream("Movie 720p", "Movie 720p", null,
            "https://example.com/a720.mkv", null, null, null, null, null, "Test", null)
        val high = Stream("Movie 2160p", "Movie 2160p", null,
            "https://example.com/a2160.mkv", null, null, null, null, null, "Test", null)
        val streams = listOf(AddonStreams("Test", null, listOf(low, high)))

        assertEquals(
            low,
            supplier.rankForPrefetch(streams, "title", null, null, uiKey = "sort-source-order", runtimeMs = null)?.winner
        )

        every { settings.playerSettings } returns flowOf(PlayerSettings(
            streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
            streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
            streamAutoPlayReuseBingeGroup = false,
            streamListSort = StreamListSort.BEST_QUALITY_FIRST
        ))
        assertEquals(
            high,
            supplier.rankForPrefetch(streams, "title", null, null, uiKey = "sort-best-quality", runtimeMs = null)?.winner
        )

        every { settings.playerSettings } returns flowOf(PlayerSettings(
            streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
            streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
            streamAutoPlayReuseBingeGroup = false,
            streamListSort = StreamListSort.RESOLUTION_THEN_SIZE
        ))
        assertEquals(
            high,
            supplier.rankForPrefetch(streams, "title", null, null, uiKey = "sort-resolution-size", runtimeMs = null)?.winner
        )
    }

    @Test fun `a server set to go first is readied even when the allowed sources leave it out`() = runBlocking {
        val settings = mockk<PlayerSettingsDataStore>()
        every { settings.playerSettings } returns flowOf(PlayerSettings(
            streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
            streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
            streamAutoPlaySelectedAddons = setOf("Addon"),
            streamAutoPlayReuseBingeGroup = false
        ))
        val addons = mockk<AddonRepository>()
        every { addons.getInstalledAddons() } returns flowOf(emptyList())
        val debrid = mockk<DebridSettingsDataStore>()
        every { debrid.settings } returns flowOf(DebridSettings())
        val badges = mockk<StreamBadgePresentation>()
        coEvery { badges.badgesFor(any()) } returns emptyList()
        val servers = mockk<com.nuvio.tv.data.mediaserver.ServerStreams>()
        every { servers.preferredSourceNames("movie", "tt1") } returns emptySet()
        every { servers.autoPlayFirstNames("movie", "tt1") } returns setOf("Plex · Home")
        val supplier = PrefetchSelectionSupplier(settings, addons, mockk(), debrid, badges, servers)
        val addonStream = Stream("2160p", "Addon", null, "https://example.com/a.mkv", null, null, null, null, null, "Addon", null)
        val plex = Stream("1080p", null, null, null, null, null, null, null, null, "Plex · Home", null).copy(
            serverTarget = com.nuvio.tv.data.mediaserver.ServerPlaybackTarget(
                com.nuvio.tv.data.mediaserver.ServerItemRef("c1", "p1"),
                mediaSourceId = "ms1"
            )
        )
        val groups = listOf(AddonStreams("Addon", null, listOf(addonStream)), AddonStreams("Plex · Home", null, listOf(plex)))

        assertEquals(plex, supplier.rankForPrefetch(groups, "title", null, null, type = "movie", videoId = "tt1", runtimeMs = null)?.winner)

        every { servers.autoPlayFirstNames("movie", "tt1") } returns emptySet()
        assertEquals(addonStream, supplier.rankForPrefetch(groups, "title", null, null, type = "movie", videoId = "tt1", runtimeMs = null)?.winner)
    }

    @Test fun `ranking names the server stream when a server has the title`() = runBlocking {
        val settings = mockk<PlayerSettingsDataStore>()
        every { settings.playerSettings } returns flowOf(PlayerSettings(
            streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
            streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
            streamAutoPlayReuseBingeGroup = false
        ))
        val addons = mockk<AddonRepository>()
        every { addons.getInstalledAddons() } returns flowOf(emptyList())
        val debrid = mockk<DebridSettingsDataStore>()
        every { debrid.settings } returns flowOf(DebridSettings())
        val badges = mockk<StreamBadgePresentation>()
        coEvery { badges.badgesFor(any()) } returns emptyList()
        val supplier = PrefetchSelectionSupplier(settings, addons, mockk(), debrid, badges, mockk(relaxed = true))
        val addonStream = Stream("2160p", "Addon", null, "https://example.com/a.mkv", null, null, null, null, null, "Addon", null)
        val serverStream = Stream("1080p", null, null, null, null, null, null, null, null, "Jellyfin · Den", null).copy(
            serverTarget = com.nuvio.tv.data.mediaserver.ServerPlaybackTarget(
                com.nuvio.tv.data.mediaserver.ServerItemRef("c1", "i1"),
                mediaSourceId = "ms1"
            )
        )

        val result = supplier.rankForPrefetch(
            listOf(AddonStreams("Addon", null, listOf(addonStream)), AddonStreams("Jellyfin · Den", null, listOf(serverStream))),
            "title", null, null, uiKey = "server",
            runtimeMs = null
        )

        assertEquals(serverStream, result?.winner)
        assertEquals(SourcePrefetchPhase.RANKED, supplier.uiSignals.value?.phase)
    }

    @Test fun `with two servers the preferred one is ranked first, as on the stream screen`() = runBlocking {
        val settings = mockk<PlayerSettingsDataStore>()
        every { settings.playerSettings } returns flowOf(PlayerSettings(
            streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
            streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
            streamAutoPlayReuseBingeGroup = false
        ))
        val addons = mockk<AddonRepository>()
        every { addons.getInstalledAddons() } returns flowOf(emptyList())
        val debrid = mockk<DebridSettingsDataStore>()
        every { debrid.settings } returns flowOf(DebridSettings())
        val badges = mockk<StreamBadgePresentation>()
        coEvery { badges.badgesFor(any()) } returns emptyList()
        val servers = mockk<com.nuvio.tv.data.mediaserver.ServerStreams>()
        every { servers.preferredSourceNames("movie", "tt1") } returns setOf("Silo · Den")
        every { servers.autoPlayFirstNames("movie", "tt1") } returns emptySet()
        val supplier = PrefetchSelectionSupplier(settings, addons, mockk(), debrid, badges, servers)
        fun serverStream(label: String, item: String) = Stream("1080p", null, null, null, null, null, null, null, null, label, null).copy(
            serverTarget = com.nuvio.tv.data.mediaserver.ServerPlaybackTarget(
                com.nuvio.tv.data.mediaserver.ServerItemRef(label, item),
                mediaSourceId = "ms-$item"
            )
        )
        val emby = serverStream("Emby · Home", "e1")
        val silo = serverStream("Silo · Den", "s1")

        val result = supplier.rankForPrefetch(
            listOf(AddonStreams("Emby · Home", null, listOf(emby)), AddonStreams("Silo · Den", null, listOf(silo))),
            "title", null, null, type = "movie", videoId = "tt1",
            runtimeMs = null
        )

        assertEquals(silo, result?.winner)
        assertEquals(listOf(silo, emby), result?.candidates)
        assertEquals(setOf("Silo · Den"), result?.snapshot?.preferredServerNames)
    }
}
