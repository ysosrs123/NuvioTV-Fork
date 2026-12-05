package com.nuvio.tv.core.tmdb

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LocalizedTitleLookupTest {

    @Test
    fun `English, no language and 1 GB boxes make no lookups`() {
        assertNull(LocalizedTitleLookup.wantedLanguage("en", oneGbBox = false))
        assertNull(LocalizedTitleLookup.wantedLanguage("en-US", oneGbBox = false))
        assertNull(LocalizedTitleLookup.wantedLanguage("en_GB", oneGbBox = false))
        assertNull(LocalizedTitleLookup.wantedLanguage(null, oneGbBox = false))
        assertNull(LocalizedTitleLookup.wantedLanguage(" ", oneGbBox = false))
        assertNull(LocalizedTitleLookup.wantedLanguage("fr", oneGbBox = true))
        assertEquals("fr", LocalizedTitleLookup.wantedLanguage("fr", oneGbBox = false))
        assertEquals("pt-BR", LocalizedTitleLookup.wantedLanguage("pt_br", oneGbBox = false))
        assertEquals("es-MX", LocalizedTitleLookup.wantedLanguage("es-419", oneGbBox = false))
    }

    @Test
    fun `English titles are left alone without asking TMDB`() = runBlocking {
        val calls = AtomicInteger()
        val lookup = LocalizedTitleLookup { _, _ -> calls.incrementAndGet(); "Titre" }
        val items = listOf(preview("tt0111161", ContentType.MOVIE, "The Shawshank Redemption"))
        assertEquals(items, lookup.translate(items, "en-US"))
        assertEquals(0, calls.get())
    }

    @Test
    fun `only ids TMDB can look up are asked`() {
        assertEquals(TitleLookupKey("imdb", "tt0111161", false), LocalizedTitleLookup.lookupKey(preview("tt0111161", ContentType.MOVIE)))
        assertEquals(TitleLookupKey("tmdb", "1396", true), LocalizedTitleLookup.lookupKey(preview("tmdb:1396", ContentType.SERIES)))
        assertEquals(TitleLookupKey("imdb", "tt0903747", true),
            LocalizedTitleLookup.lookupKey(preview("trakt:1388", ContentType.SERIES).copy(imdbId = "tt0903747")))
        assertNull(LocalizedTitleLookup.lookupKey(preview("trakt:1388", ContentType.SERIES)))
        assertNull(LocalizedTitleLookup.lookupKey(preview("tt0111161", ContentType.CHANNEL)))
    }

    @Test
    fun `titles are swapped and cached by id and language`() = runBlocking {
        val calls = AtomicInteger()
        val lookup = LocalizedTitleLookup { key, language ->
            calls.incrementAndGet()
            when {
                key.id == "tt0111161" && language == "fr" -> "Les Évadés"
                key.id == "tt0111161" && language == "de" -> "Die Verurteilten"
                else -> null
            }
        }
        val items = listOf(
            preview("tt0111161", ContentType.MOVIE, "The Shawshank Redemption"),
            preview("tt0000001", ContentType.MOVIE, "Unknown"),
            preview("simkl:5", ContentType.MOVIE, "No id")
        )

        val french = lookup.translate(items, "fr")
        assertEquals(listOf("Les Évadés", "Unknown", "No id"), french.map { it.name })
        assertEquals(2, calls.get())

        assertEquals(french, lookup.translate(items, "fr"))
        assertEquals(2, calls.get())

        assertEquals("Die Verurteilten", lookup.translate(items, "de").first().name)
        assertEquals(4, calls.get())
    }

    @Test
    fun `a failed lookup keeps the title and is tried again later`() = runBlocking {
        val calls = AtomicInteger()
        val lookup = LocalizedTitleLookup { _, _ ->
            if (calls.incrementAndGet() == 1) error("TMDB 503") else "Les Évadés"
        }
        val items = listOf(preview("tt0111161", ContentType.MOVIE, "The Shawshank Redemption"))
        assertEquals(items, lookup.translate(items, "fr"))
        assertEquals("Les Évadés", lookup.translate(items, "fr").first().name)
        assertEquals(2, calls.get())
    }

    @Test
    fun `at most three lookups run at once`() = runBlocking {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val lookup = LocalizedTitleLookup { key, _ ->
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            delay(20)
            running.decrementAndGet()
            "Titre ${key.id}"
        }
        val items = (1..20).map { preview("tt${it.toString().padStart(7, '0')}", ContentType.MOVIE) }
        val result = lookup.translate(items, "fr")
        assertEquals(20, result.count { it.name.startsWith("Titre") })
        assertEquals(LocalizedTitleLookup.MAX_PARALLEL, most.get())
    }

    private fun preview(id: String, type: ContentType, name: String = id) = MetaPreview(
        id = id,
        type = type,
        name = name,
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = null,
        imdbRating = null,
        genres = emptyList()
    )
}
