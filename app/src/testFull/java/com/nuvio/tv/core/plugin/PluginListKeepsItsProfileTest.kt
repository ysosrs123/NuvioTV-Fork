package com.nuvio.tv.core.plugin

import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.data.local.PluginSyncProfile
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.RepositoryType
import com.nuvio.tv.domain.model.ScraperInfo
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PluginListKeepsItsProfileTest {

    private val server = MockWebServer()
    private val list = MutableStateFlow(emptyList<ScraperInfo>())
    private val savedFor = mutableListOf<Int?>()
    private val downloading = CompletableDeferred<Unit>()
    private val downloaded = CompletableDeferred<Unit>()
    @Volatile private var owner = 1

    private val dataStore = mockk<PluginDataStore>(relaxed = true) {
        every { scrapers } returns list
        every { activeListOwnerId() } answers { owner }
        every { writableProfileId() } answers { owner }
        coEvery { saveScrapers(any()) } answers {
            savedFor += PluginSyncProfile.current()
            list.value = firstArg()
        }
        coEvery { saveScraperCode(any(), any()) } coAnswers {
            downloading.complete(Unit)
            downloaded.await()
        }
    }

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.shutdown()

    @Test
    fun `a profile switch during a download saves for the profile the refresh began with and ends the round`() = runBlocking {
        answerOneRepository()
        list.value = listOf(scraper("one"))
        every { dataStore.repositories } returns flowOf(listOf(repo("one"), repo("two")))

        val refresh = launch { manager().refreshAllRepositories() }
        withTimeout(5_000) { downloading.await() }
        owner = 2
        downloaded.complete(Unit)
        withTimeout(5_000) { refresh.join() }

        assertTrue(savedFor.isNotEmpty())
        assertEquals(setOf<Int?>(1), savedFor.toSet())
        assertEquals("the second repository is not asked", 3, server.requestCount)
    }

    @Test
    fun `providers chosen during a refresh are kept, also when the page closes meanwhile`() = runBlocking {
        answerOneRepository()
        list.value = listOf(scraper("one", enabled = true), scraper("other", enabled = false))
        every { dataStore.repositories } returns flowOf(listOf(repo("one")))
        val manager = manager()

        val refresh = launch { manager.refreshRepository("one") }
        withTimeout(5_000) { downloading.await() }
        val choice = launch(start = CoroutineStart.UNDISPATCHED) { manager.setProvidersForRepo("other", setOf("other:scraper")) }
        choice.cancel()
        downloaded.complete(Unit)
        withTimeout(5_000) { joinAll(refresh, choice) }

        assertTrue(list.value.single { it.id == "other:scraper" }.enabled)
        assertTrue(list.value.single { it.id == "one:scraper" }.enabled)
    }

    @Test
    fun `a profile that borrows the main profile's plugins changes nothing in them`() = runBlocking {
        list.value = listOf(scraper("one", enabled = true))
        every { dataStore.writableProfileId() } returns null

        manager().toggleScraper("one:scraper", enabled = false)

        assertTrue(savedFor.isEmpty())
    }

    private fun answerOneRepository() {
        val code = "module.exports = {}"
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"name":"Repo","version":"2","scrapers":[{"id":"scraper","name":"Scraper","version":"2","filename":"scraper.js"}]}"""
            )
        )
        server.enqueue(MockResponse().setHeader("Content-Length", code.toByteArray().size))
        server.enqueue(MockResponse().setBody(code))
    }

    private fun manager() = PluginManager(
        dataStore = dataStore,
        runtime = mockk(relaxed = true),
        pluginSyncService = mockk(relaxed = true),
        authManager = mockk(relaxed = true),
        externalRepoParser = mockk(relaxed = true),
        externalExtensionLoader = mockk(relaxed = true),
        externalExtensionRunner = mockk(relaxed = true),
    )

    private fun repo(id: String) = PluginRepository(id = id, name = id, url = server.url("/manifest.json").toString(), scraperCount = 2)

    private fun scraper(repositoryId: String, enabled: Boolean = true) = ScraperInfo(
        id = "$repositoryId:scraper",
        name = "Scraper",
        description = "",
        version = "1",
        filename = "scraper.js",
        supportedTypes = listOf("movie"),
        enabled = enabled,
        manifestEnabled = true,
        logo = null,
        contentLanguage = emptyList(),
        repositoryId = repositoryId,
        formats = null,
        type = RepositoryType.NUVIO_JS,
    )
}
