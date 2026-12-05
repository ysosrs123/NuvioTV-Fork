package com.nuvio.tv.core.player

import com.nuvio.tv.data.local.TrailerSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerCarryRulesTest {
    private val url = "https://trailer.example/v.mp4"

    private fun offers(
        switchOn: Boolean = true,
        videoUrl: String? = url,
        loadedUrl: String? = url,
        hasPlayer: Boolean = true,
        playWhenReady: Boolean = true,
        ended: Boolean = false,
        hasMedia: Boolean = true
    ) = TrailerCarryRules.offers(switchOn, videoUrl, loadedUrl, hasPlayer, playWhenReady, ended, hasMedia)

    @Test
    fun `a playing Home trailer is carried when the switch is on`() {
        assertTrue(offers())
    }

    @Test
    fun `the switch starts off`() {
        assertFalse(TrailerSettings().continueFromHome)
        assertFalse(offers(switchOn = false))
    }

    @Test
    fun `nothing is carried unless the player holds that very trailer and is playing it`() {
        assertFalse(offers(videoUrl = null))
        assertFalse(offers(loadedUrl = "https://trailer.example/other.mp4"))
        assertFalse(offers(loadedUrl = null))
        assertFalse(offers(hasPlayer = false))
        assertFalse(offers(playWhenReady = false))
        assertFalse(offers(ended = true))
        assertFalse(offers(hasMedia = false))
        assertFalse(TrailerCarryRules.offers(true, url, url, true, true, false, true, failed = true))
    }
}
