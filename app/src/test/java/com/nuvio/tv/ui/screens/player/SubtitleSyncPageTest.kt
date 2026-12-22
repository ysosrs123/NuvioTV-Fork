package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncDetails
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncSegment
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncState
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncVia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SubtitleSyncPageTest {
    private val url = "https://subs/a.srt"
    private fun panel(override: AutoSyncOverride? = null, subtitleUrl: String = url) =
        SubtitleSyncPanelState(subtitleUrl = subtitleUrl, audioSyncAvailable = true, override = override)

    private fun details(
        shiftMs: Double = 1240.0,
        via: AutoSyncVia = AutoSyncVia.EMBEDDED,
        applied: Boolean = true,
        detailsUrl: String = url,
    ) = AutoSyncDetails(
        url = detailsUrl,
        via = via,
        segments = listOf(AutoSyncSegment(fromMediaMs = 0L, scale = 1.0, shiftMs = shiftMs)),
        applied = applied,
        coveragePercent = 92,
    )

    @Test
    fun `built-in subtitles get no sync choices, only the delay rows`() {
        assertEquals(
            emptyList<SubtitleSyncAction>(),
            subtitleSyncPageChoices(null, panel(), AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, embeddedSynced = true),
        )
    }

    @Test
    fun `no choices without the panel state or for another subtitle`() {
        assertEquals(
            emptyList<SubtitleSyncAction>(),
            subtitleSyncPageChoices(url, null, AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, embeddedSynced = true),
        )
        assertEquals(
            emptyList<SubtitleSyncAction>(),
            subtitleSyncPageChoices(url, panel(subtitleUrl = "https://subs/b.srt"), AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, true),
        )
    }

    @Test
    fun `add-on subtitles get only the choices that fit`() {
        assertEquals(
            listOf(SubtitleSyncAction.FORCE_AUDIO, SubtitleSyncAction.DISABLE),
            subtitleSyncPageChoices(url, panel(), AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, embeddedSynced = true),
        )
        assertEquals(
            listOf(SubtitleSyncAction.USE_EMBEDDED, SubtitleSyncAction.DISABLE),
            subtitleSyncPageChoices(url, panel(AutoSyncOverride.AUDIO), AutoSyncState.SYNCED, AutoSyncVia.AUDIO, true),
        )
        assertEquals(
            listOf(SubtitleSyncAction.ENABLE),
            subtitleSyncPageChoices(url, panel(AutoSyncOverride.DISABLED), AutoSyncState.DISABLED, AutoSyncVia.EMBEDDED, true),
        )
    }

    @Test
    fun `the row shows the delay when there is no auto sync result`() {
        val builtIn = subtitleSyncRowInfo(null, true, AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, details(), 0L, 200)
        assertTrue(builtIn.delayAsEnd)
        assertNull(builtIn.state)
        assertEquals(200, builtIn.delayMs)
        assertTrue(subtitleSyncRowInfo(url, false, AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, details(), 0L, 0).delayAsEnd)
        assertTrue(subtitleSyncRowInfo(url, true, null, null, null, 0L, 0).delayAsEnd)
    }

    @Test
    fun `the row shows the state, the source and the shift`() {
        val info = subtitleSyncRowInfo(url, true, AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, details(), 60_000L, 200)
        assertEquals(SubtitleSyncRowInfo(AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, 1240L, 200, delayAsEnd = false), info)
    }

    @Test
    fun `the row leaves out a shift that is not applied or belongs elsewhere`() {
        val turnedOff = subtitleSyncRowInfo(url, true, AutoSyncState.DISABLED, AutoSyncVia.EMBEDDED, details(), 0L, 0)
        assertEquals(AutoSyncState.DISABLED, turnedOff.state)
        assertNull(turnedOff.source)
        assertNull(turnedOff.shiftMs)
        assertNull(subtitleSyncRowInfo(url, true, AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, details(applied = false), 0L, 0).shiftMs)
        assertNull(
            subtitleSyncRowInfo(url, true, AutoSyncState.SYNCED, AutoSyncVia.EMBEDDED, details(detailsUrl = "https://subs/b.srt"), 0L, 0).shiftMs
        )
        assertNull(subtitleSyncRowInfo(url, true, AutoSyncState.SYNCED, AutoSyncVia.AUDIO, details(), 0L, 0).shiftMs)
    }

    @Test
    fun `measured values follow the official stats`() {
        val stats = subtitleSyncStats(AutoSyncVia.EMBEDDED, details(), 0L, 200, Locale.US)
        assertEquals(
            listOf(
                SubtitleSyncStat(SubtitleSyncStatKind.SOURCE, "", AutoSyncVia.EMBEDDED),
                SubtitleSyncStat(SubtitleSyncStatKind.OFFSET, "+1.24 s"),
                SubtitleSyncStat(SubtitleSyncStatKind.COVERAGE, "92%"),
                SubtitleSyncStat(SubtitleSyncStatKind.USER_DELAY, "+200 ms"),
            ),
            stats,
        )
        val kept = subtitleSyncStats(null, details(shiftMs = 2800.0, applied = false), 0L, 0, Locale.US)
        assertEquals(SubtitleSyncStat(SubtitleSyncStatKind.OFFSET_KEPT, "+2.80 s"), kept.first())
        assertEquals(emptyList<SubtitleSyncStat>(), subtitleSyncStats(null, null, 0L, 0, Locale.US))
    }

    @Test
    fun `shift and delay formats`() {
        assertEquals("+840 ms", formatSyncOffset(840L, Locale.US))
        assertEquals("-1.50 s", formatSyncOffset(-1500L, Locale.US))
        assertEquals("+200ms", subtitleDelayText(200))
        assertEquals("-100ms", subtitleDelayText(-100))
        assertEquals("0ms", subtitleDelayText(0))
    }

    @Test
    fun `the sync row is hidden with subtitles off`() {
        assertFalse(subtitleSyncRowVisible(null, translating = false))
        assertFalse(subtitleSyncRowVisible("addon:1", translating = true))
        assertTrue(subtitleSyncRowVisible("addon:1", translating = false))
        assertTrue(subtitleSyncRowVisible("internal:0", translating = false))
    }

    @Test
    fun `a sync choice closes the panel and shows the status mark`() {
        val subtitle = Subtitle(id = "1", url = url, lang = "en", addonName = "OpenSubtitles", addonLogo = null)
        val open = PlayerUiState(
            showSubtitleOverlay = true,
            showControls = true,
            subtitleSyncPanel = panel(),
            selectedAddonSubtitle = subtitle,
        )
        val after = open.afterSubtitleSyncChoice()
        assertFalse(after.showSubtitleOverlay)
        assertFalse(after.showControls)
        assertNull(after.subtitleSyncPanel)
        assertEquals(url, after.subtitleSyncMarkerUrl)
    }
}
