package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.LibraryEntry
import com.nuvio.tv.domain.model.TmdbSettings
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LibraryLanguageFillTest {
    private class FakeStore(initial: Map<String, LibraryTitleNames> = emptyMap()) : LibraryTitleStore {
        val entries = initial.toMutableMap()
        override var isLoaded = false
        override suspend fun load() {
            isLoaded = true
        }
        override fun get(key: String) = entries[key]
        override fun due(key: String) = key !in entries
        override fun put(key: String, names: LibraryTitleNames) {
            entries[key] = names
        }
    }

    private class CountingLookup(
        private val answer: suspend (LibraryGenreTarget) -> LibraryTitleNames? = {
            LibraryTitleNames("El padrino", "https://image.tmdb.org/t/p/w500/es.jpg")
        }
    ) : LibraryTitleLookup {
        val calls = mutableListOf<Pair<LibraryGenreTarget, String>>()
        override suspend fun names(target: LibraryGenreTarget, language: String): LibraryTitleNames? {
            calls += target to language
            return answer(target)
        }
    }

    private fun TestScope.languageFill(
        lookup: LibraryTitleLookup,
        store: LibraryTitleStore,
        language: String = "es-ES",
        enabled: Boolean = true
    ) = LibraryLanguageFill(
        lookup, store, flowOf(LibraryLanguageFillSettings(language, enabled)),
        StandardTestDispatcher(testScheduler), now = { testScheduler.currentTime }
    ).also { it.setScreenVisible(true) }

    private fun entry(
        id: String,
        provider: String? = "simkl",
        tmdb: Int? = null,
        imdb: String? = null,
        type: String = "movie",
        poster: String? = "https://simkl/poster.jpg",
        genres: List<String> = listOf("Drama")
    ) = LibraryEntry(
        id = id, type = type, name = "The Godfather", poster = poster, background = null, logo = null, description = null,
        releaseInfo = null, imdbRating = null, genres = genres, addonBaseUrl = null, imdbId = imdb, tmdbId = tmdb,
        trackingProviderId = provider
    )

    @Test
    fun `every tracker's titles get the name and poster in the chosen language, local ones stay`() = runTest {
        val lookup = CountingLookup()
        val entries = listOf(
            entry("tmdb:1", provider = "simkl", tmdb = 1),
            entry("tt2", provider = "trakt", imdb = "tt2", type = "series"),
            entry("tmdb:3", provider = "mdblist", tmdb = 3),
            entry("tmdb:4", provider = "wetrakr", tmdb = 4),
            entry("tmdb:5", provider = null, tmdb = 5),
            entry("kitsu:6", provider = "simkl")
        )
        val result = languageFill(lookup, FakeStore()).fill(flowOf(entries)).last()
        for (i in 0..3) {
            assertEquals("El padrino", result[i].name)
            assertEquals("https://image.tmdb.org/t/p/w500/es.jpg", result[i].poster)
            assertEquals("https://simkl/poster.jpg", result[i].rawPosterUrl)
            assertEquals(listOf("Drama"), result[i].genres)
        }
        assertEquals(entries[4], result[4])
        assertEquals(entries[5], result[5])
        assertEquals(4, lookup.calls.size)
        assertTrue(lookup.calls.all { it.second == "es-ES" })
    }

    @Test
    fun `a missing poster or title keeps the tracker's own`() = runTest {
        val lookup = CountingLookup { target ->
            if (target.tmdbId == 1) LibraryTitleNames("El padrino", null) else LibraryTitleNames(null, "https://image.tmdb.org/t/p/w500/x.jpg")
        }
        val entries = listOf(entry("tmdb:1", tmdb = 1), entry("tmdb:2", tmdb = 2))
        val result = languageFill(lookup, FakeStore()).fill(flowOf(entries)).last()
        assertEquals("El padrino", result[0].name)
        assertEquals("https://simkl/poster.jpg", result[0].poster)
        assertEquals("The Godfather", result[1].name)
        assertEquals("https://image.tmdb.org/t/p/w500/x.jpg", result[1].poster)
    }

    @Test
    fun `a failed lookup leaves the entry as it was`() = runTest {
        val entries = listOf(entry("tmdb:1", tmdb = 1))
        val result = languageFill(CountingLookup { null }, FakeStore()).fill(flowOf(entries)).last()
        assertEquals(entries, result)
    }

    @Test
    fun `switched off, nothing is looked up or changed`() = runTest {
        val lookup = CountingLookup()
        val entries = listOf(entry("tmdb:1", tmdb = 1))
        val emissions = languageFill(lookup, FakeStore(), enabled = false).fill(flowOf(entries)).toList()
        assertEquals(listOf(entries), emissions)
        assertEquals(0, lookup.calls.size)
    }

    @Test
    fun `stored names show at once without another lookup`() = runTest {
        val lookup = CountingLookup()
        val store = FakeStore(mapOf("es-ES|movie:tmdb:1" to LibraryTitleNames("El padrino", null)))
        val result = languageFill(lookup, store).fill(flowOf(listOf(entry("tmdb:1", tmdb = 1)))).last()
        assertEquals("El padrino", result[0].name)
        assertEquals(0, lookup.calls.size)
    }

    @Test
    fun `stored names are never kept longer than six months`() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("library-titles").toFile()
        var clock = 0L
        val day = 24L * 60L * 60L * 1000L
        val store = FileLibraryTitleStore(dir, backgroundScope, StandardTestDispatcher(testScheduler)) { clock }
        store.put("es-ES|movie:tmdb:1", LibraryTitleNames("El padrino", "https://tmdb/es.jpg"))
        store.put("es-ES|movie:tmdb:2", LibraryTitleNames(null, null))

        clock = 179 * day
        assertEquals("El padrino", store.get("es-ES|movie:tmdb:1")?.title)
        assertFalse(store.due("es-ES|movie:tmdb:1"))
        assertTrue(store.due("es-ES|movie:tmdb:2"))

        clock = 180 * day
        assertTrue(store.due("es-ES|movie:tmdb:1"))
        assertEquals(null, store.get("es-ES|movie:tmdb:1"))
        store.save()
        assertFalse("tmdb:1" in java.io.File(dir, "titles_v1.json").readText())
        dir.deleteRecursively()
    }

    @Test
    fun `only on with TMDB and a language other than English`() {
        assertFalse(LibraryLanguageFill.fillSettings(TmdbSettings(enabled = true, language = "en")).enabled)
        assertFalse(LibraryLanguageFill.fillSettings(TmdbSettings(enabled = true, language = "en-GB")).enabled)
        assertFalse(LibraryLanguageFill.fillSettings(TmdbSettings(enabled = false, language = "es-ES")).enabled)
        assertTrue(LibraryLanguageFill.fillSettings(TmdbSettings(enabled = true, language = "es-ES")).enabled)
        assertTrue(LibraryLanguageFill.fillSettings(TmdbSettings(enabled = true, language = "pt_BR")).enabled)
    }
}
