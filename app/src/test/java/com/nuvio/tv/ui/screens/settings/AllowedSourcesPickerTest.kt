package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class AllowedSourcesPickerTest {

    @Test
    fun `a ticked source that is switched off stays ticked after an edit`() {
        val saved = setOf("AIOStreams", "Jellyfin · Den")
        val listed = listOf("AIOStreams", "Torrentio")

        assertEquals(
            setOf("AIOStreams", "Torrentio", "Jellyfin · Den"),
            keepUnlistedSelections(setOf("AIOStreams", "Torrentio"), saved, listed)
        )
    }

    @Test
    fun `unticking a listed source still removes it`() {
        assertEquals(
            setOf("Torrentio"),
            keepUnlistedSelections(setOf("Torrentio"), setOf("AIOStreams", "Torrentio"), listOf("AIOStreams", "Torrentio"))
        )
    }

    @Test
    fun `choosing all clears the list`() {
        assertEquals(
            emptySet<String>(),
            keepUnlistedSelections(emptySet(), setOf("AIOStreams", "Jellyfin · Den"), listOf("AIOStreams"))
        )
    }
}
