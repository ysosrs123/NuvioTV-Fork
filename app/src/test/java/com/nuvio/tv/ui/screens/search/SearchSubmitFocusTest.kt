package com.nuvio.tv.ui.screens.search

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchSubmitFocusTest {

    @Test
    fun `focus is on the input row before the query changes`() = runTest {
        val steps = mutableListOf<String>()

        submitAfterFocusMove({ steps += "settle" }, { steps += "focus" }, { steps += "submit" })

        assertEquals(listOf("settle", "focus", "submit"), steps)
    }

    @Test
    fun `a field that cannot take focus still searches`() = runTest {
        var submitted = false

        submitAfterFocusMove({}, { error("not attached") }, { submitted = true })

        assertEquals(true, submitted)
    }
}
