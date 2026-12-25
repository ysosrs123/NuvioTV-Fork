package com.nuvio.tv.core.stream

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.DebridStreamAudioChannel
import com.nuvio.tv.domain.model.DebridStreamAudioTag
import com.nuvio.tv.domain.model.DebridStreamEncode
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.DebridStreamVisualTag
import com.nuvio.tv.domain.model.StreamBadge
import org.junit.Assert.*
import org.junit.Test

class SourcePrefetchSignalTest {
    private fun stream(description: String?, videoSize: Long?) = com.nuvio.tv.domain.model.Stream(
        name = "[RD+] Comet 4K", title = null, description = description, url = "https://comet.example/play",
        ytId = null, infoHash = null, fileIdx = null, externalUrl = null,
        behaviorHints = com.nuvio.tv.domain.model.StreamBehaviorHints(null, null, null, null, videoSize = videoSize),
        addonName = "Comet", addonLogo = null
    )

    @Test fun `the line counts the size the way the winner's own text does`() {
        assertEquals(58_200_000_000L to true, sourceLineFileSize(stream("💾 58.2 GB", 58_200_000_000L)))
        assertEquals(58_200_000_000L to false, sourceLineFileSize(stream("💾 54.2 GB", 58_200_000_000L)))
        assertEquals(58_200_000_000L to false, sourceLineFileSize(stream(null, 58_200_000_000L)))
        assertEquals(null to false, sourceLineFileSize(stream("4K DV REMUX", null)))
    }

    @Test fun `size setting hides known size and invalid sizes never display`() {
        val signal = SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null, fileSizeBytes = 1024)
        assertEquals(1024L, signal.withFileSizeVisibility(true).fileSizeBytes)
        assertNull(signal.withFileSizeVisibility(false).fileSizeBytes)
        listOf(null, 0L, -1L).forEach { size -> assertNull(signal.copy(fileSizeBytes = size).withFileSizeVisibility(true).fileSizeBytes) }
    }

    @Test fun `line switch keeps the phase sign and the group switch drops only the chip`() {
        val facts = DirectDebridStreamFilter.StreamFacts(
            DebridStreamResolution.P2160, DebridStreamQuality.BLURAY_REMUX,
            listOf(DebridStreamVisualTag.DV), listOf(DebridStreamAudioTag.TRUEHD, DebridStreamAudioTag.ATMOS),
            listOf(DebridStreamAudioChannel.CH_7_1), DebridStreamEncode.HEVC, emptyList(), "FraMeSToR", 1024,
            0, 0, 0, 0, 0, 0, 0, 0
        )
        val fusion = listOf(StreamBadge(name = "4K"))
        val signal = SourcePrefetchSignal("a", SourcePrefetchPhase.READY, facts, fusion, fileSizeBytes = 1024)
        assertSame(signal, signal.withSourceLineVisibility(showLine = true, showReleaseGroup = true))
        listOf(true, false).forEach { group ->
            val ready = signal.withSourceLineVisibility(showLine = false, showReleaseGroup = group)
            assertEquals(SourcePrefetchSignal("a", SourcePrefetchPhase.READY, null, badgesHidden = true), ready)
        }
        val ranked = signal.copy(phase = SourcePrefetchPhase.RANKED).withSourceLineVisibility(false, true)
        assertEquals(SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null, badgesHidden = true), ranked)
        val noGroup = signal.withSourceLineVisibility(showLine = true, showReleaseGroup = false)
        assertEquals("", noGroup?.facts?.releaseGroup)
        assertEquals(signal.copy(facts = facts.copy(releaseGroup = "")), noGroup)
        assertEquals(1024L, noGroup?.fileSizeBytes)
        assertFalse(noGroup!!.badgesHidden)
        val searching = SourcePrefetchSignal("a", SourcePrefetchPhase.SEARCHING, null)
        assertSame(searching, searching.withSourceLineVisibility(showLine = true, showReleaseGroup = false))
        assertEquals(searching.copy(badgesHidden = true), searching.withSourceLineVisibility(showLine = false, showReleaseGroup = false))
        val none: SourcePrefetchSignal? = null
        assertNull(none.withSourceLineVisibility(showLine = true, showReleaseGroup = true))
        assertNull(none.withSourceLineVisibility(showLine = false, showReleaseGroup = true))
    }

    @Test fun `tick shows for a ranked pick only when the badges are hidden`() {
        fun tick(phase: SourcePrefetchPhase, hidden: Boolean) =
            SourcePrefetchSignal("a", phase, null, badgesHidden = hidden).showsReadyTick
        assertFalse(tick(SourcePrefetchPhase.SEARCHING, hidden = false))
        assertFalse(tick(SourcePrefetchPhase.RANKED, hidden = false))
        assertTrue(tick(SourcePrefetchPhase.READY, hidden = false))
        assertFalse(tick(SourcePrefetchPhase.EMPTY, hidden = false))
        assertFalse(tick(SourcePrefetchPhase.SEARCHING, hidden = true))
        assertTrue(tick(SourcePrefetchPhase.RANKED, hidden = true))
        assertTrue(tick(SourcePrefetchPhase.READY, hidden = true))
        assertFalse(tick(SourcePrefetchPhase.EMPTY, hidden = true))
        val ranked = SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null, fileSizeBytes = 1024)
        assertTrue(ranked.withSourceLineVisibility(showLine = false, showReleaseGroup = true)!!.showsReadyTick)
        assertFalse(ranked.withSourceLineVisibility(showLine = true, showReleaseGroup = true)!!.showsReadyTick)
    }

    @Test fun `a new search forgets nothing found for its own title only and ends on its own answer`() {
        val store = SourcePrefetchSignalStore()
        store.forgetEmpty("a")
        assertNull(store.signals.value)
        store.publish(store.begin("a"), SourcePrefetchSignal("a", SourcePrefetchPhase.EMPTY, null))
        store.forgetEmpty("b")
        assertEquals(SourcePrefetchPhase.EMPTY, store.signals.value?.phase)
        store.forgetEmpty("a")
        assertNull(store.signals.value)
        store.publish(store.begin("a"), SourcePrefetchSignal("a", SourcePrefetchPhase.EMPTY, null))
        assertEquals(SourcePrefetchPhase.EMPTY, store.signals.value?.phase)
    }

    @Test fun `a new search leaves a found pick and a running search alone`() {
        val store = SourcePrefetchSignalStore()
        val ticket = store.begin("a")
        store.forgetEmpty("a")
        assertEquals(SourcePrefetchPhase.SEARCHING, store.signals.value?.phase)
        val pick = SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null, fileSizeBytes = 100)
        store.publish(ticket, pick)
        store.forgetEmpty("a")
        assertSame(pick, store.signals.value)
    }

    @Test fun `a dropped search ends on nothing found and a pick that still comes is shown`() {
        val store = SourcePrefetchSignalStore()
        store.publish(store.begin("a"), SourcePrefetchSignal("a", SourcePrefetchPhase.EMPTY, null))
        store.forgetEmpty("a")
        store.endUnanswered("a")
        assertEquals(SourcePrefetchPhase.EMPTY, store.signals.value?.phase)
        store.forgetEmpty("a")
        val ticket = store.begin("a")
        store.endUnanswered("a")
        assertEquals(SourcePrefetchPhase.EMPTY, store.signals.value?.phase)
        store.publish(ticket, SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null))
        assertEquals(SourcePrefetchPhase.RANKED, store.signals.value?.phase)
    }

    @Test fun `a failed ranking ends its own searching line and nothing else`() {
        val store = SourcePrefetchSignalStore()
        val old = store.begin("a")
        val ticket = store.begin("a")
        store.failed(old)
        assertEquals(SourcePrefetchPhase.SEARCHING, store.signals.value?.phase)
        store.failed(ticket)
        assertEquals(SourcePrefetchPhase.EMPTY, store.signals.value?.phase)
        val pick = SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null)
        store.publish(store.begin("a"), pick)
        store.failed(store.begin("a", keepLine = true))
        assertSame(pick, store.signals.value)
    }

    @Test fun `dropping a search keeps the pick it already found`() {
        val store = SourcePrefetchSignalStore()
        val pick = SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null, fileSizeBytes = 100)
        store.publish(store.begin("a"), pick)
        store.endUnanswered("a")
        assertSame(pick, store.signals.value)
    }

    @Test fun `new pick clears old size and late A results cannot replace a new visit to A`() {
        val store = SourcePrefetchSignalStore()
        val first = store.begin("a")
        store.publish(first, SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null, fileSizeBytes = 100))
        val second = store.begin("b")
        assertNull(store.signals.value?.fileSizeBytes)
        store.publish(second, SourcePrefetchSignal("b", SourcePrefetchPhase.RANKED, null, fileSizeBytes = 200))
        store.ready(first)
        assertEquals(SourcePrefetchPhase.RANKED, store.signals.value?.phase)
        val third = store.begin("a")
        store.publish(first, SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null, fileSizeBytes = 100))
        assertNull(store.signals.value?.fileSizeBytes)
        store.publish(third, SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null, fileSizeBytes = 300))
        store.ready(third)
        assertEquals(300L, store.signals.value?.fileSizeBytes)
        assertEquals(SourcePrefetchPhase.READY, store.signals.value?.phase)
    }

    @Test fun `the count follows the newest search and never passes the sources asked`() {
        val counter = SourceSearchCounter()
        assertNull(counter.progress.value)
        val first = counter.begin(SourceSearchProgress("movie", "tt1", null, null, asked = 2))
        first()
        assertEquals(1, counter.progress.value?.answered)
        val second = counter.begin(SourceSearchProgress("movie", "tt1", null, null, asked = 3))
        assertEquals(0, counter.progress.value?.answered)
        first()
        assertEquals("a replaced search still ending", 0, counter.progress.value?.answered)
        repeat(5) { second() }
        assertEquals(3, counter.progress.value?.answered)
    }

    @Test fun `only a searching line carries the count`() {
        val progress = SourceSearchProgress("movie", "tt1", null, null, asked = 5, answered = 3)
        val searching = SourcePrefetchSignal("a", SourcePrefetchPhase.SEARCHING, null)
        assertEquals(searching.copy(asked = 5, answered = 3), searching.withProgress(progress))
        assertSame(searching, searching.withProgress(null))
        listOf(SourcePrefetchPhase.RANKED, SourcePrefetchPhase.READY, SourcePrefetchPhase.EMPTY).forEach { phase ->
            val done = SourcePrefetchSignal("a", phase, null)
            assertSame(done, done.withProgress(progress))
        }
    }
}
