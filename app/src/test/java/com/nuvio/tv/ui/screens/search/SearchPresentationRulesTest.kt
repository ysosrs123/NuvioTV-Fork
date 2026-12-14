package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.core.ratinglimit.ratedItemsOnly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPresentationRulesTest {

    @Test
    fun `a discover page the rating limit empties keeps paging`() {
        val shown = setOf("movie:f1")
        val page = listOf(preview("o1", ContentType.UNKNOWN, "other"), preview("o2", ContentType.UNKNOWN, "other"))
        assertTrue(ratedItemsOnly("mixed", page).isEmpty())
        assertTrue(discoverPageHasNewItems(page, shown))
        assertFalse(discoverPageHasNewItems(listOf(preview("f1", ContentType.MOVIE)), shown))
        val seen = shown + page.map { "${it.apiType}:${it.id}" }
        assertFalse(discoverPageHasNewItems(page, seen))
    }

    private fun preview(id: String, type: ContentType, rawType: String = type.toApiString()) = MetaPreview(
        id = id, type = type, rawType = rawType, name = id, poster = null, posterShape = PosterShape.POSTER,
        background = null, logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList()
    )

    @Test
    fun `one character remains in discover without becoming a submitted search`() {
        assertEquals("", submittedSearchQuery("a"))
        assertTrue(
            shouldShowDiscoverInSearch(
                discoverLocation = DiscoverLocation.IN_SEARCH,
                query = "a",
                submittedQuery = ""
            )
        )
    }

    @Test
    fun `minimum query leaves discover while live search is pending`() {
        assertEquals("ab", submittedSearchQuery(" ab "))
        assertFalse(
            shouldShowDiscoverInSearch(
                discoverLocation = DiscoverLocation.IN_SEARCH,
                query = "ab",
                submittedQuery = ""
            )
        )
    }

    @Test
    fun `discover location off never enters discover mode`() {
        assertFalse(
            shouldShowDiscoverInSearch(
                discoverLocation = DiscoverLocation.OFF,
                query = "",
                submittedQuery = ""
            )
        )
    }

    @Test
    fun `stored discover catalog is restored across media types`() {
        val current = discoverCatalog("current", "movie")
        val stored = discoverCatalog("stored", "series")

        val selected = resolveDiscoverCatalog(
            catalogs = listOf(current, stored),
            preferredKey = stored.key,
            currentKey = current.key
        )

        assertEquals(stored, selected)
    }

    @Test
    fun `current discover catalog is retained when stored catalog is unavailable`() {
        val current = discoverCatalog("current", "movie")

        val selected = resolveDiscoverCatalog(
            catalogs = listOf(discoverCatalog("first", "movie"), current),
            preferredKey = "missing",
            currentKey = current.key
        )

        assertEquals(current, selected)
    }

    private fun discoverCatalog(key: String, type: String) = DiscoverCatalog(
        key = key,
        addonId = "addon",
        addonName = "Addon",
        addonBaseUrl = "https://example.com",
        catalogId = key,
        catalogName = key,
        type = type,
        genres = emptyList(),
        supportsSkip = false,
        skipStep = 100
    )
}
