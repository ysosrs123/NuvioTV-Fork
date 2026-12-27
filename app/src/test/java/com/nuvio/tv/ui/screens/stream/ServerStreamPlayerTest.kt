package com.nuvio.tv.ui.screens.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerStreamPlayerTest {
    private fun film(server: Boolean) = StreamPlaybackInfo(
        url = "https://fake.example/film.mkv", title = "Film", streamName = "Film", year = null, isExternal = false,
        isTorrent = false, infoHash = null, ytId = null, headers = null, contentId = null, contentType = "movie",
        contentName = null, poster = null, backdrop = null, logo = null, videoId = null, season = null, episode = null,
        episodeTitle = null, bingeGroup = null, profileId = 1, isServerStream = server
    )

    /** Leaving the source page closes a server session that Arc's own player has not taken over. */
    @Test
    fun aMediaServerFilmNeverGoesToAnExternalPlayer() {
        assertTrue(film(server = true).forcesInternalPlayer)
        assertFalse(film(server = false).forcesInternalPlayer)
    }
}
