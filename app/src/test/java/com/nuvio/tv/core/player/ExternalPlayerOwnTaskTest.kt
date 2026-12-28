package com.nuvio.tv.core.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalPlayerOwnTaskTest {
    @Test
    fun vlcFelRunsInATaskOfItsOwn() {
        assertTrue(playerNeedsOwnTask("org.videolan.vlc.fel"))
    }

    @Test
    fun regularVlcAndOtherPlayersKeepReportingTheirPosition() {
        val players = listOf(
            "org.videolan.vlc", "org.videolan.vlcremote", "com.mxtech.videoplayer.ad", "is.xyz.mpv",
            "com.brouken.player", "android", null
        )
        for (name in players) assertFalse("$name", playerNeedsOwnTask(name))
    }
}
