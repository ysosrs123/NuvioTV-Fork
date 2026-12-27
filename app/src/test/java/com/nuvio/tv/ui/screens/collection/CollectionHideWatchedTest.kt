package com.nuvio.tv.ui.screens.collection

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.mergeCatalogPage
import com.nuvio.tv.ui.screens.home.HomeWatchedIds
import com.nuvio.tv.ui.screens.home.withoutWatched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionHideWatchedTest {
    private val watched = HomeWatchedIds(movieIds = (0 until 40).map { "tt$it" }.toSet(), seriesIds = setOf("show"))

    private fun title(id: String, type: ContentType = ContentType.MOVIE) = MetaPreview(
        id = id, type = type, name = id, poster = null, posterShape = PosterShape.POSTER, background = null,
        logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList()
    )

    private fun row(items: List<MetaPreview>, hasMore: Boolean = true) = CatalogRow(
        addonId = "addon", addonName = "Add-on", addonBaseUrl = "https://addon", catalogId = "list", catalogName = "List",
        type = ContentType.MOVIE, items = items, hasMore = hasMore, supportsSkip = true
    )

    private fun films(range: IntRange) = range.map { title("tt$it") }

    @Test
    fun `watched films and finished shows are left out, the rest stay in order`() {
        val shown = row(listOf(title("tt3"), title("new"), title("show", ContentType.SERIES), title("other"))).withoutWatched(watched)
        assertEquals(listOf("new", "other"), shown.items.map { it.id })
    }

    @Test
    fun `pages with only watched films do not end the list`() {
        var shown = row(films(0..19)).withoutWatched(watched)
        assertTrue(shown.items.isEmpty())
        shown = shown.mergeCatalogPage(row(films(20..39))).withoutWatched(watched)
        assertTrue(shown.items.isEmpty())
        assertTrue(shown.hasMore)
        shown = shown.mergeCatalogPage(row(films(40..59))).withoutWatched(watched)
        assertEquals(20, shown.items.size)
    }

    @Test
    fun `a short row asks for two more pages, an empty one for ten`() {
        val short = row(films(50..52))
        assertTrue(needsPageAfterHiding(short, 1))
        assertFalse(needsPageAfterHiding(short, 2))
        assertTrue(needsPageAfterHiding(row(emptyList()), 9))
        assertFalse(needsPageAfterHiding(row(emptyList()), 10))
    }

    @Test
    fun `a full row, a loading one and the end of a list ask for nothing`() {
        assertFalse(needsPageAfterHiding(row(films(50..60)), 0))
        assertFalse(needsPageAfterHiding(row(emptyList()).copy(isLoading = true), 0))
        assertFalse(needsPageAfterHiding(row(emptyList(), hasMore = false), 0))
    }
}
