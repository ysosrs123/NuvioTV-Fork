package com.nuvio.tv.core.player

import com.nuvio.tv.core.stream.PrefetchSelectionSupplier
import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.core.streamrules.DeviceFacts
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.Purpose
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.core.streamrules.StreamRulesSource
import com.nuvio.tv.core.streamrules.StylePresets
import com.nuvio.tv.core.streamrules.TitleKind
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.core.streams.StreamBadgePresentation
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.ui.screens.player.nextSourceFallbackCandidate
import com.nuvio.tv.ui.screens.player.savedRuntimeMinutes
import com.nuvio.tv.ui.screens.stream.StreamRanking
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPlayWithinSpeedTest {
    private val filmLength = 121 * 60_000L
    private val remux = stream("Film.2015.2160p.BluRay.REMUX.HEVC.DV.HDR10.TrueHD.Atmos.7.1-FraMeSToR", sizeBytes = 52_100_000_000L)
    private val web = stream("Film.2015.2160p.WEB-DL.DV.HDR10.DDP5.1.Atmos.H.265-FLUX", sizeBytes = 11_800_000_000L)
    private val small = stream("Film.2015.1080p.WEB-DL.DDP5.1.H.264-GRP", sizeBytes = 5_000_000_000L)
    private val streams = listOf(remux, web, small)

    private val settings = PlayerSettings(
        streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
        streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
        streamAutoPlayReuseBingeGroup = false,
        streamListSort = StreamListSort.BEST_QUALITY_FIRST
    )
    private val inputs = AutoPlaySelection.Inputs(
        mode = settings.streamAutoPlayMode, regexPattern = settings.streamAutoPlayRegex, source = settings.streamAutoPlaySource,
        installedAddonNames = emptySet(), selectedAddons = emptySet(), selectedPlugins = emptySet(),
        preferredBingeGroup = null, listSort = settings.streamListSort
    )

    private fun styled(withinSpeed: Boolean) = StreamRules(
        style = ViewingStyle.RECOMMENDED,
        choices = StylePresets.defaultChoices(ViewingStyle.RECOMMENDED),
        device = DeviceFacts(
            hdr = setOf(HdrFormat.DV_ONLY, HdrFormat.DV_HDR10, HdrFormat.HDR10, HdrFormat.HDR10_PLUS),
            passthrough = setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS, AudioFormat.DTS_HD_MA, AudioFormat.DDP, AudioFormat.DTS),
            outputChannels = 8, speedMbps = 35.0, checkedAtMs = 1L
        ),
        stayWithinSpeed = withinSpeed
    )

    private fun listFirst(rules: StreamRules, runtimeMs: Long?): Stream {
        val compiled = AutoPlaySelection.rulesFor(inputs, null, rules)
        val ranking = StreamRanking.rank(streams, compiled, null, runtimeMs, { it }) { it.name.orEmpty() }
        return ranking.cut(streams, emptyMap(), StreamRanking.effectiveSort(compiled, null), { it }).streams.first()
    }

    private fun autoPlay(rules: StreamRules, runtimeMs: Long?) =
        AutoPlaySelection.select(streams, inputs, null, runtimeMs = runtimeMs, rules = rules)

    private fun pickedAhead(rules: StreamRules, runtimeMs: Long?): PrefetchedSelection? = runBlocking {
        val player = mockk<PlayerSettingsDataStore> { every { playerSettings } returns flowOf(this@AutoPlayWithinSpeedTest.settings) }
        val addons = mockk<AddonRepository> { every { getInstalledAddons() } returns flowOf(emptyList()) }
        val debrid = mockk<DebridSettingsDataStore> { every { settings } returns flowOf(DebridSettings()) }
        val badges = mockk<StreamBadgePresentation> { coEvery { badgesFor(any()) } returns emptyList() }
        val source = mockk<StreamRulesSource> { every { nowFor(any()) } returns rules }
        PrefetchSelectionSupplier(player, addons, mockk(), debrid, badges, mockk(relaxed = true), source)
            .rankForPrefetch(listOf(AddonStreams("AIOStreams", null, streams)), "tt1", null, null, runtimeMs = runtimeMs)
    }

    private fun afterFailure(rules: StreamRules, runtimeMs: Long?) = nextSourceFallbackCandidate(
        streams = streams, settings = settings, installedAddonNames = emptySet(), triedKeys = emptySet(),
        failedAddonName = null, failedInfoHash = null, runtimeMs = runtimeMs, rules = rules
    )

    private fun episodePicked(rules: StreamRules, runtimeMs: Long?) =
        StreamChoice.choose(streams, AutoPlaySelection.rulesFor(inputs, null, rules), Purpose.NEXT_EPISODE, runtimeMs = runtimeMs)

    private fun assertAllPick(expected: Stream, rules: StreamRules, runtimeMs: Long?) {
        assertEquals("list", expected, listFirst(rules, runtimeMs))
        assertEquals("auto play", expected, autoPlay(rules, runtimeMs))
        assertEquals("picked ahead", expected, pickedAhead(rules, runtimeMs)?.winner)
        assertEquals("after a failed source", expected, afterFailure(rules, runtimeMs))
        assertEquals("episode picked in the player", expected, episodePicked(rules, runtimeMs))
    }

    @Test
    fun `with the speed switch on every way to start takes the file that fits, like the list`() =
        assertAllPick(web, styled(withinSpeed = true), filmLength)

    @Test
    fun `with the speed switch off every way to start takes the best file, like the list`() =
        assertAllPick(remux, styled(withinSpeed = false), filmLength)

    @Test
    fun `an unknown length ranks as before everywhere`() = assertAllPick(remux, styled(withinSpeed = true), null)

    @Test
    fun `Custom picks the same whatever the length`() {
        assertAllPick(listFirst(StreamRules(), null), StreamRules(), filmLength)
        assertAllPick(listFirst(StreamRules(), null), StreamRules(), null)
    }

    @Test
    fun `a pick made before the length was known is dropped once it is`() {
        val rules = styled(withinSpeed = true)
        val early = pickedAhead(rules, null)!!
        fun atPress(pick: PrefetchedSelection, runtimeMs: Long?, now: StreamRules = rules) = PrefetchedSelectionGate.resolve(
            pick, pick.snapshot.copy(runtimeMs = AutoPlaySelection.rankedLength(now, runtimeMs)), streams
        ) { it.name.orEmpty() }

        assertEquals(remux, early.winner)
        assertEquals(SelectionOutcome.Live(PrefetchedSelectionGate.REASON_INPUTS_CHANGED), atPress(early, filmLength))
        assertEquals(SelectionOutcome.Hit(remux), atPress(early, null))
        assertEquals(SelectionOutcome.Hit(web), atPress(pickedAhead(rules, filmLength)!!, filmLength))
        val custom = pickedAhead(StreamRules(), null)!!
        assertTrue(atPress(custom, filmLength, StreamRules()) is SelectionOutcome.Hit)
    }

    @Test
    fun `an episode goes by its own length and a film by the title's`() {
        fun episode(number: Int, minutes: Int?) = Video(
            id = "tt1:1:$number", title = "E$number", released = null, thumbnail = null,
            season = 1, episode = number, overview = null, runtime = minutes
        )
        val meta = mockk<Meta> {
            every { runtime } returns "2h 1min"
            every { videos } returns listOf(episode(1, 57), episode(2, null), episode(3, 0))
        }
        assertEquals(121, TitleKind.lengthMinutes(meta, null, null))
        assertEquals(57, TitleKind.lengthMinutes(meta, 1, 1))
        assertNull(TitleKind.lengthMinutes(meta, 1, 2))
        assertNull(TitleKind.lengthMinutes(meta, 1, 3))
        assertNull(TitleKind.lengthMinutes(meta, 1, 9))
        assertNull(TitleKind.lengthMinutes(null, null, null))
        assertEquals(filmLength, TitleKind.lengthMs(121))
        assertNull(TitleKind.lengthMs(0))
    }

    @Test
    fun `a saved title's length leaves out the marks that are not a length`() {
        assertEquals(121, savedRuntimeMinutes(filmLength + 59_000L))
        for (mark in listOf(0L, 1L, 120_000L)) assertNull(savedRuntimeMinutes(mark))
    }
}
