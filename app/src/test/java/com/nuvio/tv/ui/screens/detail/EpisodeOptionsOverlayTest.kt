package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.EpisodeOptionsOverlayStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeOptionsOverlayTest {
    @Test
    fun `none style does not show episode artwork`() {
        assertFalse(shouldShowEpisodeOverlayBackdrop(EpisodeOptionsOverlayStyle.NONE))
        assertFalse(
            shouldBlurEpisodeOverlayBackdrop(
                style = EpisodeOptionsOverlayStyle.NONE,
                blurUnwatchedEpisodes = true,
                isWatched = false
            )
        )
    }

    @Test
    fun `artwork style uses sharp artwork by default`() {
        assertTrue(shouldShowEpisodeOverlayBackdrop(EpisodeOptionsOverlayStyle.ARTWORK))
        assertFalse(
            shouldBlurEpisodeOverlayBackdrop(
                style = EpisodeOptionsOverlayStyle.ARTWORK,
                blurUnwatchedEpisodes = false,
                isWatched = false
            )
        )
    }

    @Test
    fun `artwork style respects unwatched blur preference`() {
        assertTrue(
            shouldBlurEpisodeOverlayBackdrop(
                style = EpisodeOptionsOverlayStyle.ARTWORK,
                blurUnwatchedEpisodes = true,
                isWatched = false
            )
        )
        assertFalse(
            shouldBlurEpisodeOverlayBackdrop(
                style = EpisodeOptionsOverlayStyle.ARTWORK,
                blurUnwatchedEpisodes = true,
                isWatched = true
            )
        )
    }

    @Test
    fun `blur style always blurs episode artwork`() {
        assertTrue(shouldShowEpisodeOverlayBackdrop(EpisodeOptionsOverlayStyle.BLUR))
        assertTrue(
            shouldBlurEpisodeOverlayBackdrop(
                style = EpisodeOptionsOverlayStyle.BLUR,
                blurUnwatchedEpisodes = false,
                isWatched = true
            )
        )
    }

    @Test
    fun `the menu opens on Play, or on the first line that works`() {
        assertEquals(3, initialEpisodeOverlayAction(listOf(true, true, true, true, true), play = 3))
        assertEquals(1, initialEpisodeOverlayAction(listOf(false, true, true, false), play = 3))
        assertEquals(0, initialEpisodeOverlayAction(listOf(false, false), play = 1))
    }

    @Test
    fun `overlay offers every episode action when all apply`() {
        assertEquals(
            listOf(
                EpisodeOverlayActionKind.TOGGLE_WATCHED,
                EpisodeOverlayActionKind.TOGGLE_SEASON_WATCHED,
                EpisodeOverlayActionKind.MARK_PREVIOUS_WATCHED,
                EpisodeOverlayActionKind.PLAY,
                EpisodeOverlayActionKind.OPEN_COMMENTS,
                EpisodeOverlayActionKind.PLAY_MANUALLY,
                EpisodeOverlayActionKind.START_FROM_BEGINNING
            ),
            episodeOverlayActionKinds(
                hasPreviousEpisodes = true,
                showOpenEpisodeComments = true,
                showPlayManually = true,
                hasProgress = true,
                isPlayEnabled = true
            )
        )
    }

    @Test
    fun `overlay keeps only the watched and play actions for a first unstarted episode`() {
        assertEquals(
            listOf(
                EpisodeOverlayActionKind.TOGGLE_WATCHED,
                EpisodeOverlayActionKind.TOGGLE_SEASON_WATCHED,
                EpisodeOverlayActionKind.PLAY
            ),
            episodeOverlayActionKinds(
                hasPreviousEpisodes = false,
                showOpenEpisodeComments = false,
                showPlayManually = false,
                hasProgress = false,
                isPlayEnabled = true
            )
        )
    }

    @Test
    fun `overlay hides play manually and start over when the episode cannot play`() {
        val kinds = episodeOverlayActionKinds(
            hasPreviousEpisodes = true,
            showOpenEpisodeComments = true,
            showPlayManually = true,
            hasProgress = true,
            isPlayEnabled = false
        )
        assertTrue(EpisodeOverlayActionKind.PLAY in kinds)
        assertFalse(EpisodeOverlayActionKind.PLAY_MANUALLY in kinds)
        assertFalse(EpisodeOverlayActionKind.START_FROM_BEGINNING in kinds)
        assertFalse(isEpisodeOverlayActionEnabled(EpisodeOverlayActionKind.PLAY, isPending = false, isPlayEnabled = false))
    }

    @Test
    fun `pending watched change disables only the watched and rewatched toggles`() {
        val toggles = setOf(EpisodeOverlayActionKind.TOGGLE_WATCHED, EpisodeOverlayActionKind.TOGGLE_REWATCHED)
        EpisodeOverlayActionKind.entries.forEach { kind ->
            assertEquals(
                kind !in toggles,
                isEpisodeOverlayActionEnabled(kind, isPending = true, isPlayEnabled = true)
            )
        }
    }

    @Test
    fun `a watched episode in a running rewatch offers the rewatch action first`() {
        fun kinds(isRewatched: Boolean) = episodeOverlayActionKinds(
            hasPreviousEpisodes = false,
            showOpenEpisodeComments = false,
            showPlayManually = false,
            hasProgress = false,
            isPlayEnabled = true,
            isWatched = true,
            isRewatched = isRewatched,
            hasActiveRewatch = true
        )
        assertEquals(
            listOf(
                EpisodeOverlayActionKind.TOGGLE_REWATCHED,
                EpisodeOverlayActionKind.TOGGLE_WATCHED,
                EpisodeOverlayActionKind.TOGGLE_SEASON_WATCHED,
                EpisodeOverlayActionKind.PLAY
            ),
            kinds(isRewatched = false)
        )
        assertFalse(EpisodeOverlayActionKind.TOGGLE_WATCHED in kinds(isRewatched = true))
    }
}
