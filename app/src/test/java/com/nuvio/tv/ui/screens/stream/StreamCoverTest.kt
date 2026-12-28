package com.nuvio.tv.ui.screens.stream

import androidx.compose.ui.input.key.Key
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.ui.light.OkPress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCoverTest {
    private val list = StreamScreenUiState(isLoading = false, autoPlayDecided = true)
    private val picking = list.copy(isDirectAutoPlayFlow = true, showDirectAutoPlayOverlay = true)

    private fun film() = StreamPlaybackInfo(
        url = "https://fake.example/film.mkv", title = "Film", streamName = "Film", year = null, isExternal = false,
        isTorrent = false, infoHash = null, ytId = null, headers = null, contentId = null, contentType = "movie",
        contentName = null, poster = null, backdrop = null, logo = null, videoId = null, season = null, episode = null,
        episodeTitle = null, bingeGroup = null, profileId = 1
    )

    @Test
    fun aPressKeepsItsCoverUntilThePageIsGone() {
        val loading = list.coverForPlayer("Preparing")
        val opened = loading.playerOpened()
        val consumed = opened.autoPlayConsumed(externalPlayerActive = false)
        listOf(loading, opened, consumed).forEach {
            assertTrue(it.covered)
            assertEquals("Preparing", it.directAutoPlayMessage)
        }
        assertEquals(list, consumed.pageGone())
    }

    @Test
    fun sourcesThatFinishLoadingDoNotUncoverAPress() {
        val loading = list.coverForPlayer("Preparing").pickEnded()
        assertTrue(loading.covered)
        assertEquals("Preparing", loading.directAutoPlayMessage)
        assertFalse(picking.pickEnded().covered)
    }

    @Test
    fun theNextSourceTakesOverTheCover() {
        val next = list.coverForPlayer("Opening").coverForPlayer("Trying the next one")
        assertTrue(next.covered)
        assertEquals("Trying the next one", next.directAutoPlayMessage)
    }

    @Test
    fun anErrorOrAQuestionShowsTheListAtOnce() {
        val down = list.coverForPlayer("Preparing").coverDown()
        assertEquals(list, down)
        assertFalse(down.autoPlayConsumed(externalPlayerActive = false).covered)
    }

    @Test
    fun automaticPlayHasNoFrameOfTheListBeforeThePlayer() {
        val direct = picking.playerOpened()
        val resolved = picking.coverForPlayer(null).playerOpened()
        val lastLink = picking.copy(autoPlayPlaybackInfo = film()).playerOpened().autoPlayConsumed(externalPlayerActive = false)
        listOf(direct, resolved, lastLink).forEach { assertTrue(it.covered) }
        assertNull(lastLink.autoPlayPlaybackInfo)
        assertFalse(lastLink.isDirectAutoPlayFlow)
    }

    @Test
    fun aQuestionDuringAutomaticPlayShowsTheList() {
        val asked = picking.coverForPlayer(null).coverDown().autoPlayConsumed(externalPlayerActive = false)
        assertFalse(asked.covered)
        assertFalse(asked.isDirectAutoPlayFlow)
    }

    @Test
    fun aLinkThatNeededNoCoverGetsNone() {
        assertEquals(list, list.playerOpened())
        assertEquals(list, list.playerOpened().pageGone())
    }

    @Test
    fun backBeforeThePlayerCoveredThePageShowsTheList() {
        assertEquals(list, list.coverForPlayer("Preparing").playerOpened().pageInFront())
    }

    @Test
    fun homeAndBackWhileASourceLoadsKeepsTheCover() {
        val loading = list.coverForPlayer("Preparing")
        assertEquals(loading, loading.pageInFront())
    }

    @Test
    fun anExternalPlayerKeepsTheCoverUntilTheViewerIsBack() {
        val launching = list.coverForPlayer("Preparing").autoPlayConsumed(externalPlayerActive = false)
        assertTrue(launching.covered)
        val playing = list.copy(showDirectAutoPlayOverlay = true, externalPlayerOverlayVisible = true)
            .autoPlayConsumed(externalPlayerActive = true)
        assertTrue(playing.covered)
        assertFalse(playing.coverDown().copy(externalPlayerOverlayVisible = false).covered)
    }

    @Test
    fun automaticPlayStillSearchingIsNotUncoveredByComingBack() {
        assertEquals(picking, picking.pageInFront())
        assertEquals(picking, picking.pageGone())
    }

    @Test
    fun everyRouteEitherOpensAPlayerOrShowsTheList() {
        val film = film()
        val torrent = film.copy(url = null, isTorrent = true, infoHash = "abc")
        val server = film.copy(isServerStream = true)
        val nothing = film.copy(url = null)
        assertEquals(PlayRoute.ARC_PLAYER, playRoute(film, PlayerPreference.INTERNAL, p2pEnabled = false))
        assertEquals(PlayRoute.OTHER_PLAYER, playRoute(film, PlayerPreference.EXTERNAL, p2pEnabled = false))
        assertEquals(PlayRoute.WHICH_PLAYER, playRoute(film, PlayerPreference.ASK_EVERY_TIME, p2pEnabled = false))
        PlayerPreference.entries.forEach {
            assertEquals(PlayRoute.TORRENT_CONSENT, playRoute(torrent, it, p2pEnabled = false))
            assertEquals(PlayRoute.ARC_PLAYER, playRoute(server, it, p2pEnabled = false))
            assertEquals(PlayRoute.NOWHERE, playRoute(nothing, it, p2pEnabled = true))
        }
        assertEquals(PlayRoute.OTHER_PLAYER, playRoute(torrent, PlayerPreference.EXTERNAL, p2pEnabled = true))
        assertEquals(setOf(PlayRoute.ARC_PLAYER, PlayRoute.OTHER_PLAYER), PlayRoute.entries.filter { it.keepsCover }.toSet())
    }

    @Test
    fun theRemoteDoesNotMoveACoveredListAndBackStillWorks() {
        val keys = CoverKeys()
        listOf(Key.DirectionDown, Key.DirectionCenter, Key.Enter, Key.Menu).forEach {
            assertTrue(keys.takes(down = true, repeat = false, key = it, covered = true))
            assertTrue(keys.takes(down = false, repeat = false, key = it, covered = true))
        }
        listOf(Key.Back, Key.VolumeUp).forEach {
            assertFalse(keys.takes(down = true, repeat = false, key = it, covered = true))
            assertFalse(keys.takes(down = false, repeat = false, key = it, covered = true))
        }
    }

    @Test
    fun okHeldWhenTheCoverComesIsLetGoProperly() {
        val keys = CoverKeys()
        assertFalse(keys.takes(down = true, repeat = false, key = Key.DirectionCenter, covered = false))
        assertFalse(keys.takes(down = false, repeat = false, key = Key.DirectionCenter, covered = true))
    }

    @Test
    fun okPressedUnderTheCoverNeverReachesTheListOnceTheCoverIsGone() {
        assertTrue("a light card takes a release alone for a click", OkPress().up())
        val keys = CoverKeys()
        assertTrue(keys.takes(down = true, repeat = false, key = Key.DirectionCenter, covered = true))
        assertTrue(keys.takes(down = true, repeat = true, key = Key.DirectionCenter, covered = false))
        assertTrue(keys.takes(down = false, repeat = false, key = Key.DirectionCenter, covered = false))
        assertFalse(keys.takes(down = true, repeat = false, key = Key.DirectionCenter, covered = false))
        assertFalse(keys.takes(down = false, repeat = false, key = Key.DirectionCenter, covered = false))
    }

    @Test
    fun theListKeepsWhatItShowedUntilTheCoverGoes() {
        val held = Held("first")
        assertEquals("second", held.next("second", covered = false))
        assertEquals("second", held.next("third", covered = true))
        assertEquals("second", held.next("fourth", covered = true))
        assertEquals("fourth", held.next("fourth", covered = false))
    }
}
