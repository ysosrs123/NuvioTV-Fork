package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.PlayerControlAction
import com.nuvio.tv.data.local.PlayerControlLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlReportSwitchTest {
    private val report = PlayerControlAction.REPORT
    private val vod = PlaybackTimelineState(duration = 90_000)

    private fun playerShowsReport(switchOn: Boolean) =
        report in playerControlAvailability(PlayerUiState(playbackIssueReportsEnabled = switchOn), vod,
            nativeVideoSelected = false, reportsAvailable = true)

    @Test fun `editor previews the report button as live exactly when the player would show it`() {
        for (switchOn in listOf(true, false)) {
            val editorLive = report in playerControlPreviewAvailable(previewEpisode = true,
                reportSwitchOn = reportButtonSwitchedOn(switchOn, reportsAvailable = true),
                offered = PlayerControlAction.offered(reportsAvailable = true))
            assertEquals(playerShowsReport(switchOn), editorLive)
        }
    }

    @Test fun `with the switch off the report button is still drawn in the editor, faded`() {
        val offered = PlayerControlAction.offered(reportsAvailable = true)
        val available = playerControlPreviewAvailable(previewEpisode = true, reportSwitchOn = false, offered = offered)
        val entry = PlayerControlLayout.original(false).entries.single { it.action == report }
        assertTrue(entry.visible)
        assertTrue(playerControlPreviewFaded(entry, available))
        assertEquals(offered - report, available)
    }

    @Test fun `switch rule needs reports in the build`() {
        assertTrue(reportButtonSwitchedOn(switchOn = true, reportsAvailable = true))
        assertFalse(reportButtonSwitchedOn(switchOn = true, reportsAvailable = false))
        assertFalse(reportButtonSwitchedOn(switchOn = false, reportsAvailable = true))
    }

    @Test fun `episode preview toggle still only removes the episode buttons`() {
        val offered = PlayerControlAction.offered(reportsAvailable = true)
        val film = playerControlPreviewAvailable(previewEpisode = false, reportSwitchOn = true, offered = offered)
        assertEquals(offered - setOf(PlayerControlAction.EPISODES, PlayerControlAction.NEXT_EPISODE), film)
    }
}
