package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class UniqueRowKeysTest {
    private fun row(key: String, index: Int) =
        HeroCarouselRow(key = key, title = key, globalRowIndex = index, items = emptyList<ModernCarouselItem>().asStable())

    @Test
    fun `rows that share a key are told apart, the first keeps its key`() {
        val rows = listOf(row("a", 0), row("b", 1), row("a", 2), row("a", 3))
        assertEquals(listOf("a", "b", "a#1", "a#2"), withUniqueRowKeys(rows).map { it.key })
    }

    @Test
    fun `a suffix never lands on a row that already has that key`() {
        val rows = listOf(row("a", 0), row("a", 1), row("a#1", 2))
        assertEquals(listOf("a", "a#2", "a#1"), withUniqueRowKeys(rows).map { it.key })
    }

    @Test
    fun `cards that share a key in a row are told apart`() {
        val rows = listOf(rowOf("r", 0, "x", "y", "x", "x#1"))
        assertEquals(listOf("x", "y", "x#2", "x#1"), withUniqueRowKeys(rows).single().items.list.map { it.key })
    }

    @Test
    fun `rows whose cards are all different come back untouched`() {
        val rows = listOf(rowOf("r", 0, "x", "y"), rowOf("s", 1, "x"))
        assertSame(rows, withUniqueRowKeys(rows))
    }

    private fun rowOf(key: String, index: Int, vararg itemKeys: String) =
        row(key, index).copy(items = itemKeys.map { card(it) }.asStable())

    private fun card(key: String) = ModernCarouselItem(
        key = key,
        title = key,
        subtitle = null,
        imageUrl = null,
        heroPreview = HeroPreview(
            title = key, logo = null, description = null, contentTypeText = null, yearText = null, imdbText = null,
            genres = emptyList<String>().asStable(), poster = null, backdrop = null, imageUrl = null
        ),
        payload = ModernPayload.Catalog(
            focusKey = key, itemId = key, itemType = "movie", addonBaseUrl = "", trailerTitle = key,
            trailerReleaseInfo = null, trailerApiType = "movie"
        )
    )

    @Test
    fun `a list without repeats comes back untouched`() {
        val rows = listOf(row("a", 0), row("b", 1))
        assertSame(rows, withUniqueRowKeys(rows))
    }
}
