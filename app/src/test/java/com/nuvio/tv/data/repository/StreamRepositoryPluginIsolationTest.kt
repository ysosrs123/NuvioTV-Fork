package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.core.debrid.DebridStreamPresentation
import com.nuvio.tv.core.debrid.LocalDebridAvailabilityService
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.streams.*
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.usenet.BuiltInUsenetService
import com.nuvio.tv.core.usenet.BuiltInUsenetResult
import com.nuvio.tv.core.usenet.UsenetProvider
import com.nuvio.tv.core.usenet.UsenetIndexer
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.core.usenet.NewznabProtocol
import com.nuvio.tv.core.usenet.UsenetRelease
import com.nuvio.tv.data.mediaserver.ServerStreamSource
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.mediaserver.ServerException
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.data.mediaserver.ServerStreams
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.StreamDto
import com.nuvio.tv.data.remote.dto.StreamResponseDto
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.LocalScraperResult
import com.nuvio.tv.domain.model.pluginBingeGroup
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.RepositoryType
import com.nuvio.tv.domain.model.ScraperInfo
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.SkippedAddon
import com.nuvio.tv.core.health.AddonHealthModel
import com.nuvio.tv.core.health.AddonHealthStore
import com.nuvio.tv.core.health.HealthOutcome
import com.nuvio.tv.core.health.HealthRecord
import com.nuvio.tv.core.health.HealthSample
import com.nuvio.tv.core.util.canonicalizeAddonUrl
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class StreamRepositoryPluginIsolationTest {
    @Test
    fun `addon results arrive while plugin TMDB lookup is pending`() = runBlocking {
        val harness = newHarness(listOf(compatibleScraper()))
        val tmdbResult = CompletableDeferred<String?>()
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } coAnswers {
            tmdbResult.await()
        }

        val result = withTimeout(1_000) {
            harness.repository.getStreamsFromAllAddons(
                type = "movie",
                videoId = "tt1341338",
                season = null,
                episode = null
            ).first { it is NetworkResult.Success }
        }

        val groups = (result as NetworkResult.Success).data
        assertEquals(listOf("Fast Addon"), groups.map { it.addonName })
        assertEquals(1, groups.single().streams.size)
        assertTrue(tmdbResult.isActive)
        coVerify(exactly = 1) { harness.api.getStreams(any()) }
        tmdbResult.complete(null)
        Unit
    }

    @Test
    fun `a paused plugin search still reports the add-ons as answered`() = runBlocking {
        val harness = newHarness(listOf(compatibleScraper()))
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        harness.repository.setLocalPluginSearchPaused(true)

        val result = withTimeout(2_000) {
            harness.repository.getStreamsFromAllAddons(
                type = "movie", videoId = "tt1341338", season = null, episode = null
            ).first {
                it is NetworkResult.Success &&
                    harness.repository.sourcesAnsweredExceptPlugins("movie", "tt1341338", null, null)
            }
        }

        assertEquals(listOf("Fast Addon"), (result as NetworkResult.Success).data.map { it.addonName })
        coVerify(exactly = 0) { harness.pluginManager.executeScrapersStreaming(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a finished search clears the answered mark`() = runTest {
        val scraper = compatibleScraper()
        val harness = newHarness(listOf(scraper))
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        every {
            harness.pluginManager.executeScrapersStreaming("123", "movie", null, null, null, false, any())
        } returns flowOf(scraper to listOf(LocalScraperResult(title = "Movie", url = "https://stream.example/m.m3u8")))

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie", videoId = "tt1341338", season = null, episode = null
        ).toList()

        val names = (results.last() as NetworkResult.Success).data.map { it.addonName }
        assertEquals(setOf("Fast Addon", "Plugin"), names.toSet())
        assertEquals(false, harness.repository.sourcesAnsweredExceptPlugins("movie", "tt1341338", null, null))
    }

    @Test
    fun `no answered mark without plugins`() = runTest {
        val harness = newHarness(emptyList())

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie", videoId = "tt1341338", season = null, episode = null
        ).toList()

        assertEquals(1, results.count { it is NetworkResult.Success })
    }

    @Test
    fun `an add-on that answered is no longer searching while plugins still are`() = runBlocking {
        val harness = newHarness(listOf(compatibleScraper()))
        val tmdbResult = CompletableDeferred<String?>()
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } coAnswers { tmdbResult.await() }
        assertEquals(null, harness.repository.sourcesStillSearching("movie", "tt1341338", null, null))

        val search = launch(Dispatchers.Default) {
            harness.repository.getStreamsFromAllAddons(type = "movie", videoId = "tt1341338", season = null, episode = null).toList()
        }
        withTimeout(2_000) {
            while (harness.repository.sourcesStillSearching("movie", "tt1341338", null, null) != emptySet<String>()) delay(10)
        }
        tmdbResult.complete(null)
        search.join()
    }

    @Test
    fun `TMDB lookup is skipped when no compatible plugin is enabled`() = runTest {
        val harness = newHarness(emptyList())

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie",
            videoId = "tt1341338",
            season = null,
            episode = null
        ).toList()

        assertTrue(results.last() is NetworkResult.Success)
        coVerify(exactly = 0) { harness.tmdbService.ensureTmdbId(any(), any()) }
        coVerify(exactly = 1) { harness.api.getStreams(any()) }
    }

    /**
     * The stream path must read addon display info from the installed [Addon] it was given, not
     * refetch the manifest. fetchAddon is deliberately left stubbed on the harness so this asserts
     * the call is available and still not made, rather than merely un-stubbed.
     */
    @Test
    fun `stream lookup issues no manifest request`() = runTest {
        val harness = newHarness(emptyList())

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie",
            videoId = "tt1341338",
            season = null,
            episode = null
        ).toList()

        val success = results.last() as NetworkResult.Success
        assertEquals(listOf("Fast Addon"), success.data.map { it.addonName })
        // Pins the URL too: the regression is not merely "one call happened", it is that the
        // stream request is the only request, built from the addon's own baseUrl.
        coVerify(exactly = 1) { harness.api.getStreams("https://addon.example/stream/movie/tt1341338.json") }
        coVerify(exactly = 0) { harness.addonRepository.fetchAddon(any()) }
    }

    @Test
    fun `streams carry the installed addon name and logo`() = runTest {
        val harness = newHarness(emptyList())

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie",
            videoId = "tt1341338",
            season = null,
            episode = null
        ).toList()

        val success = results.last() as NetworkResult.Success
        val groups = success.data
        assertEquals(listOf("Fast Addon"), groups.map { it.addonName })
        assertEquals(listOf(ADDON_LOGO), groups.map { it.addonLogo })
        assertTrue(groups.single().streams.all { it.addonName == "Fast Addon" })
        assertTrue(groups.single().streams.all { it.addonLogo == ADDON_LOGO })
        coVerify(exactly = 0) { harness.addonRepository.fetchAddon(any()) }
    }

    @Test fun `built in and server sources complete without addons and replace sorted incremental results`() = runTest {
        val source = MutableStateFlow(UsenetSourceConfiguration(enabled = true,
            providers = listOf(UsenetProvider(name = "News", host = "news.test")),
            indexers = listOf(UsenetIndexer(name = "Indexer", apiUrl = "https://indexer.test/api"))))
        fun stream(title: String, addonName: String) = Stream(name = title, title = title, description = null,
            url = null, ytId = null, infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null,
            addonName = addonName, addonLogo = null, nzbUrl = "https://indexer.test/$title",
            servers = listOf("nntps://news.test:563/20"))
        val low = stream("720p", "Other Indexer")
        val high = stream("2160p", "Indexer")
        var searches = 0
        val results = flow {
            searches++
            emit(BuiltInUsenetResult(groups = listOf(AddonStreams(low.addonName, null, listOf(low)))))
            emit(BuiltInUsenetResult(groups = listOf(AddonStreams(high.addonName, null, listOf(high)))))
        }
        val serverStream = low.copy(addonName = "Server", url = "https://server.test/video", nzbUrl = null)
        val serverSource = ServerStreamSource("Server", preferred = false) {
            kotlinx.coroutines.yield()
            listOf(serverStream)
        }
        val harness = newHarness(emptyList(), source, results, emptyList(), listOf(serverSource))
        suspend fun load() = harness.repository.getStreamsFromAllAddons("movie", "tt123", null, null).toList()
        val last = (load().last() as NetworkResult.Success).data
        assertEquals(setOf(high.addonName, "Server"), last.map { it.addonName }.toSet())
        assertEquals(listOf(high), last.single { it.addonName == high.addonName }.streams)
        assertEquals(listOf(serverStream), last.single { it.addonName == "Server" }.streams)
        load()
        assertEquals(1, searches)
        source.value = source.value.copy(addonNameFormat = "nuvio usenet")
        load()
        assertEquals(2, searches)
        coVerify(exactly = 0) { harness.api.getStreams(any()) }
    }

    @Test fun `failing built in search does not cancel addon results`() = runTest {
        val source = MutableStateFlow(UsenetSourceConfiguration(enabled = true,
            providers = listOf(UsenetProvider(name = "News", host = "news.test")),
            indexers = listOf(UsenetIndexer(name = "Indexer", apiUrl = "https://indexer.test/api"))))
        val harness = newHarness(emptyList(), source, flow { throw IllegalStateException("secret-api-key") })
        val success = harness.repository.getStreamsFromAllAddons("movie", "tt123", null, null).toList()
            .last() as NetworkResult.Success
        assertEquals(listOf("Fast Addon"), success.data.map { it.addonName })
    }

    @Test fun `an empty built in search is reported answered with one more delivery`() = runBlocking {
        val source = MutableStateFlow(UsenetSourceConfiguration(enabled = true,
            providers = listOf(UsenetProvider(name = "News", host = "news.test")),
            indexers = listOf(UsenetIndexer(name = "Indexer", apiUrl = "https://indexer.test/api"))))
        val gate = CompletableDeferred<Unit>()
        val harness = newHarness(emptyList(), source, flow<BuiltInUsenetResult> { gate.await() })
        val answered = mutableListOf<Boolean>()
        withTimeout(2_000) {
            harness.repository.getStreamsFromAllAddons("movie", "tt123", null, null).collect { result ->
                if (result is NetworkResult.Success) {
                    answered += harness.repository.builtInUsenetAnswered("movie", "tt123", null, null, 0L)
                    gate.complete(Unit)
                }
            }
        }
        assertEquals(false, answered.first())
        assertEquals(true, answered.last())
        assertTrue(answered.size >= 2)
    }

    @Test fun `a title with no built in search yet has not answered`() = runTest {
        val source = MutableStateFlow(UsenetSourceConfiguration(enabled = true,
            providers = listOf(UsenetProvider(name = "News", host = "news.test")),
            indexers = listOf(UsenetIndexer(name = "Indexer", apiUrl = "https://indexer.test/api"))))
        val harness = newHarness(emptyList(), source, flow<BuiltInUsenetResult> { })
        assertFalse(harness.repository.builtInUsenetAnswered("movie", "tt123", null, null, 0L))
    }

    @Test fun `changing native ranking preserves addon NZB and media server stream order`() = runTest {
        val custom = StreamRankingProfile(preferredLanguages = listOf("nl"), topPerBucket = 0,
            sort = listOf(StreamRankingSort(StreamRankingKey.LANGUAGE)), rules = listOf(
                StreamRankingRule("Native results only", action = StreamRankingAction.REQUIRE,
                    conditions = listOf(StreamRankingCondition(StreamRankingField.TITLE, StreamRankingOperator.CONTAINS, "Native")))))
        val source = MutableStateFlow(UsenetSourceConfiguration(enabled = true,
            providers = listOf(UsenetProvider(name = "News", host = "news.test")),
            indexers = listOf(UsenetIndexer(name = "Indexer", apiUrl = "https://indexer.test/api")),
            ranking = StreamRankingSettings(StreamRankingPreset.CUSTOM, custom)))
        val high = UsenetRelease("Native.2160p.BluRay.REMUX.English-FraMeSToR", "https://indexer.test/high")
        val low = UsenetRelease("Native.1080p.WEB-DL.Dutch-Other", "https://indexer.test/low")
        fun serverStream(title: String) = Stream(name = title, title = title, description = null,
            url = "https://server.test/$title", ytId = null, infoHash = null, fileIdx = null, externalUrl = null,
            behaviorHints = null, addonName = "Server", addonLogo = null)
        val serverStreams = listOf(serverStream("720p"), serverStream("2160p"))
        val nativeResults = flow {
            val streams = NewznabProtocol.arrange(listOf(high, low), source.value).mapIndexed { rank, release ->
                serverStream(release.title).copy(addonName = BuiltInUsenetService.GROUP_NAME, url = null,
                    nzbUrl = release.nzbUrl, builtInUsenetRank = rank)
            }
            emit(BuiltInUsenetResult(groups = listOf(AddonStreams(BuiltInUsenetService.GROUP_NAME, null, streams))))
        }
        val harness = newHarness(emptyList(), source, nativeResults,
            serverSources = listOf(ServerStreamSource("Server", preferred = false) { serverStreams }))
        // Even addon-provided NZBs stay in the addon's order; only the native source is ranked.
        coEvery { harness.api.getStreams(any()) } returns Response.success(StreamResponseDto(streams = listOf(
            StreamDto(name = "Addon 720p", nzbUrl = "https://addon.test/low"),
            StreamDto(name = "Addon 2160p", nzbUrl = "https://addon.test/high"))))
        suspend fun load() = (harness.repository.getStreamsFromAllAddons("movie", "tt123", null, null)
            .toList().last() as NetworkResult.Success).data
        val before = load()
        assertEquals(listOf(low.title, high.title), before.single { it.addonName == BuiltInUsenetService.GROUP_NAME }.streams.map { it.title })
        source.value = source.value.copy(ranking = StreamRankingSettings(StreamRankingPreset.BEST_QUALITY))
        val after = load()
        assertEquals(listOf(high.title, low.title), after.single { it.addonName == BuiltInUsenetService.GROUP_NAME }.streams.map { it.title })
        for (groups in listOf(before, after)) {
            assertEquals(serverStreams, groups.single { it.addonName == "Server" }.streams)
            assertEquals(listOf("Addon 720p", "Addon 2160p"), groups.single { it.addonName == "Fast Addon" }.streams.map { it.name })
        }
        assertEquals(before.single { it.addonName == "Fast Addon" }, after.single { it.addonName == "Fast Addon" })
    }

    @Test
    fun `plugin continuation does not query addons`() = runTest {
        val scraper = compatibleScraper()
        val harness = newHarness(listOf(scraper))
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        every {
            harness.pluginManager.executeScrapersStreaming(
                "123",
                "movie",
                null,
                null,
                "local-plugin-plugin",
                true,
                any()
            )
        } returns flowOf(
            scraper to listOf(
                LocalScraperResult(
                    title = "Episode",
                    url = "https://stream.example/ep.m3u8"
                )
            )
        )

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie",
            videoId = "tt1341338",
            season = null,
            episode = null,
            priorityBingeGroup = "local-plugin-plugin",
            preferredPluginOnly = true,
            continuePluginOnly = true
        ).toList()

        val groups = (results.last() as NetworkResult.Success).data
        assertEquals(listOf("Plugin"), groups.map { it.addonName })
        coVerify(exactly = 0) { harness.api.getStreams(any()) }
    }

    @Test
    fun `stopping next-episode plugin searches cancels a running continuation`() = runBlocking {
        val scraper = compatibleScraper()
        val harness = newHarness(listOf(scraper))
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        every {
            harness.pluginManager.executeScrapersStreaming("123", "movie", null, null, "local-plugin-plugin", true, any())
        } returns flow {
            started.complete(Unit)
            try {
                CompletableDeferred<Unit>().await()
            } catch (error: CancellationException) {
                cancelled.complete(Unit)
                throw error
            }
        }

        val collector = launch(Dispatchers.IO) {
            harness.repository.getStreamsFromAllAddons(
                type = "movie",
                videoId = "tt1341338",
                season = null,
                episode = null,
                priorityBingeGroup = "local-plugin-plugin",
                preferredPluginOnly = true,
                continuePluginOnly = true
            ).collect { }
        }
        withTimeout(5_000) { started.await() }

        harness.repository.stopNextEpisodePluginSearches()

        withTimeout(5_000) { cancelled.await() }
        withTimeout(5_000) { collector.join() }
    }

    @Test
    fun `a binge group priority alone reuses the finished search`() = runTest {
        val harness = newHarness(emptyList())

        harness.repository.getStreamsFromAllAddons(
            type = "movie", videoId = "tt1341338", season = null, episode = null
        ).toList()
        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie",
            videoId = "tt1341338",
            season = null,
            episode = null,
            priorityBingeGroup = "addon-release-group"
        ).toList()

        val groups = (results.last() as NetworkResult.Success).data
        assertEquals(listOf("Fast Addon"), groups.map { it.addonName })
        coVerify(exactly = 1) { harness.api.getStreams(any()) }
    }

    @Test
    fun `a full search does not reuse a plugin continuation`() = runTest {
        val scraper = compatibleScraper()
        val harness = newHarness(listOf(scraper))
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        every {
            harness.pluginManager.executeScrapersStreaming("123", "movie", null, null, "local-plugin-plugin", any(), any())
        } returns flowOf(
            scraper to listOf(
                LocalScraperResult(
                    title = "Episode",
                    url = "https://stream.example/ep.m3u8"
                )
            )
        )

        harness.repository.getStreamsFromAllAddons(
            type = "movie",
            videoId = "tt1341338",
            season = null,
            episode = null,
            priorityBingeGroup = "local-plugin-plugin",
            preferredPluginOnly = true,
            continuePluginOnly = true
        ).toList()
        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie",
            videoId = "tt1341338",
            season = null,
            episode = null,
            priorityBingeGroup = "local-plugin-plugin"
        ).toList()

        val groups = (results.last() as NetworkResult.Success).data
        assertEquals(setOf("Fast Addon", "Plugin"), groups.map { it.addonName }.toSet())
        coVerify(exactly = 1) { harness.api.getStreams(any()) }
    }

    @Test
    fun `slow plugins are stopped at the time limit and earlier results stay`() = runTest {
        val fast = compatibleScraper().copy(id = "fast", name = "Fast provider")
        val slow = compatibleScraper().copy(id = "slow", name = "Slow provider")
        val harness = newHarness(listOf(fast, slow))
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        every {
            harness.pluginManager.executeScrapersStreaming("123", "movie", null, null, null, false, any())
        } returns flow {
            emit(fast to listOf(LocalScraperResult(title = "Fast", url = "https://stream.example/fast.m3u8")))
            delay((PlayerSettings.DEFAULT_PLUGIN_SEARCH_TIMEOUT_SECONDS + 5) * 1_000L)
            emit(slow to listOf(LocalScraperResult(title = "Slow", url = "https://stream.example/slow.m3u8")))
        }

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie", videoId = "tt1341338", season = null, episode = null
        ).toList()
        val names = (results.last() as NetworkResult.Success).data.map { it.addonName }
        assertEquals(setOf("Fast Addon", "Fast provider"), names.toSet())
    }

    @Test
    fun `plugin streams carry the provider logo`() = runTest {
        assertPluginLogos(groupByRepository = false)
    }

    @Test
    fun `grouped plugin streams keep each provider logo on the row`() = runTest {
        assertPluginLogos(groupByRepository = true)
    }

    private suspend fun assertPluginLogos(groupByRepository: Boolean) {
        val scraper = compatibleScraper().copy(logo = PLUGIN_LOGO)
        val harness = newHarness(listOf(scraper))
        every { harness.pluginManager.groupStreamsByRepository } returns flowOf(groupByRepository)
        every { harness.pluginManager.repositories } returns flowOf(
            listOf(PluginRepository(id = "repo", name = "Repository", url = "https://repo.example"))
        )
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        every {
            harness.pluginManager.executeScrapersStreaming("123", "movie", null, null, null, false, any())
        } returns flowOf(scraper to listOf(LocalScraperResult(title = "Movie", url = "https://stream.example/m.m3u8")))

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie", videoId = "tt1341338", season = null, episode = null
        ).toList()
        val group = (results.last() as NetworkResult.Success).data.single { it.addonName != "Fast Addon" }
        assertEquals(if (groupByRepository) null else PLUGIN_LOGO, group.addonLogo)
        assertEquals(listOf(PLUGIN_LOGO), group.streams.map { it.addonLogo })
    }

    @Test
    fun `plugins are told to hand over their links before the search limit`() = runTest {
        val harness = newHarness(listOf(compatibleScraper()))
        val limit = slot<Long>()
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        every {
            harness.pluginManager.executeScrapersStreaming("123", "movie", null, null, null, false, capture(limit))
        } returns flowOf()

        harness.repository.getStreamsFromAllAddons(
            type = "movie", videoId = "tt1341338", season = null, episode = null
        ).toList()
        assertEquals(PlayerSettings.DEFAULT_PLUGIN_SEARCH_TIMEOUT_SECONDS * 1_000L - 1_500L, limit.captured)
    }

    @Test
    fun `the icon size placeholder is filled in`() = runTest {
        val scraper = compatibleScraper().copy(logo = "https://icons.example/?domain=a&sz=%size%")
        val harness = newHarness(listOf(scraper))
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        every {
            harness.pluginManager.executeScrapersStreaming("123", "movie", null, null, null, false, any())
        } returns flowOf(scraper to listOf(LocalScraperResult(title = "Movie", url = "https://stream.example/m.m3u8")))

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie", videoId = "tt1341338", season = null, episode = null
        ).toList()
        val group = (results.last() as NetworkResult.Success).data.single { it.addonName != "Fast Addon" }
        assertEquals("https://icons.example/?domain=a&sz=128", group.addonLogo)
        assertEquals(listOf("https://icons.example/?domain=a&sz=128"), group.streams.map { it.addonLogo })
    }

    @Test
    fun `repository grouping preserves each plugin provider name`() = runTest {
        assertPluginProviderNames(groupByRepository = true)
    }

    @Test
    fun `ungrouped plugins retain their existing group names`() = runTest {
        assertPluginProviderNames(groupByRepository = false)
    }

    private suspend fun assertPluginProviderNames(groupByRepository: Boolean) {
        val scrapers = listOf(
            compatibleScraper().copy(id = "first", name = "First provider", logo = ADDON_LOGO),
            compatibleScraper().copy(id = "second", name = "Second provider")
        )
        val harness = newHarness(scrapers)
        every { harness.pluginManager.groupStreamsByRepository } returns flowOf(groupByRepository)
        every { harness.pluginManager.repositories } returns flowOf(
            listOf(PluginRepository(id = "repo", name = "Repository", url = "https://repo.example"))
        )
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        every {
            harness.pluginManager.executeScrapersStreaming("123", "movie", null, null, null, false, any())
        } returns
            flowOf(*scrapers.map { scraper ->
                scraper to listOf(LocalScraperResult(
                    title = "Shared title",
                    url = "https://stream.example/${scraper.id}.m3u8"
                ))
            }.toTypedArray())

        val results = harness.repository.getStreamsFromAllAddons(
            type = "movie", videoId = "tt1341338", season = null, episode = null
        ).toList()
        val groups = (results.last() as NetworkResult.Success).data
        val pluginGroups = groups.filter { it.addonName != "Fast Addon" }
        assertEquals(
            if (groupByRepository) listOf("Repository") else scrapers.map { it.name },
            pluginGroups.map { it.addonName }
        )
        val streams = pluginGroups.flatMap { it.streams }
        assertEquals(scrapers.map { it.name }, streams.map { it.pluginSourceName })
        assertEquals(listOf(ADDON_LOGO, null), streams.map { it.addonLogo })
        assertEquals(scrapers.map { pluginBingeGroup(scraperId = it.id, url = "https://stream.example/" + it.id + ".m3u8", title = "Shared title") }, streams.map { it.behaviorHints?.bingeGroup })
        assertEquals(listOf("Shared title", "Shared title"), streams.map { it.title })
        assertTrue(streams.all { stream ->
            stream.addonName == if (groupByRepository) "Repository" else stream.pluginSourceName
        })
        assertTrue(groups.single { it.addonName == "Fast Addon" }.streams.all { it.pluginSourceName == null })
    }

    @Test
    fun `a server title shows the server copy while the add-on id lookup is pending`() = runBlocking {
        val lookup = CompletableDeferred<String?>()
        val harness = newHarness(emptyList(), serverStreams = serverTitleStreams { lookup.await() })

        val firstNames = mutableListOf<String>()
        val all = withTimeout(2_000) {
            harness.repository.getStreamsFromAllAddons(
                type = "movie",
                videoId = SERVER_ID,
                season = null,
                episode = null
            ).first { result ->
                if (result is NetworkResult.Success && result.data.isNotEmpty() && !lookup.isCompleted) {
                    firstNames += result.data.map { it.addonName }
                    coVerify(exactly = 0) { harness.api.getStreams(any()) }
                    lookup.complete("tt1341338")
                }
                result is NetworkResult.Success && result.data.size == 2
            }
        }
        assertEquals(listOf("Box"), firstNames)
        assertEquals(setOf("Box", "Fast Addon"), (all as NetworkResult.Success).data.map { it.addonName }.toSet())
        val url = slot<String>()
        coVerify(exactly = 1) { harness.api.getStreams(capture(url)) }
        assertTrue(url.captured.contains("/stream/movie/tt1341338.json"))
    }

    @Test
    fun `a server title with no add-on id asks only the server`() = runBlocking {
        val harness = newHarness(emptyList(), serverStreams = serverTitleStreams { null })

        val result = withTimeout(1_000) {
            harness.repository.getStreamsForPrefetch("movie", SERVER_ID, null, null)
                .toList()
                .last { it is NetworkResult.Success }
        }
        assertEquals(listOf("Box"), (result as NetworkResult.Success).data.map { it.addonName })
        coVerify(exactly = 0) { harness.api.getStreams(any()) }
    }

    @Test
    fun `the count takes in every source asked, a failing one too`() = runBlocking {
        val harness = newHarness(emptyList(), addons = listOf(compatibleAddon(), failingAddon()), health = emptyMap())

        withTimeout(2_000) { harness.repository.getStreamsForPrefetch("movie", "tt1341338", null, null).toList() }

        val progress = harness.repository.searchProgress.value
        assertEquals("tt1341338", progress?.videoId)
        assertEquals(2, progress?.asked)
        assertEquals(2, progress?.answered)
    }

    @Test
    fun `a search before Play leaves out an add-on that keeps failing and reports it`() = runBlocking {
        val harness = newHarness(emptyList(), addons = listOf(compatibleAddon(), failingAddon()),
            health = mapOf(failingKey() to failingRecord()))
        val reported = mutableListOf<SkippedAddon>()

        val result = withTimeout(2_000) {
            harness.repository.getStreamsForPrefetch("movie", "tt1341338", null, null) { reported += it }
                .toList()
                .last { it is NetworkResult.Success }
        }

        assertEquals(listOf("Fast Addon"), (result as NetworkResult.Success).data.map { it.addonName })
        assertEquals(listOf(SkippedAddon("The Tavern", FAILING_URL)), reported)
        coVerify(exactly = 0) { harness.api.getStreams(match { it.startsWith(FAILING_URL) }) }
    }

    @Test
    fun `opening the source list still asks the failing add-on`() = runBlocking {
        val harness = newHarness(emptyList(), addons = listOf(compatibleAddon(), failingAddon()),
            health = mapOf(failingKey() to failingRecord()))

        val result = withTimeout(2_000) {
            harness.repository.getStreamsFromAllAddons("movie", "tt1341338", null, null)
                .toList()
                .last { it is NetworkResult.Success }
        }

        assertEquals(setOf("Fast Addon", "The Tavern"), (result as NetworkResult.Success).data.map { it.addonName }.toSet())
        coVerify(exactly = 1) { harness.api.getStreams(match { it.startsWith(FAILING_URL) }) }
    }

    @Test
    fun `only failing add-ons left means none is left out`() = runBlocking {
        val harness = newHarness(emptyList(), addons = listOf(failingAddon()),
            health = mapOf(failingKey() to failingRecord()))
        val reported = mutableListOf<SkippedAddon>()

        val result = withTimeout(2_000) {
            harness.repository.getStreamsForPrefetch("movie", "tt1341338", null, null) { reported += it }
                .toList()
                .last { it is NetworkResult.Success }
        }

        assertEquals(listOf("The Tavern"), (result as NetworkResult.Success).data.map { it.addonName })
        assertTrue(reported.isEmpty())
    }

    @Test
    fun `with add-on health off nothing is left out`() = runBlocking {
        val harness = newHarness(emptyList(), addons = listOf(compatibleAddon(), failingAddon()), health = emptyMap())
        val reported = mutableListOf<SkippedAddon>()

        val result = withTimeout(2_000) {
            harness.repository.getStreamsForPrefetch("movie", "tt1341338", null, null) { reported += it }
                .toList()
                .last { it is NetworkResult.Success }
        }

        assertEquals(setOf("Fast Addon", "The Tavern"), (result as NetworkResult.Success).data.map { it.addonName }.toSet())
        assertTrue(reported.isEmpty())
    }

    @Test
    fun `a fill asks only the add-ons it names`() = runBlocking {
        val harness = newHarness(listOf(compatibleScraper()), addons = listOf(compatibleAddon(), failingAddon()))

        val result = withTimeout(2_000) {
            harness.repository.getStreamsFromAddons("movie", "tt1341338", null, null, listOf(FAILING_URL))
                .toList()
                .last { it is NetworkResult.Success }
        }

        assertEquals(listOf("The Tavern"), (result as NetworkResult.Success).data.map { it.addonName })
        coVerify(exactly = 1) { harness.api.getStreams(any()) }
        coVerify(exactly = 0) { harness.tmdbService.ensureTmdbId(any(), any()) }
    }

    @Test
    fun `a server slower than the wait ends the search on time and its links follow`() = runBlocking {
        val answer = CompletableDeferred<List<Stream>>()
        val harness = newHarness(emptyList(), serverSources = listOf(ServerStreamSource("Box", preferred = false) { answer.await() }))
        harness.repository.serverSourceWaitMs = 100

        val results = withTimeout(5_000) { harness.repository.getStreamsFromAllAddons("movie", "tt1341338", null, null).toList() }
        assertEquals(listOf("Fast Addon"), (results.last() as NetworkResult.Success).data.map { it.addonName })

        answer.complete(listOf(serverLink()))
        val late = withTimeout(5_000) { harness.repository.lateServerStreams("movie", "tt1341338", null, null).first() }
        assertEquals(listOf("Box"), late.map { it.addonName })
        assertEquals(1, late.single().streams.size)
    }

    @Test
    fun `a server still looking the title up is asked again after the search`() = runBlocking {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val harness = newHarness(emptyList(), serverSources = listOf(ServerStreamSource("Box", preferred = false) {
            if (asked.incrementAndGet() < 3) throw ServerException(ServerFailure.INCOMPLETE)
            listOf(serverLink())
        }))

        val results = withTimeout(5_000) { harness.repository.getStreamsFromAllAddons("movie", "tt1341338", null, null).toList() }
        assertEquals(listOf("Fast Addon"), (results.last() as NetworkResult.Success).data.map { it.addonName })

        val late = withTimeout(5_000) { harness.repository.lateServerStreams("movie", "tt1341338", null, null).first() }
        assertEquals(listOf("Box"), late.map { it.addonName })
        assertEquals(3, asked.get())
    }

    @Test
    fun `a profile change ends the wait, the new profile's server is not asked`() = runBlocking {
        val profile = MutableStateFlow(1)
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val harness = newHarness(emptyList(), activeProfile = profile, serverSources = listOf(ServerStreamSource("Box", preferred = false) {
            if (asked.incrementAndGet() == 1) throw ServerException(ServerFailure.INCOMPLETE)
            listOf(serverLink())
        }))

        withTimeout(5_000) { harness.repository.getStreamsFromAllAddons("movie", "tt1341338", null, null).toList() }
        profile.value = 2
        delay(1_200)
        assertEquals(1, asked.get())
        profile.value = 1
        assertNull(withTimeoutOrNull(200) { harness.repository.lateServerStreams("movie", "tt1341338", null, null).first() })
    }

    @Test
    fun `links that arrive after a profile change are kept for nobody`() = runBlocking {
        val profile = MutableStateFlow(1)
        val answer = CompletableDeferred<List<Stream>>()
        val harness = newHarness(emptyList(), activeProfile = profile,
            serverSources = listOf(ServerStreamSource("Box", preferred = false) { answer.await() }))
        harness.repository.serverSourceWaitMs = 100

        withTimeout(5_000) { harness.repository.getStreamsFromAllAddons("movie", "tt1341338", null, null).toList() }
        profile.value = 2
        answer.complete(listOf(serverLink()))
        delay(300)
        for (id in listOf(2, 1)) {
            profile.value = id
            assertNull(withTimeoutOrNull(200) { harness.repository.lateServerStreams("movie", "tt1341338", null, null).first() })
        }
    }

    @Test
    fun `a server that refuses is not asked again`() = runBlocking {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val harness = newHarness(emptyList(), serverSources = listOf(ServerStreamSource("Box", preferred = false) {
            asked.incrementAndGet()
            throw ServerException(ServerFailure.AUTH_REQUIRED)
        }))

        withTimeout(5_000) { harness.repository.getStreamsFromAllAddons("movie", "tt1341338", null, null).toList() }
        delay(800)
        assertEquals(1, asked.get())
    }

    @Test
    fun `a search still open for its plugins takes a late server itself`() = runBlocking {
        val answer = CompletableDeferred<List<Stream>>()
        val harness = newHarness(listOf(compatibleScraper()),
            serverSources = listOf(ServerStreamSource("Box", preferred = false) { answer.await() }))
        harness.repository.serverSourceWaitMs = 100
        coEvery { harness.tmdbService.ensureTmdbId("tt1341338", "movie") } returns "123"
        harness.repository.setLocalPluginSearchPaused(true)

        val result = withTimeout(5_000) {
            harness.repository.getStreamsFromAllAddons("movie", "tt1341338", null, null).first {
                if (harness.repository.sourcesAnsweredExceptPlugins("movie", "tt1341338", null, null)) answer.complete(listOf(serverLink()))
                it is NetworkResult.Success && it.data.any { group -> group.addonName == "Box" }
            }
        }
        assertEquals(setOf("Fast Addon", "Box"), (result as NetworkResult.Success).data.map { it.addonName }.toSet())
    }

    private fun serverLink() = Stream(
        name = "Box", title = null, description = null, url = null, ytId = null, infoHash = null, fileIdx = null,
        externalUrl = null, behaviorHints = null, addonName = "Box", addonLogo = null,
        serverTarget = ServerPlaybackTarget(ServerItemRef("c1", "m1"), "ms1")
    )

    private fun failingAddon(): Addon = compatibleAddon().copy(id = "tavern", name = "The Tavern", displayName = "The Tavern", baseUrl = FAILING_URL)

    private fun failingKey(): String = AddonHealthStore.addonKey(canonicalizeAddonUrl(FAILING_URL))

    private fun failingRecord(): HealthRecord {
        var record = HealthRecord()
        val now = System.currentTimeMillis()
        repeat(3) { i ->
            record = AddonHealthModel.applySample(record, HealthSample(now - 3 + i, HealthOutcome.FAILURE, 12_600L, 504))
        }
        return record
    }

    private fun serverTitleStreams(lookup: suspend () -> String?): ServerStreams = mockk {
        every { isNativeRequest(SERVER_ID) } returns true
        every { revision } returns 0
        every { sources(any(), any(), any(), any(), any(), any()) } returns listOf(
            ServerStreamSource("Box", preferred = true) {
                listOf(
                    Stream(
                        name = "Box · 2160p", title = null, description = null, url = null, ytId = null, infoHash = null,
                        fileIdx = null, externalUrl = null, behaviorHints = null, addonName = "Box", addonLogo = null,
                        serverTarget = ServerPlaybackTarget(ServerItemRef("c1", "m1"), "ms1")
                    )
                )
            }
        )
        every { logSkippedSources(any(), any(), any(), any()) } returns Unit
        coEvery { addonVideoId("movie", SERVER_ID, null, null) } coAnswers { lookup() }
    }

    private fun newHarness(enabledScrapers: List<ScraperInfo>,
        sources: MutableStateFlow<UsenetSourceConfiguration> = MutableStateFlow(UsenetSourceConfiguration()),
        usenetResults: Flow<BuiltInUsenetResult> = emptyFlow(),
        addons: List<Addon> = listOf(compatibleAddon()),
        serverSources: List<ServerStreamSource> = emptyList(),
        serverStreams: ServerStreams = mockk {
            every { isNativeRequest(any()) } returns false
            every { revision } returns 0
            every { sources(any(), any(), any(), any(), any(), any()) } returns serverSources
            every { logSkippedSources(any(), any(), any(), any()) } returns Unit
        },
        health: Map<String, HealthRecord> = emptyMap(),
        activeProfile: MutableStateFlow<Int> = MutableStateFlow(1)
    ): Harness {
        val addon = compatibleAddon()
        val api = mockk<AddonApi>()
        coEvery { api.getStreams(any()) } returns Response.success(
            StreamResponseDto(
                streams = listOf(
                    StreamDto(
                        name = "Fast Stream",
                        url = "https://stream.example/video.m3u8"
                    )
                )
            )
        )

        val addonRepository = mockk<AddonRepository>()
        every { addonRepository.getInstalledAddons() } returns flowOf(addons)
        coEvery { addonRepository.fetchAddon(addon.baseUrl) } returns NetworkResult.Success(addon)

        val pluginManager = mockk<PluginManager>(relaxed = true)
        every { pluginManager.enabledScrapers } returns flowOf(enabledScrapers)
        every { pluginManager.pluginsEnabled } returns flowOf(enabledScrapers.isNotEmpty())
        every { pluginManager.groupStreamsByRepository } returns flowOf(false)
        every { pluginManager.repositories } returns flowOf(emptyList())

        val profileManager = mockk<ProfileManager>(relaxed = true)
        every { profileManager.activeProfileId } returns activeProfile

        val tmdbService = mockk<TmdbService>(relaxed = true)
        val debridSettingsDataStore = mockk<DebridSettingsDataStore>()
        every { debridSettingsDataStore.settings } returns flowOf(DebridSettings())
        val presentation = mockk<DebridStreamPresentation>()
        every { presentation.apply(any(), any<DebridSettings>(), any(), any()) } answers {
            firstArg<List<AddonStreams>>()
        }
        val availability = mockk<LocalDebridAvailabilityService>()
        coEvery { availability.markChecking(any()) } coAnswers {
            firstArg<List<AddonStreams>>()
        }
        coEvery { availability.annotateCachedAvailability(any()) } coAnswers {
            firstArg<List<AddonStreams>>()
        }

        return Harness(
            repository = StreamRepositoryImpl(
                context = mockk<Context>(relaxed = true),
                api = api,
                addonRepository = addonRepository,
                pluginManager = pluginManager,
                profileManager = profileManager,
                debridSettingsDataStore = debridSettingsDataStore,
                tmdbService = tmdbService,
                debridStreamPresentation = presentation,
                localDebridAvailabilityService = availability,
                healthStore = mockk<AddonHealthStore>(relaxed = true) {
                    coEvery { snapshot() } returns health
                },
                usenetSourceSettings = mockk<UsenetSourceSettings> {
                    every { available } returns true
                    every { read(any()) } answers { sources.value }
                },
                builtInUsenetService = dagger.Lazy {
                    mockk<BuiltInUsenetService> {
                        every { search(any(), any(), any(), any(), any(), any(), any()) } returns usenetResults
                    }
                },
                serverStreams = serverStreams,
                playerSettingsDataStore = mockk {
                    every { playerSettings } returns flowOf(com.nuvio.tv.data.local.PlayerSettings())
                }
            ),
            api = api,
            tmdbService = tmdbService,
            addonRepository = addonRepository,
            pluginManager = pluginManager
        )
    }

    private fun compatibleAddon(): Addon = Addon(
        id = "fast-addon",
        name = "Fast Addon",
        version = "1.0.0",
        description = null,
        logo = ADDON_LOGO,
        baseUrl = "https://addon.example",
        catalogs = emptyList(),
        types = emptyList(),
        resources = listOf(
            AddonResource(
                name = "stream",
                types = listOf("movie"),
                idPrefixes = listOf("tt")
            )
        )
    )

    private fun compatibleScraper(): ScraperInfo = ScraperInfo(
        id = "plugin",
        name = "Plugin",
        description = "",
        version = "1.0.0",
        filename = "plugin.js",
        supportedTypes = listOf("movie"),
        enabled = true,
        manifestEnabled = true,
        logo = null,
        contentLanguage = emptyList(),
        repositoryId = "repo",
        formats = null,
        type = RepositoryType.NUVIO_JS
    )

    private companion object {
        const val ADDON_LOGO = "https://addon.example/logo.png"
        const val PLUGIN_LOGO = "https://repo.example/icon.png"
        const val SERVER_ID = "srv1:c1:m1"
        const val FAILING_URL = "https://tavern.example"
    }

    private data class Harness(
        val repository: StreamRepositoryImpl,
        val api: AddonApi,
        val tmdbService: TmdbService,
        val addonRepository: AddonRepository,
        val pluginManager: PluginManager
    )
}
