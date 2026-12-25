package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.MDBListSettings
import org.junit.Assert.*
import org.junit.Test

class DetailOptionalUiStateTest {
    @Test fun `comment completion does not invalidate entry or rating state`() {
        val initial = MetaDetailsUiState()
        val loading = initial.copy(isCommentsLoading = true, commentsCurrentPage = 1, commentsPageCount = 4)
        assertEquals(initial.entryState(), loading.entryState())
        assertEquals(initial.ratingState(), loading.ratingState())
        assertNotEquals(initial.commentState(), loading.commentState())
        assertTrue(loading.commentState().canLoadMore)
    }
    @Test fun `rating arrival updates only the rating projection`() {
        val initial = MetaDetailsUiState()
        val enriched = initial.copy(tmdbRating = 8.5f, isMdbListRatingsActive = true)
        assertEquals(initial.entryState(), enriched.entryState())
        assertEquals(initial.commentState(), enriched.commentState())
        assertNotEquals(initial.ratingState(), enriched.ratingState())
    }
    @Test fun `room for ratings needs MDBList and a source that is switched on`() {
        val on = MDBListSettings(enabled = true, apiKey = "key")
        val none = on.copy(
            showTrakt = false, showImdb = false, showTmdb = false, showLetterboxd = false,
            showTomatoes = false, showAudience = false, showMetacritic = false, showMal = false
        )
        fun opened(available: Boolean, settings: MDBListSettings) = MetaDetailsUiState().withRatingSettings(available, settings)

        assertTrue(opened(true, on).heroRatingsExpected)
        assertTrue(opened(true, none.copy(showMal = true)).heroRatingsExpected)
        assertFalse(opened(true, none).heroRatingsExpected)
        assertFalse(opened(false, on.copy(enabled = false)).heroRatingsExpected)
        assertTrue(opened(true, none).withRatingSettings(true, none.copy(showImdb = true)).heroRatingsExpected)
    }
    @Test fun `page and placeholder keep the same room, and the facts line still follows MDBList alone`() {
        val none = MDBListSettings(
            enabled = true, showTrakt = false, showImdb = false, showTmdb = false, showLetterboxd = false,
            showTomatoes = false, showAudience = false, showMetacritic = false, showMal = false
        )
        for (settings in listOf(none, none.copy(showImdb = true))) for (available in listOf(true, false)) {
            val state = MetaDetailsUiState().withRatingSettings(available, settings)
            assertEquals(state.entryState().heroRatingsExpected, state.ratingState().expected)
            assertEquals(available, state.ratingState().active)
        }
    }
    @Test fun `selection and presentation changes still reach the entry`() {
        val initial = MetaDetailsUiState()
        val selected = initial.copy(selectedSeason = 2, heroPresentationToken = 3)
        assertNotEquals(initial.entryState(), selected.entryState())
        assertEquals(2, selected.entryState().selectedSeason)
        assertEquals(3, selected.entryState().heroPresentationToken)
    }
}
