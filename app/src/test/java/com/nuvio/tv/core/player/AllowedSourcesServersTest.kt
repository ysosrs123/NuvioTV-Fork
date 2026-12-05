package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AllowedSourcesServersTest {

    @Test
    fun `servers a profile already has are ticked once in a narrowed list`() {
        val result = AllowedSourcesServers.next(setOf("AIOStreams"), null, setOf("Plex · Home", "Jellyfin · Den"))

        assertEquals(setOf("AIOStreams", "Plex · Home", "Jellyfin · Den"), result.selected)
        assertEquals(setOf("Plex · Home", "Jellyfin · Den"), result.known)
    }

    @Test
    fun `a server unticked afterwards stays unticked`() {
        val result = AllowedSourcesServers.next(setOf("AIOStreams"), setOf("Plex · Home"), setOf("Plex · Home"))

        assertEquals(setOf("AIOStreams"), result.selected)
        assertEquals(setOf("Plex · Home"), result.known)
    }

    @Test
    fun `a server added later joins a narrowed list`() {
        val result = AllowedSourcesServers.next(setOf("AIOStreams"), setOf("Plex · Home"), setOf("Plex · Home", "Emby · Home"))

        assertEquals(setOf("AIOStreams", "Emby · Home"), result.selected)
        assertEquals(setOf("Plex · Home", "Emby · Home"), result.known)
    }

    @Test
    fun `an empty list keeps allowing everything`() {
        val result = AllowedSourcesServers.next(emptySet(), null, setOf("Plex · Home"))

        assertEquals(emptySet<String>(), result.selected)
        assertEquals(setOf("Plex · Home"), result.known)
    }

    @Test
    fun `no servers yet leaves the first look for later`() {
        val result = AllowedSourcesServers.next(setOf("AIOStreams"), null, emptySet())

        assertEquals(setOf("AIOStreams"), result.selected)
        assertNull(result.known)
    }

    @Test
    fun `a list that reads empty for a moment does not re-tick servers afterwards`() {
        val blank = AllowedSourcesServers.next(setOf("AIOStreams"), setOf("Plex · Home"), emptySet())
        val back = AllowedSourcesServers.next(blank.selected, blank.known, setOf("Plex · Home"))

        assertEquals(setOf("AIOStreams"), back.selected)
    }
}
