package com.nuvio.tv.ui.screens.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpeningFocusTest {

    private val links = listOf("a", "b", "c")

    private fun next(
        mayMove: Boolean = true,
        held: String? = null,
        links: List<String> = this.links,
        best: Boolean = true,
        focused: String? = null
    ) = rowToFocus(mayMove, held, links, best, focused)

    private var now = 100L
    private fun RowFocus.change(first: String, view: String?, pressedAt: Long = 0L): String? =
        onListChange(first, view, pressedAt, ++now).held

    @Test
    fun `opens on Play best`() {
        assertEquals(PLAY_BEST_ROW, next())
        assertNull(next(focused = PLAY_BEST_ROW))
    }

    @Test
    fun `without Play best the first link takes the focus`() {
        assertEquals("a", next(best = false))
        assertNull(next(best = false, focused = "a"))
    }

    @Test
    fun `Play best that shows up late takes the focus from the first link`() {
        assertEquals(PLAY_BEST_ROW, next(focused = "a"))
    }

    @Test
    fun `an empty list asks for nothing`() {
        assertNull(next(links = emptyList()))
        assertNull(next(mayMove = false, held = PLAY_BEST_ROW, links = emptyList(), best = false))
    }

    @Test
    fun `after a key press or a return from the player the focus stays where it is`() {
        for (best in listOf(true, false)) for (focused in listOf(null, "a", "b", PLAY_BEST_ROW)) {
            assertNull(next(mayMove = false, best = best, focused = focused))
        }
    }

    @Test
    fun `after a key press Play best gets the focus back when a new first link rebuilds it`() {
        val rows = RowFocus()
        assertNull(rows.change("b", null))
        rows.onFocus(PLAY_BEST_ROW, true)
        val held = rows.change("a", null)
        assertNull(rows.row)
        assertEquals(PLAY_BEST_ROW, next(mayMove = false, held = held, focused = rows.row))
        rows.onFocus(PLAY_BEST_ROW, true)
        assertNull(next(mayMove = false, held = held, focused = rows.row))
        assertEquals("a", next(mayMove = false, held = held, best = false))
    }

    @Test
    fun `after a key press the viewer stays on the link that was first`() {
        val rows = RowFocus()
        rows.change("b", null)
        rows.onFocus("b", true)
        val held = rows.change("a", null)
        assertNull(next(mayMove = false, held = held, focused = rows.row))
        rows.onFocus("b", false)
        assertEquals("b", next(mayMove = false, held = held, focused = rows.row))
        assertEquals("folded into another link", PLAY_BEST_ROW, next(mayMove = false, held = held, links = listOf("a", "c")))
    }

    @Test
    fun `a second change before the focus is back still remembers the row, a key press forgets it`() {
        val rows = RowFocus()
        rows.change("c", null)
        rows.onFocus(PLAY_BEST_ROW, true)
        assertEquals(PLAY_BEST_ROW, rows.change("b", null))
        assertEquals(PLAY_BEST_ROW, rows.change("a", null))
        assertNull(rows.change("d", null, pressedAt = now + 1))

        rows.onFocus(PLAY_BEST_ROW, true)
        rows.change("b", null)
        rows.onFocus(PLAY_BEST_ROW, true)
        rows.onFocus(PLAY_BEST_ROW, false)
        assertNull(rows.change("a", null))
    }

    @Test
    fun `nothing is given back when the viewer left the row or changed the view`() {
        val rows = RowFocus()
        rows.change("b", null)
        rows.onFocus(PLAY_BEST_ROW, true)
        rows.onFocus(PLAY_BEST_ROW, false)
        assertNull(rows.change("a", null))

        rows.onFocus(PLAY_BEST_ROW, true)
        assertNull(rows.change("c", "Addon"))

        rows.onFocus("d", true)
        assertNull(rows.change("a", "Addon"))
    }

    @Test
    fun `focus moving between rows is right in either order of the two events`() {
        val rows = RowFocus()
        rows.onFocus("a", true)
        rows.onFocus("b", true)
        rows.onFocus("a", false)
        assertEquals("b", rows.row)
        rows.onFocus("b", false)
        rows.onFocus(PLAY_BEST_ROW, true)
        assertEquals(PLAY_BEST_ROW, rows.row)
    }

    @Test
    fun `after the player the highlight goes back to what was pressed`() {
        assertEquals(ReturnRow(0, playBest = true), returnRow(leftOnPlayBest = true, hasPlayBest = true, leftIndex = 3, links = 10))
        assertEquals(ReturnRow(3, playBest = false), returnRow(leftOnPlayBest = false, hasPlayBest = true, leftIndex = 3, links = 10))
    }

    @Test
    fun `without Play best or with fewer links the source left counts, as far as there is one`() {
        assertEquals(ReturnRow(3, playBest = false), returnRow(leftOnPlayBest = true, hasPlayBest = false, leftIndex = 3, links = 10))
        assertEquals(ReturnRow(1, playBest = false), returnRow(leftOnPlayBest = false, hasPlayBest = true, leftIndex = 3, links = 2))
        assertNull(returnRow(leftOnPlayBest = true, hasPlayBest = true, leftIndex = 0, links = 0))
    }
}
