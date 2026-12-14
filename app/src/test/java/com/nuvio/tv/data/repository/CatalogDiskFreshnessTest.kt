package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogDiskFreshnessTest {
    @Test fun rankedListsAreFoundByIdOrName() {
        assertTrue(CatalogDiskFreshness.isRanked("pp.trending.movie", "Posters+ Trending"))
        assertTrue(CatalogDiskFreshness.isRanked("tmdb.top", "Movies"))
        assertTrue(CatalogDiskFreshness.isRanked("abc123", "Top 10 Today"))
        assertTrue(CatalogDiskFreshness.isRanked("popular_series", "Series"))
        assertTrue(CatalogDiskFreshness.isRanked("tmdb.toprated", "Les mieux notés"))
        assertTrue(CatalogDiskFreshness.isRanked("movie.popularity", "Beliebt"))
    }

    @Test fun ordinaryListsAndLookalikeWordsAreNot() {
        assertFalse(CatalogDiskFreshness.isRanked("tmdb.watchlist", "My watchlist"))
        assertFalse(CatalogDiskFreshness.isRanked("stop-motion", "Laptop picks"))
        assertFalse(CatalogDiskFreshness.isRanked("shotgun", "Hotel stories"))
    }

    @Test fun rankedRowsAreServedFromDiskForHoursOtherRowsForTheWholeWeek() {
        assertEquals(CatalogDiskFreshness.RANKED_SERVED_WITHIN_MS, CatalogDiskFreshness.servedWithinMs("pp.trending.anime", "Trending"))
        assertEquals(CatalogDiskStore.MAX_AGE_MS, CatalogDiskFreshness.servedWithinMs("anime.new", "New anime"))
    }
}
