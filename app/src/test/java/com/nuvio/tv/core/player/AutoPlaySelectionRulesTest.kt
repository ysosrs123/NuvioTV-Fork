package com.nuvio.tv.core.player

import com.nuvio.tv.core.streamrules.AutoPlayRules
import com.nuvio.tv.core.streamrules.DeviceFacts
import com.nuvio.tv.core.streamrules.Purpose
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.filmList
import com.nuvio.tv.core.streamrules.StylePresets
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.data.repository.ArcStreamPicks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPlaySelectionRulesTest {
    private val inputs = AutoPlaySelection.Inputs(
        mode = StreamAutoPlayMode.FIRST_STREAM,
        regexPattern = "",
        source = StreamAutoPlaySource.ALL_SOURCES,
        installedAddonNames = setOf("AIOStreams"),
        selectedAddons = emptySet(),
        selectedPlugins = emptySet(),
        preferredBingeGroup = null,
        listSort = StreamListSort.SOURCE_ORDER
    )
    private val styled = StreamRules(
        style = ViewingStyle.HD_1080,
        choices = StylePresets.defaultChoices(ViewingStyle.HD_1080),
        device = DeviceFacts(speedMbps = 100.0, checkedAtMs = 1L)
    )

    @Test
    fun `no rules and custom rules pick exactly as today`() {
        val streams = filmList()
        val today = AutoPlaySelection.select(streams, inputs, null, runtimeMs = null)
        assertEquals(today, AutoPlaySelection.select(streams, inputs, null, rules = StreamRules(), runtimeMs = null))
        assertEquals(StreamChoice.choose(streams, StreamRules.custom(inputs.autoPlayRules(), null), Purpose.AUTO_PLAY), today)
        assertEquals(0L, AutoPlaySelection.rulesVersion(StreamRules()))
    }

    @Test
    fun `a style picks with its own rules and this call's auto play lists, and the report keeps why`() {
        ArcStreamPicks.clear()
        val streams = filmList()
        val compiled = AutoPlaySelection.rulesFor(inputs, null, styled)
        assertEquals(inputs.autoPlayRules(), compiled.autoPlay)
        val expected = StreamChoice.choose(streams, compiled, Purpose.AUTO_PLAY)
        assertEquals(expected, AutoPlaySelection.select(streams, inputs, null, rules = styled, runtimeMs = null))
        assertTrue(ArcStreamPicks.lines().any { it.contains("decidedBy=style:hd_1080") })
        assertTrue(AutoPlaySelection.rulesVersion(styled) != 0L)
    }

    @Test
    fun `custom keeps the Quality rules and a style leaves them out`() {
        val prefs = com.nuvio.tv.domain.model.DebridStreamPreferences()
        assertEquals(prefs, AutoPlaySelection.rulesFor(inputs, prefs, StreamRules()).legacy)
        assertEquals(null, AutoPlaySelection.rulesFor(inputs, prefs, styled).legacy)
        assertEquals(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM, installedAddonNames = setOf("AIOStreams")), AutoPlaySelection.rulesFor(inputs, prefs, styled).autoPlay)
    }

    @Test
    fun `a pick made under other rules is ranked again live`() {
        val streams = filmList()
        val snapshot = SelectionSnapshot(inputs, listOf("AIOStreams"), null, rulesVersion = AutoPlaySelection.rulesVersion(styled), runtimeMs = null)
        val prefetched = PrefetchedSelection(snapshot, streams.first(), streams)
        val now = snapshot.copy(rulesVersion = AutoPlaySelection.rulesVersion(styled.copy(style = ViewingStyle.HOME_CINEMA)))
        assertEquals(
            SelectionOutcome.Live(PrefetchedSelectionGate.REASON_INPUTS_CHANGED),
            PrefetchedSelectionGate.resolve(prefetched, now, streams) { it.url.orEmpty() }
        )
        assertTrue(PrefetchedSelectionGate.resolve(prefetched, snapshot, streams) { it.url.orEmpty() } is SelectionOutcome.Hit)
    }
}
