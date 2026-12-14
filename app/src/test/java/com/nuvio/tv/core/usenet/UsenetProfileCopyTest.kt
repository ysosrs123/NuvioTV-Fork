package com.nuvio.tv.core.usenet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsenetProfileCopyTest {
    private fun provider(id: String, host: String = "news.example", user: String = "me") =
        UsenetProvider(id = id, name = "P $id", host = host, username = user, password = "pw")

    private fun indexer(id: String, url: String = "https://idx.example", key: String = "k") =
        UsenetIndexer(id = id, name = "I $id", apiUrl = url, apiKey = key)

    @Test
    fun emptyTargetTakesTheWholeConfiguration() {
        val source = UsenetSourceConfiguration(
            enabled = true,
            firstUseAccepted = true,
            providers = listOf(provider("p1")),
            indexers = listOf(indexer("i1")),
            maxResults = 80
        )
        assertSame(source, mergeCopiedUsenet(source, UsenetSourceConfiguration(maxResults = 20)))
    }

    @Test
    fun targetWithSourcesKeepsItsChoicesAndGainsTheMissingOnes() {
        val source = UsenetSourceConfiguration(
            providers = listOf(provider("p1"), provider("p2", host = "other.example")),
            indexers = listOf(indexer("i1"), indexer("i2", url = "https://second.example"))
        )
        val target = UsenetSourceConfiguration(
            enabled = true,
            providers = listOf(provider("t1", host = "NEWS.example")),
            indexers = listOf(indexer("i1", url = "https://other.example")),
            maxResults = 30
        )
        val merged = mergeCopiedUsenet(source, target)!!
        assertEquals(listOf("t1", "p2"), merged.providers.map { it.id })
        assertEquals("i1", merged.indexers.first().id)
        assertEquals("i2", merged.indexers.last().id)
        assertEquals(3, merged.indexers.size)
        assertEquals(30, merged.maxResults)
        assertEquals(true, merged.enabled)
        assertEquals(merged.indexers.map { it.id }.toSet().size, merged.indexers.size)
    }

    @Test
    fun nothingToAddGivesNull() {
        val config = UsenetSourceConfiguration(providers = listOf(provider("p1")), indexers = listOf(indexer("i1")))
        assertNull(mergeCopiedUsenet(config, config.copy(enabled = true)))
        assertNull(mergeCopiedUsenet(UsenetSourceConfiguration(), config))
    }

    @Test
    fun sameIndexerWithAnotherKeyIsNotAddedTwice() {
        val source = UsenetSourceConfiguration(indexers = listOf(indexer("i1", key = "new")))
        val target = UsenetSourceConfiguration(indexers = listOf(indexer("t1", key = "old")))
        assertNull(mergeCopiedUsenet(source, target))
    }
}
