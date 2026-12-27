package com.nuvio.tv.data.repository

import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LateServerSourcesTest {
    private fun TestScope.late(maxTitles: Int = 12) =
        LateServerSources(backgroundScope, nowMs = { testScheduler.currentTime }, keepMs = 60_000L, maxTitles = maxTitles)

    private suspend fun LateServerSources.held(title: String) = withTimeoutOrNull(1) { of(title).first() }?.map { it.addonName }

    @Test
    fun `an open list gets each server as it answers`() = runTest {
        val late = late()
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { late.of("film").collect { groups -> seen += groups.map { it.addonName } } }
        late.expect("film", 45_000) { delay(13_000); group("Plex") }
        late.expect("film", 45_000) { delay(20_000); group("Emby") }
        advanceTimeBy(30_000)
        assertEquals(listOf(listOf("Plex"), listOf("Plex", "Emby")), seen)
    }

    @Test
    fun `a list opened afterwards gets it too, another title does not`() = runTest {
        val late = late()
        late.expect("film", 45_000) { group("Plex") }
        runCurrent()
        assertEquals(listOf("Plex"), late.held("film"))
        assertNull(late.held("other"))
    }

    @Test
    fun `a server that stays silent is given up`() = runTest {
        val late = late()
        val stopped = CompletableDeferred<Unit>()
        late.expect("film", 45_000) { try { awaitCancellation() } finally { stopped.complete(Unit) } }
        advanceTimeBy(45_001)
        assertTrue(stopped.isCompleted)
        assertNull(late.held("film"))
    }

    @Test
    fun `no links leaves nothing`() = runTest {
        val late = late()
        late.expect("film", 45_000) { AddonStreams("Plex", null, emptyList()) }
        runCurrent()
        assertNull(late.held("film"))
    }

    @Test
    fun `a new search drops what the earlier one found or waits for`() = runTest {
        val late = late()
        late.expect("film", 45_000) { group("Plex") }
        late.expect("film", 45_000) { delay(5_000); group("Emby") }
        runCurrent()
        late.begin("film")
        advanceTimeBy(10_000)
        assertNull(late.held("film"))
    }

    @Test
    fun `links are kept for a while and for a few titles only`() = runTest {
        val late = late(maxTitles = 2)
        listOf("a", "b", "c").forEach { late.expect(it, 45_000) { group("Plex") }; advanceTimeBy(1_000) }
        assertNull(late.held("a"))
        assertEquals(listOf("Plex"), late.held("c"))
        advanceTimeBy(60_000)
        assertNull(late.held("c"))
    }

    @Test
    fun `late links join the servers ahead of the add-ons`() {
        val list = listOf(server("Emby"), link("Add-on"))
        assertEquals(listOf("Emby", "Plex", "Add-on"), list.withLateServers(listOf(group("Plex")), emptySet()).map { it.addonName })
        assertEquals(listOf("Plex", "Emby", "Add-on"), list.withLateServers(listOf(group("Plex")), setOf("Plex")).map { it.addonName })
    }

    @Test
    fun `a server already listed is not added twice`() {
        val list = listOf(server("Plex"), link("Add-on"))
        assertSame(list, list.withLateServers(listOf(group("Plex")), emptySet()))
    }

    private fun group(name: String) = AddonStreams(name, null, listOf(server(name)))

    private fun server(name: String) = link(name).copy(serverTarget = ServerPlaybackTarget(ServerItemRef("c1", "m1"), "ms1"))

    private fun link(name: String) = Stream(
        name = name, title = null, description = null, url = null, ytId = null, infoHash = null,
        fileIdx = null, externalUrl = null, behaviorHints = null, addonName = name, addonLogo = null
    )
}
