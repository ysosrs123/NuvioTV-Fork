package com.nuvio.tv.ui.screens.search

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SearchFieldResyncTest {

    @Test
    fun `a query catching up with the typed text keeps the field and its cursor`() {
        val typed = TextFieldValue(text = "ab", selection = TextRange(1))

        assertSame(typed, resyncSearchField(typed, "ab"))
    }

    @Test
    fun `typing and deleting within one frame both reach the search`() {
        val shown = TextFieldValue(text = "ab", selection = TextRange(2))
        val typed = TextFieldValue(text = "abc", selection = TextRange(3))
        val deleted = TextFieldValue(text = "ab", selection = TextRange(2))

        assertEquals("abc", searchFieldEdit(shown, typed))
        assertEquals("ab", searchFieldEdit(typed, deleted))
    }

    @Test
    fun `moving the cursor sends nothing`() {
        val field = TextFieldValue(text = "ab", selection = TextRange(2))

        assertNull(searchFieldEdit(field, field.copy(selection = TextRange(0))))
    }

    @Test
    fun `a query changed elsewhere replaces the text with the cursor at the end`() {
        val typed = TextFieldValue(text = "ab", selection = TextRange(2))

        val synced = resyncSearchField(typed, "dune")

        assertEquals("dune", synced.text)
        assertEquals(TextRange(4), synced.selection)
    }
}
