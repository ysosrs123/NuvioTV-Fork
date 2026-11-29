package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeReaskTest {

    @Test
    fun `a film from a web link is asked again once`() {
        val url = "https://addon.example/resolve/abc"
        assertTrue(shouldReaskBeforeNotice(url, alreadyReaskedUrl = null, filmOrEpisode = true))
        assertFalse(shouldReaskBeforeNotice(url, alreadyReaskedUrl = url, filmOrEpisode = true))
        assertTrue(shouldReaskBeforeNotice(url, alreadyReaskedUrl = "https://addon.example/resolve/other", filmOrEpisode = true))
    }

    @Test
    fun `channels, local torrents and other links get the card at once`() {
        assertFalse(shouldReaskBeforeNotice("https://addon.example/x", alreadyReaskedUrl = null, filmOrEpisode = false))
        assertFalse(shouldReaskBeforeNotice("http://127.0.0.1:8090/stream/1", alreadyReaskedUrl = null, filmOrEpisode = true))
        assertFalse(shouldReaskBeforeNotice("http://localhost/stream/1", alreadyReaskedUrl = null, filmOrEpisode = true))
        assertFalse(shouldReaskBeforeNotice("magnet:?xt=urn:btih:abc", alreadyReaskedUrl = null, filmOrEpisode = true))
    }
}
