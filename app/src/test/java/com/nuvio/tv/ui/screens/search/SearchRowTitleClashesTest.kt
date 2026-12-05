package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.stableKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRowTitleClashesTest {

    @Test
    fun `movie and series catalogs with the same name both get their type`() {
        val movies = row("aio", "ai_search", "AI-Assisted Search", ContentType.MOVIE)
        val series = row("aio", "ai_search", "AI-Assisted Search", ContentType.SERIES)
        val other = row("vault", "vault_movies", "BlackoutVault · Movies", ContentType.MOVIE)

        val clashes = searchRowTitleClashes(listOf(movies, series, other))

        assertEquals(setOf(movies.stableKey(), series.stableKey()), clashes.typeSuffixKeys)
        assertTrue(clashes.addonNameKeys.isEmpty())
    }

    @Test
    fun `names that differ only in case and spaces still clash`() {
        val movies = row("aio", "a", "AI-Assisted Search ", ContentType.MOVIE)
        val series = row("aio", "b", "ai-assisted search", ContentType.SERIES)

        val clashes = searchRowTitleClashes(listOf(movies, series))

        assertEquals(setOf(movies.stableKey(), series.stableKey()), clashes.typeSuffixKeys)
    }

    @Test
    fun `same name and type from two add-ons shows the add-on name`() {
        val first = row("aio", "search", "Search", ContentType.MOVIE)
        val second = row("cinemeta", "search", "Search", ContentType.MOVIE)
        val series = row("cinemeta", "search", "Search", ContentType.SERIES)

        val clashes = searchRowTitleClashes(listOf(first, second, series))

        assertEquals(setOf(first.stableKey(), second.stableKey()), clashes.addonNameKeys)
        assertEquals(setOf(first.stableKey(), second.stableKey(), series.stableKey()), clashes.typeSuffixKeys)
    }

    @Test
    fun `unique and blank names are left alone`() {
        val clashes = searchRowTitleClashes(
            listOf(
                row("aio", "a", "Exact Search", ContentType.MOVIE),
                row("aio", "b", "", ContentType.MOVIE),
                row("aio", "c", "", ContentType.SERIES)
            )
        )

        assertTrue(clashes.typeSuffixKeys.isEmpty())
        assertTrue(clashes.addonNameKeys.isEmpty())
    }

    private fun row(addonId: String, catalogId: String, name: String, type: ContentType) = CatalogRow(
        addonId = addonId,
        addonName = addonId,
        addonBaseUrl = "https://$addonId.example",
        catalogId = catalogId,
        catalogName = name,
        type = type,
        items = emptyList()
    )
}
