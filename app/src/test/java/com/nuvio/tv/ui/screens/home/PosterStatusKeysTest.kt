package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PosterStatusKeysTest {

    @Test
    fun `movies and one-video types go to the movie keys, shows to the series keys`() {
        val keys = buildPosterStatusKeys(
            listOf(
                row("movie", item("tt1", "movie"), item("tt2", "series")),
                row("mixed", item("yt:1", "youtube"), item("tt3", "anime"), item("tt4", "TV"))
            )
        )

        assertEquals(
            listOf(homeItemStatusKey("tt1", "movie"), homeItemStatusKey("yt:1", "youtube")),
            keys.movieItemsByKey.keys.toList()
        )
        assertEquals(
            listOf(
                homeItemStatusKey("tt2", "series"),
                homeItemStatusKey("tt3", "anime"),
                homeItemStatusKey("tt4", "TV")
            ),
            keys.seriesItemsByKey.keys.toList()
        )
        assertEquals("yt:1", keys.movieItemsByKey[homeItemStatusKey("yt:1", "youtube")])
    }

    @Test
    fun `an item shown in several rows is kept once, in first-seen order`() {
        val keys = buildPosterStatusKeys(
            listOf(
                row("a", item("tt1", "movie"), item("tt2", "movie")),
                row("b", item("tt2", "movie"), item("tt1", "Movie"))
            )
        )

        assertEquals(
            listOf(homeItemStatusKey("tt1", "movie"), homeItemStatusKey("tt2", "movie")),
            keys.movieItemsByKey.keys.toList()
        )
        assertEquals(0, keys.seriesItemsByKey.size)
    }

    @Test
    fun `no rows gives empty sets`() {
        val keys = buildPosterStatusKeys(emptyList())

        assertEquals(0, keys.movieItemsByKey.size)
        assertEquals(0, keys.seriesItemsByKey.size)
    }

    @Test
    fun `merge replaces the given keys and keeps the others`() {
        val current = mapOf("movie|a" to false, "movie|b" to true, "series|c" to true)

        val merged = mergeWatchedStatus(
            current = current,
            replacedKeys = setOf("movie|a", "movie|b", "movie|d"),
            status = mapOf("movie|a" to true, "movie|d" to false)
        )

        assertEquals(mapOf("series|c" to true, "movie|a" to true, "movie|d" to false), merged)
    }

    @Test
    fun `merge gives null when nothing changes`() {
        val current = mapOf("movie|a" to true, "series|c" to false)

        assertNull(mergeWatchedStatus(current, setOf("movie|a"), mapOf("movie|a" to true)))
    }

    private fun item(id: String, type: String) = MetaPreview(
        id = id,
        type = ContentType.UNKNOWN,
        rawType = type,
        name = id,
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = null,
        imdbRating = null,
        genres = emptyList()
    )

    private fun row(id: String, vararg items: MetaPreview) = CatalogRow(
        addonId = "addon",
        addonName = "Addon",
        addonBaseUrl = "https://addon.example",
        catalogId = id,
        catalogName = id,
        type = ContentType.UNKNOWN,
        rawType = "movie",
        items = items.toList()
    )
}
