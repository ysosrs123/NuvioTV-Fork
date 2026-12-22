package com.nuvio.tv.core.streamrules

import com.nuvio.tv.data.repository.SimklIdResolver
import com.nuvio.tv.data.repository.SimklIdResolver.EpisodeMapping
import com.nuvio.tv.data.repository.SimklIdResolver.ResolvedIds
import com.nuvio.tv.data.repository.SimklIdResolver.SameShowEntry
import com.nuvio.tv.data.repository.sameShowEntries
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeaDexLookupTest {
    private val ids = mockk<SimklIdResolver>()
    private val client = mockk<SeaDexClient>()
    private var now = 1_000L
    private val lookup = SeaDexLookup(ids, client).also {
        it.scope = CoroutineScope(Dispatchers.Unconfined)
        it.clock = { now }
    }

    private fun answer(group: String) = SeaDexClient.Answer(BestReleases(listOf(BestRelease(group, null, 1080, SourceType.BLURAY)), emptyMap()))
    private fun title(id: String, season: Int? = 1, episode: Int? = 1, anime: Boolean = true, type: String = "series") =
        TitleRef(type, id.substringBefore(":").takeIf { it.startsWith("tt") } ?: id, id, season, episode, anime)

    private fun groupOf(title: TitleRef) = lookup.known(title)?.releases?.single()?.group

    /** 86: one TVDB season, two AniList entries. */
    private fun eightySix() {
        coEvery { ids.resolveIds("imdb", "tt13718450", null) } returns
            ResolvedIds(1, "anime", anilist = "116589", animeType = "tv", sameShow = listOf(SameShowEntry(2, "131586")))
        coEvery { ids.getEpisodeMapping(1, any()) } returns (1..11).map { EpisodeMapping(it, 1, it) }
        coEvery { ids.getEpisodeMapping(2, any()) } returns (12..23).map { EpisodeMapping(it - 11, 1, it) }
        coEvery { client.bestFor(116589) } returns answer("first")
        coEvery { client.bestFor(131586) } returns answer("second")
    }

    @Test
    fun `the half of a season an episode belongs to is looked up, and its neighbours are then known`() {
        eightySix()
        lookup.ask(title("tt13718450:1:14", 1, 14))
        assertEquals("second", groupOf(title("tt13718450:1:14", 1, 14)))
        assertEquals("second", groupOf(title("tt13718450:1:15", 1, 15)))
        assertNull(lookup.known(title("tt13718450:1:3", 1, 3)))
        coVerify(exactly = 0) { client.bestFor(116589) }
    }

    @Test
    fun `an episode no entry covers is never guessed`() = runTest {
        eightySix()
        assertFalse(lookup.load(title("tt13718450:3:1", 3, 1)))
        coVerify(exactly = 0) { client.bestFor(any()) }
    }

    @Test
    fun `a film and an anime catalogue id name their entry at once`() = runTest {
        coEvery { ids.resolveIds("imdb", "tt0245429", null) } returns ResolvedIds(5, "anime", anilist = "199", animeType = "movie")
        coEvery { client.bestFor(199) } returns answer("film")
        assertTrue(lookup.load(title("tt0245429", null, null, type = "movie")))
        assertEquals("film", groupOf(title("tt0245429", null, null, type = "movie")))

        coEvery { ids.resolveIds("kitsu", "43066", null) } returns ResolvedIds(1, "anime", anilist = "116589", animeType = "tv")
        coEvery { client.bestFor(116589) } returns answer("kitsu")
        assertTrue(lookup.load(title("kitsu:43066:4", null, 4)))
        assertEquals("kitsu", groupOf(title("kitsu:43066:5", null, 5)))

        coEvery { client.bestFor(154587) } returns answer("anilist")
        assertTrue(lookup.load(title("anilist:154587:1", null, 1)))
        assertEquals("anilist", groupOf(title("anilist:154587:2", null, 2)))
    }

    @Test
    fun `only anime is asked about, and a title that turns out not to be anime goes no further`() {
        lookup.ask(title("tt0903747:1:1", anime = false))
        coVerify(exactly = 0) { ids.resolveIds(any(), any(), any()) }
        coEvery { ids.resolveIds("imdb", "tt0903747", null) } returns ResolvedIds(9, "tv")
        repeat(3) { lookup.ask(title("tt0903747:1:1")) }
        coVerify(exactly = 1) { ids.resolveIds(any(), any(), any()) }
        coVerify(exactly = 0) { client.bestFor(any()) }
    }

    @Test
    fun `no answer is left alone for a while, then asked again`() {
        coEvery { client.bestFor(7) } returns null
        val title = title("anilist:7")
        repeat(3) { lookup.ask(title) }
        coVerify(exactly = 1) { client.bestFor(7) }
        now += 11 * 60_000L
        coEvery { client.bestFor(7) } returns answer("later")
        lookup.ask(title)
        assertEquals("later", groupOf(title))
    }

    @Test
    fun `asking never waits and an answer in progress isn't asked twice`() {
        val gate = CompletableDeferred<SeaDexClient.Answer?>()
        coEvery { client.bestFor(8) } coAnswers { gate.await() }
        lookup.ask(title("anilist:8"))
        lookup.ask(title("anilist:8"))
        assertNull(lookup.known(title("anilist:8")))
        gate.complete(answer("slow"))
        assertEquals("slow", groupOf(title("anilist:8")))
        coVerify(exactly = 1) { client.bestFor(8) }
    }

    @Test
    fun `Japanese animation counts as anime for the question`() {
        fun ref(genres: List<String>, language: String?) = TitleRef.of("series", "tt1", "tt1:1:1", 1, 1, genres, language)
        assertTrue(ref(listOf("Animation", "Drama"), "ja").anime)
        assertTrue(ref(listOf("Anime"), null).anime)
        assertFalse(ref(listOf("Animation"), "en").anime)
        assertFalse(ref(listOf("Drama"), "ja").anime)
    }

    @Test
    fun `later seasons come from the entries that share the show id`() {
        val details = JSONObject(
            """{"ids":{"simkl":39687,"tvdb":"267440","imdb":"tt2560140"},"relations":[
            {"year":2018,"ids":{"simkl":694485,"tvdb":"267440","anilist":"99147"}},
            {"year":2017,"ids":{"simkl":439744,"imdb":"tt2560140","anilist":"20958"}},
            {"year":2015,"ids":{"simkl":513950,"tvdb":"299882","imdb":"tt4906830","anilist":"21281"}},
            {"year":2027,"ids":{"simkl":5,"tvdb":"267440"}}]}"""
        )
        assertEquals(listOf(SameShowEntry(439744, "20958"), SameShowEntry(694485, "99147")), sameShowEntries(details))
    }

    private val body = """{"items":[{"alID":1,"expand":{"trs":[
        {"releaseGroup":"-ZR-","isBest":true,"tags":[],"infoHash":"F5B708C6CDAD4C378309F4F81C7044A90C7C5B60","files":[{"length":1,"name":"Extras/[Zr] Some Show - 01 [BD Remux 1920x1080].mkv"}]},
        {"releaseGroup":"alt","isBest":false,"tags":[],"infoHash":"<redacted>","files":[]},
        {"releaseGroup":"chroma","isBest":true,"tags":["YUV444P"],"infoHash":"<redacted>","files":[]},
        {"releaseGroup":"NOGRP","isBest":true,"tags":["Dolby Vision"],"infoHash":"<redacted>","files":[{"length":1,"name":"Some.Show.S01E01.2160p.WEB-DL.mkv"}]}]}}]}"""

    @Test
    fun `releases a TV can use are kept, alternatives marked as such`() {
        val releases = SeaDexParser.parse(body)!!.best!!.releases
        assertEquals(3, releases.size)
        assertEquals(BestRelease("zr", "f5b708c6cdad4c378309f4f81c7044a90c7c5b60", 1080, SourceType.REMUX), releases[0])
        assertEquals(BestRelease(null, null, 2160, SourceType.WEB_DL, setOf(HdrFormat.DV_ONLY, HdrFormat.DV_HDR10)), releases[1])
        assertEquals(BestRelease("alt", null, null, SourceType.UNKNOWN, alternative = true), releases[2])
        assertEquals(2, SeaDexParser.parse(body)!!.best!!.withoutAlternatives()!!.releases.size)
        assertNull(SeaDexParser.parse("""{"items":[]}""")!!.best)
        assertNull(SeaDexParser.parse("""{"message":"error"}"""))
    }

    @Test
    fun `the request holds the AniList id and nothing about the viewer`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(body))
            server.enqueue(MockResponse().setResponseCode(429))
            server.enqueue(MockResponse().setBody("<html>"))
            server.start()
            val client = SeaDexClient(OkHttpClient(), server.url("/").toString().trimEnd('/'))
            assertNotNull(client.bestFor(116589)?.best)
            val sent = server.takeRequest()
            assertEquals("alID=116589", sent.requestUrl!!.queryParameter("filter"))
            assertEquals(setOf("host", "connection", "accept-encoding", "user-agent"), sent.headers.names().map { it.lowercase() }.toSet())
            assertTrue(sent.getHeader("User-Agent")!!.startsWith("okhttp"))
            assertNull(client.bestFor(1))
            assertNull(client.bestFor(1))
        }
    }
}
