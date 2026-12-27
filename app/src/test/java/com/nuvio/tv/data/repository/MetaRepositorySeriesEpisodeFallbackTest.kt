package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.MetaDto
import com.nuvio.tv.data.remote.dto.MetaResponseDto
import com.nuvio.tv.data.remote.dto.VideoDto
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.repository.AddonRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class MetaRepositorySeriesEpisodeFallbackTest {

    private val contentId = "tt0944947"
    private val episode = VideoDto(id = "$contentId:1:1", name = "Pilot", season = 1, episode = 1)
    private val withoutEpisodes = MetaDto(
        id = contentId,
        type = "series",
        name = "Localized",
        poster = "poster",
        description = "Localized description"
    )
    private val withEpisodes = MetaDto(
        id = contentId,
        type = "series",
        name = "Original",
        poster = "other",
        background = "background",
        description = "Original description",
        videos = listOf(episode)
    )

    @Test
    fun `series without episodes takes episodes from the next addon and keeps its own metadata`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes, "b" to withEpisodes))

        val meta = success(newRepository(api, addon("a"), addon("b")).getMetaFromAllAddons("series", contentId).last())

        assertEquals("Localized", meta.name)
        assertEquals("poster", meta.poster)
        assertEquals("Localized description", meta.description)
        assertEquals("background", meta.background)
        assertEquals(listOf(1 to 1), meta.videos.map { it.season to it.episode })
    }

    @Test
    fun `series with episodes from the first addon does not ask the next one`() = runTest {
        val api = apiAnswering(mapOf("a" to withEpisodes, "b" to withEpisodes))

        val meta = success(newRepository(api, addon("a"), addon("b")).getMetaFromAllAddons("series", contentId).last())

        assertEquals("Original", meta.name)
        coVerify(exactly = 0) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `movie without episodes does not ask the next addon`() = runTest {
        val movie = withoutEpisodes.copy(type = "movie")
        val api = apiAnswering(mapOf("a" to movie, "b" to movie.copy(name = "Other")))

        val meta = success(newRepository(api, addon("a"), addon("b")).getMetaFromAllAddons("movie", contentId).last())

        assertEquals("Localized", meta.name)
        coVerify(exactly = 0) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `series without episodes anywhere keeps the first response`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes, "b" to withoutEpisodes.copy(name = "Other")))

        val meta = success(newRepository(api, addon("a"), addon("b")).getMetaFromAllAddons("series", contentId).last())

        assertEquals("Localized", meta.name)
        assertTrue(meta.videos.isEmpty())
    }

    @Test
    fun `anime item without episodes takes them from a series only addon`() = runTest {
        val seasonZero = (1..4).map { VideoDto(id = "$contentId:0:$it", name = "Special $it", season = 0, episode = it) }
        val seasonOne = (1..11).map { VideoDto(id = "$contentId:1:$it", name = "Episode $it", season = 1, episode = it) }
        val api = apiAnswering(
            mapOf("a" to withoutEpisodes, "b" to withEpisodes.copy(videos = seasonZero + seasonOne))
        )

        val meta = success(
            newRepository(api, addon("a", listOf("movie", "anime")), addon("b"))
                .getMetaFromAllAddons("anime", contentId).last()
        )

        assertEquals("Localized", meta.name)
        assertEquals("poster", meta.poster)
        assertEquals(15, meta.videos.size)
        coVerify(exactly = 1) { api.getMeta("https://b.addon.example/meta/series/$contentId.json") }
    }

    @Test
    fun `anime item with episodes from the first addon does not ask a series addon`() = runTest {
        val api = apiAnswering(mapOf("a" to withEpisodes, "b" to withEpisodes.copy(name = "Other")))

        val meta = success(
            newRepository(api, addon("a", listOf("movie", "anime")), addon("b"))
                .getMetaFromAllAddons("anime", contentId).last()
        )

        assertEquals("Original", meta.name)
        coVerify(exactly = 0) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `anime movie without episodes does not ask a series addon`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes.copy(type = "movie"), "b" to withEpisodes))

        val meta = success(
            newRepository(api, addon("a", listOf("movie", "anime")), addon("b"))
                .getMetaFromAllAddons("anime", contentId).last()
        )

        assertEquals("Localized", meta.name)
        assertTrue(meta.videos.isEmpty())
        coVerify(exactly = 0) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `anime item without episodes anywhere keeps the first response`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes, "b" to withoutEpisodes.copy(name = "Other")))

        val meta = success(
            newRepository(api, addon("a", listOf("movie", "anime")), addon("b"))
                .getMetaFromAllAddons("anime", contentId).last()
        )

        assertEquals("Localized", meta.name)
        assertTrue(meta.videos.isEmpty())
    }

    @Test
    fun `anime item cached without episodes still takes them from a series addon`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes, "b" to withEpisodes))
        val repository = newRepository(api, addon("a", listOf("movie", "anime")), addon("b"))

        repository.getMeta("https://a.addon.example", "anime", contentId).last()
        val meta = success(repository.getMetaFromAllAddons("anime", contentId).last())

        assertEquals("Localized", meta.name)
        assertEquals(1, meta.videos.size)
        coVerify(exactly = 1) { api.getMeta("https://a.addon.example/meta/anime/$contentId.json") }
    }

    @Test
    fun `anime item answered as tv without episodes takes them from a series addon`() = runTest {
        listOf("tv").forEach { rawType ->
            val api = apiAnswering(mapOf("a" to withoutEpisodes.copy(type = rawType), "b" to withEpisodes))

            val meta = success(
                newRepository(api, addon("a", listOf("movie", "anime")), addon("b"))
                    .getMetaFromAllAddons("anime", contentId).last()
            )

            assertEquals(rawType, "Localized", meta.name)
            assertEquals(rawType, 1, meta.videos.size)
        }
    }

    @Test
    fun `anime item answered as anime without episodes does not ask a series addon`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes.copy(type = "anime"), "b" to withEpisodes))

        val meta = success(
            newRepository(api, addon("a", listOf("movie", "anime")), addon("b"))
                .getMetaFromAllAddons("anime", contentId).last()
        )

        assertTrue(meta.videos.isEmpty())
        coVerify(exactly = 0) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `resting series addon is not asked for an anime item`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes, "b" to withEpisodes))
        val repository = newRepository(api, addon("a", listOf("movie", "anime")), addon("b"))
        repeat(8) { repository.metaMisses.recordMiss("https://b.addon.example") }

        val meta = success(repository.getMetaFromAllAddons("anime", contentId).last())

        assertTrue(meta.videos.isEmpty())
        coVerify(exactly = 0) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `series addon without id prefixes is not asked for a kitsu id`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes, "b" to withEpisodes))

        val meta = success(
            newRepository(api, addon("a", listOf("movie", "anime"), emptyList()), addon("b", prefixes = emptyList()))
                .getMetaFromAllAddons("anime", "kitsu:123").last()
        )

        assertTrue(meta.videos.isEmpty())
        coVerify(exactly = 0) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `series addon declaring kitsu is asked for a kitsu id`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes, "b" to withEpisodes))

        val meta = success(
            newRepository(api, addon("a", listOf("movie", "anime"), listOf("kitsu")), addon("b", prefixes = listOf("kitsu")))
                .getMetaFromAllAddons("anime", "kitsu:123").last()
        )

        assertEquals(1, meta.videos.size)
    }

    private fun season(number: Int, episodes: IntRange) =
        episodes.map { VideoDto(id = "$contentId:$number:$it", name = "Episode $it", season = number, episode = it) }

    private val library = withoutEpisodes.copy(videos = season(2, 1..8))
    private val wholeShow = withEpisodes.copy(logo = "logo", videos = season(1, 1..13) + season(2, 1..12))

    @Test
    fun `a library with only the second season gets the rest from the next addon, once for everybody`() = runTest {
        val api = apiAnswering(mapOf("a" to library, "b" to wholeShow))
        val repository = newRepository(api, addon("a"), addon("b"))

        val meta = success(repository.getMetaFromAllAddons("series", contentId).last())

        assertEquals("Localized", meta.name)
        assertEquals("logo", meta.logo)
        assertEquals(25, meta.videos.size)
        assertEquals(25, repository.getCachedMeta("series", contentId)?.videos?.size)
        success(repository.getMetaFromAllAddons("series", contentId).last())
        assertEquals(25, repository.awaitWholeMeta("series", contentId)?.videos?.size)
        coVerify(exactly = 1) { api.getMeta(match { it.startsWith("https://a.") }) }
        coVerify(exactly = 1) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `a slow addon does not hold the page, its seasons come later`() = runTest {
        val api = apiAnswering(mapOf("a" to library, "b" to wholeShow))
        coEvery { api.getMeta(match { it.startsWith("https://b.") }) } coAnswers {
            withContext(Dispatchers.IO) { delay(2_500) }
            Response.success(MetaResponseDto(meta = wholeShow))
        }
        val repository = newRepository(api, addon("a"), addon("b"))

        assertEquals(8, success(repository.getMetaFromAllAddons("series", contentId).last()).videos.size)
        assertEquals(25, repository.awaitWholeMeta("series", contentId)?.videos?.size)
        assertEquals(25, success(repository.getMetaFromAllAddons("series", contentId).last()).videos.size)
        coVerify(exactly = 1) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `after Home's look ahead the title page is not held up by an addon that never answers`() = runTest {
        val api = apiAnswering(mapOf("a" to library))
        coEvery { api.getMeta(match { it.startsWith("https://b.") }) } coAnswers { awaitCancellation() }
        val repository = newRepository(api, addon("a"), addon("b"))
        success(repository.getMetaFromAllAddons("series", contentId).flowOn(MetaCaller(HOME_DETAILS_META_CALLER)).last())

        val asked = System.nanoTime()
        val page = success(repository.getMetaFromAllAddons("series", contentId).flowOn(MetaCaller(TITLE_PAGE_META_CALLER)).last())

        assertEquals(8, page.videos.size)
        assertTrue("held up", (System.nanoTime() - asked) / 1_000_000 < 1_400)
        coVerify(exactly = 1) { api.getMeta(match { it.startsWith("https://a.") }) }
    }

    @Test
    fun `a partial show nobody can complete stays as it is and is not asked again`() = runTest {
        val api = apiAnswering(mapOf("a" to library, "b" to null))
        val repository = newRepository(api, addon("a"), addon("b"))

        repeat(2) { assertEquals(8, success(repository.getMetaFromAllAddons("series", contentId).last()).videos.size) }

        coVerify(exactly = 1) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `a missing logo and cast are asked for for a title page only, also after Home had the title`() = runTest {
        val api = apiAnswering(mapOf("a" to withoutEpisodes.copy(videos = season(1, 1..13)), "b" to wholeShow))
        val repository = newRepository(api, addon("a"), addon("b"))

        assertEquals(null, success(repository.getMetaFromAllAddons("series", contentId).last()).logo)
        coVerify(exactly = 0) { api.getMeta(match { it.startsWith("https://b.") }) }

        for (caller in listOf(HOME_DETAILS_META_CALLER, TITLE_PAGE_META_CALLER)) {
            repository.clearCache()
            success(repository.getMetaFromAllAddons("series", contentId).last())
            success(repository.getMetaFromAllAddons("series", contentId).flowOn(MetaCaller(caller)).last())
            assertEquals(caller, "logo", repository.awaitWholeMeta("series", contentId)?.logo)
            assertEquals(caller, 25, repository.getCachedMeta("series", contentId)?.videos?.size)
        }
        coVerify(exactly = 3) { api.getMeta(match { it.startsWith("https://a.") }) }
        coVerify(exactly = 2) { api.getMeta(match { it.startsWith("https://b.") }) }
    }

    @Test
    fun `the title page opens with what it has and does not wait for a slow addon`() = runTest {
        val api = apiAnswering(mapOf("a" to library))
        coEvery { api.getMeta(match { it.startsWith("https://b.") }) } coAnswers {
            withContext(Dispatchers.IO) { delay(1_000) }
            Response.success(MetaResponseDto(meta = wholeShow))
        }
        val repository = newRepository(api, addon("a"), addon("b"))

        val page = success(repository.getMetaFromAllAddons("series", contentId).flowOn(MetaCaller(TITLE_PAGE_META_CALLER)).last())

        assertEquals(8, page.videos.size)
        assertEquals(25, repository.awaitWholeMeta("series", contentId)?.videos?.size)
    }

    private fun success(result: NetworkResult<Meta>): Meta = (result as NetworkResult.Success).data

    private fun apiAnswering(metaByAddon: Map<String, MetaDto?>): AddonApi = mockk<AddonApi>().also { api ->
        coEvery { api.getMeta(any()) } coAnswers {
            val key = firstArg<String>().removePrefix("https://").substringBefore('.')
            metaByAddon[key]?.let { Response.success(MetaResponseDto(meta = it)) }
                ?: Response.error(404, "".toResponseBody("application/json".toMediaType()))
        }
    }

    private fun addon(
        key: String,
        types: List<String> = listOf("movie", "series"),
        prefixes: List<String> = listOf("tt")
    ) = Addon(
        id = "test.addon.$key",
        name = "Test Addon $key",
        version = "1.0.0",
        description = null,
        logo = null,
        baseUrl = "https://$key.addon.example",
        catalogs = emptyList(),
        types = listOf(ContentType.MOVIE, ContentType.SERIES),
        rawTypes = types,
        resources = listOf(AddonResource(name = "meta", types = types, idPrefixes = null)),
        idPrefixes = prefixes
    )

    private fun newRepository(api: AddonApi, vararg addons: Addon): MetaRepositoryImpl {
        val context = mockk<Context>(relaxed = true) {
            every { getString(any()) } returns "Episode"
            every { getString(any(), *anyVararg()) } returns "No supported addon"
        }
        val addonRepository = mockk<AddonRepository>(relaxed = true) {
            every { getInstalledAddons() } returns flowOf(addons.toList())
        }
        return MetaRepositoryImpl(
            context = context,
            api = api,
            addonRepository = addonRepository,
            healthStore = mockk(relaxed = true),
            serverCatalog = mockk(relaxed = true)
        )
    }
}
