package com.nuvio.tv.data.mediaserver

import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAddonVideoIdTest {
    private val tmdb = mockk<TmdbService>(relaxed = true)
    private val provider = FakeServerProvider()

    private fun streams(): ServerStreams {
        val (repository, _) = fakeServerRepository(provider)
        val metaRepository = mockk<MetaRepository> { every { getCachedMeta(any(), any()) } returns null }
        return ServerStreams(repository, ServerMatcher(repository, tmdb, metaRepository))
    }

    private fun ref(itemId: String) = ServerItemRef("cfake", itemId).encode()

    @Test
    fun episodeOfAShowKnownOnlyByTvdbAsksAddonsWithItsImdbId() = runBlocking {
        provider.indexedIds["episode-tvdb-426845-2-4"] = TrackingExternalIds(tvdb = "426845")
        coEvery { tmdb.tvdbToTmdb("426845") } returns 236235
        coEvery { tmdb.tmdbToImdb(236235, "series") } returns "tt13210838"

        assertEquals("tt13210838:2:4", streams().addonVideoId("series", ref("episode-tvdb-426845-2-4"), 2, 4))
    }

    @Test
    fun movieWithAnImdbIdNeedsNoLookup() = runBlocking {
        provider.indexedIds["m1"] = TrackingExternalIds(imdb = "tt0133093", tmdb = 603)

        assertEquals("tt0133093", streams().addonVideoId("movie", ref("m1"), null, null))
        coVerify(exactly = 0) { tmdb.tmdbToImdb(any(), any()) }
    }

    @Test
    fun fallsBackToTheTmdbIdWhenNoImdbIdTurnsUp() = runBlocking {
        provider.indexedIds["m2"] = TrackingExternalIds(tmdb = 603)
        coEvery { tmdb.tmdbToImdb(603, "movie") } returns null

        assertEquals("tmdb:603", streams().addonVideoId("movie", ref("m2"), null, null))
    }

    @Test
    fun noIdsMeansNoAddonId() = runBlocking {
        coEvery { tmdb.tvdbToTmdb(any()) } returns null

        assertNull(streams().addonVideoId("series", ref("unknown"), 1, 1))
        provider.indexedIds["show-tvdb"] = TrackingExternalIds(tvdb = "999")
        assertNull(streams().addonVideoId("series", ref("show-tvdb"), 1, 1))
    }

    @Test
    fun anEpisodeNeedsItsSeasonAndNumber() = runBlocking {
        provider.indexedIds["e1"] = TrackingExternalIds(imdb = "tt0944947")

        assertNull(streams().addonVideoId("series", ref("e1"), null, 3))
        assertEquals("tt0944947:1:3", streams().addonVideoId("series", ref("e1"), 1, 3))
    }

    @Test
    fun ordinaryAddonIdsAreLeftAlone() = runBlocking {
        assertNull(streams().addonVideoId("series", "tt0944947:1:3", 1, 3))
        assertNull(streams().addonVideoId("channel", ref("e1"), 1, 3))
    }

    @Test
    fun remembersTheIdForTheSameEpisode() = runBlocking {
        provider.indexedIds["e2"] = TrackingExternalIds(imdb = "tt0944947")
        val streams = streams()
        assertEquals("tt0944947:1:4", streams.addonVideoId("series", ref("e2"), 1, 4))

        provider.indexedIds.remove("e2")
        assertEquals("tt0944947:1:4", streams.addonVideoId("series", ref("e2"), 1, 4))
    }
}
