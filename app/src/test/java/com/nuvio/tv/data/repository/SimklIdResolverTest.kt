package com.nuvio.tv.data.repository

import com.nuvio.tv.data.simkl.SimklApiConfiguration
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class SimklIdResolverTest {
    private val server = MockWebServer()
    private val bodies = HashMap<String, String>()
    private val asked = CopyOnWriteArrayList<String>()
    private val broken = HashSet<String>()
    private lateinit var resolver: SimklIdResolver

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val path = url.encodedPath
                val key = if (path == "/redirect") "imdb:" + url.queryParameter("imdb") else path
                asked += key
                val body = bodies[key]
                return when {
                    key in broken -> MockResponse().setResponseCode(500)
                    body == null -> MockResponse().setResponseCode(404)
                    path == "/redirect" -> MockResponse().setResponseCode(302).setHeader("Location", "https://simkl.com$body")
                    else -> MockResponse().setBody(body)
                }
            }
        }
        server.start()
        resolver = SimklIdResolver(OkHttpClient(), SimklApiConfiguration("test", "test", "1", server.url("/").toString().trimEnd('/')))
        attackOnTitan()
    }

    @After
    fun stop() = server.shutdown()

    private fun episodes(simklId: Int, season: Int, tvdbEpisodes: IntRange) {
        bodies["/anime/episodes/$simklId"] = tvdbEpisodes.mapIndexed { index, episode ->
            """{"episode":${index + 1},"type":"episode","tvdb":{"season":$season,"episode":$episode}}"""
        }.joinToString(",", "[", "]")
    }

    private fun relation(year: Int, simkl: Int, mal: Int, anilist: Int) =
        """{"year":$year,"anime_type":"tv","ids":{"simkl":$simkl,"mal":"$mal","anilist":"$anilist","imdb":"tt2560140","tvdb":"267440"}}"""

    /** Season 3 is split over two entries. */
    private fun attackOnTitan(mapped: String = "[1]") {
        bodies["imdb:tt2560140"] = "/anime/39687/shingeki-no-kyojin"
        bodies["/anime/39687"] = """{"anime_type":"tv","mapped_tvdb_seasons":$mapped,
            "ids":{"simkl":39687,"mal":"16498","anilist":"16498","imdb":"tt2560140","tvdb":"267440"},"relations":[
            ${relation(2019, 931899, 38524, 104578)},${relation(2017, 439744, 25777, 20958)},${relation(2018, 694485, 35760, 99147)}]}"""
        episodes(39687, 1, 1..25)
        episodes(439744, 2, 1..12)
        episodes(694485, 3, 1..12)
        episodes(931899, 3, 13..22)
    }

    /** The MAL id and the episode number in that entry, as the skip sources are asked. */
    private fun skipTarget(season: Int, episode: Int, imdb: String = "tt2560140"): Pair<String?, Int?>? = runBlocking {
        val ids = resolver.resolveIdsForImdbEpisode(imdb, season, episode) ?: return@runBlocking null
        ids.mal to resolver.getEpisodeMapping(ids.simklId, ids.type)
            .firstOrNull { it.tvdbSeason == season && it.tvdbEpisode == episode }?.animeEpisode
    }

    @Test
    fun `a later season gets its own entry with one episode request`() = runBlocking {
        assertEquals("25777" to 5, skipTarget(2, 5))
        assertEquals("20958", resolver.resolveIdsForImdbEpisode("tt2560140", 2, 5)!!.anilist)
        assertEquals(listOf("imdb:tt2560140", "/anime/39687", "/anime/episodes/439744"), asked.toList())
    }

    @Test
    fun `each half of a split season gets its own entry and its own numbers`() {
        assertEquals("35760" to 12, skipTarget(3, 12))
        assertEquals("38524" to 1, skipTarget(3, 13))
        assertEquals("38524" to 10, skipTarget(3, 22))
    }

    @Test
    fun `the first season stays with the first entry`() {
        assertEquals("16498" to 7, skipTarget(1, 7))
        assertEquals("16498" to null, skipTarget(1, 40))
    }

    @Test
    fun `a first season split in two reaches the second half`() {
        episodes(439744, 1, 26..37)
        assertEquals("25777" to 1, skipTarget(1, 26))
    }

    @Test
    fun `an entry that runs over many seasons is asked first`() {
        attackOnTitan(mapped = "[1,4]")
        bodies["/anime/episodes/39687"] = """[{"episode":61,"tvdb":{"season":4,"episode":2}}]"""
        assertEquals("16498" to 61, skipTarget(4, 2))
        assertEquals(listOf("imdb:tt2560140", "/anime/39687", "/anime/episodes/39687"), asked.toList())
    }

    @Test
    fun `a later season nothing covers has no answer`() {
        assertNull(skipTarget(4, 1))
        assertNull(skipTarget(3, 23))
    }

    @Test
    fun `without episode numbers only an entry that is alone and holds the season counts`() {
        bodies["imdb:tt1"] = "/anime/8/second-season"
        bodies["/anime/8"] = """{"anime_type":"tv","mapped_tvdb_seasons":[2],"ids":{"simkl":8,"mal":"80"}}"""
        bodies["/anime/episodes/8"] = "[]"
        assertEquals("80" to null, skipTarget(2, 3, "tt1"))
        assertNull(skipTarget(3, 3, "tt1"))
    }

    @Test
    fun `the older answer with an object per season works too`() {
        val old = """[{"simkl_id":39687,"tvdb_season":1},{"simkl_id":439744,"tvdb_season":2}]"""
        assertEquals(setOf(1), mappedTvdbSeasons(JSONObject("""{"mapped_tvdb_seasons":$old}"""), 39687))
        assertEquals(setOf(1, 2), mappedTvdbSeasons(JSONObject("""{"mapped_tvdb_seasons":[1,2]}"""), 39687))
        assertEquals(emptySet<Int>(), mappedTvdbSeasons(JSONObject("{}"), 39687))
        attackOnTitan(mapped = old)
        assertEquals("25777" to 5, skipTarget(2, 5))
        assertEquals("16498" to 5, skipTarget(1, 5))
    }

    @Test
    fun `films and titles that aren't anime are answered from their own entry`() = runBlocking {
        bodies["imdb:tt0903747"] = "/tv/11121/breaking-bad"
        bodies["/tv/11121"] = """{"season":null,"ids":{"simkl":11121,"imdb":"tt0903747"}}"""
        bodies["imdb:tt0245429"] = "/anime/5/spirited-away"
        bodies["/anime/5"] = """{"anime_type":"movie","ids":{"simkl":5,"mal":"199"}}"""
        assertEquals(11121L, resolver.resolveIdsForImdbEpisode("tt0903747", 3, 2)!!.simklId)
        assertEquals("199", resolver.resolveIdsForImdbEpisode("tt0245429", 1, 1)!!.mal)
        assertEquals(4, asked.size)
    }

    @Test
    fun `a failed request is not kept as the answer`() {
        broken += listOf("/anime/39687", "/anime/episodes/439744")
        assertNull(skipTarget(2, 5))
        broken -= "/anime/39687"
        assertNull(skipTarget(2, 5))
        broken.clear()
        assertEquals("25777" to 5, skipTarget(2, 5))
        val before = asked.size
        assertEquals("25777" to 6, skipTarget(2, 6))
        assertEquals(before, asked.size)
    }
}
