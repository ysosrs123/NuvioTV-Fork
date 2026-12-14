package com.nuvio.tv.data.trakt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktSnapshotTasteTest {

    private val snapshot = TraktSyncSnapshot(
        schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
        isInitialized = true,
        watchedMovies = listOf(shawshank.copy(media = shawshank.media.copy(year = 1994))),
        watchedShows = listOf(truthBeTold, sugar)
    )

    @Test
    fun `films and episodes come newest first with their own watch time`() {
        val history = snapshot.tasteHistory()

        assertEquals("tt16418808", history.first().contentId)
        assertEquals(1 to 8, history.first().season to history.first().episode)
        assertEquals(ms("2026-06-11T20:00:00Z"), history.first().watchedAt)
        assertEquals("1994", history.single { it.contentType == "movie" }.releaseInfo)
    }

    @Test
    fun `a show dropped on Trakt is not part of the taste`() {
        val history = snapshot.copy(droppedShows = listOf(TraktSyncMedia(TraktSyncIds(tmdb = 203744)))).tasteHistory()

        assertTrue(history.none { it.contentId == "tt16418808" })
        assertTrue(history.any { it.contentId == "tt7821582" })
    }
}
