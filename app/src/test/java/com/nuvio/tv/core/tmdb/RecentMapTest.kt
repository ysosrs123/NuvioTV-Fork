package com.nuvio.tv.core.tmdb

import com.nuvio.tv.domain.model.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentMapTest {
    @Test fun `the entry used longest ago goes first`() {
        val map = RecentMap<String, Int>(2)
        map["a"] = 1
        map["b"] = 2
        assertEquals(1, map["a"])
        map["c"] = 3
        assertNull(map["b"])
        assertEquals(1, map["a"])
        assertEquals(3, map.firstOrNull { it == "c" })
    }

    @Test fun `heavy entries push out older ones, the newest always stays`() {
        val map = RecentMap<String, Int>(10, maxWeight = 100) { it }
        map["a"] = 40
        map["b"] = 50
        map["c"] = 30
        assertNull(map["a"])
        assertEquals(50, map["b"])
        map["b"] = 10
        map["d"] = 60
        assertEquals(30, map["c"])
        map["long"] = 500
        assertEquals(500, map["long"])
        assertNull(map["d"])
        map["e"] = 1
        assertNull(map["long"])
        assertEquals(1, map["e"])
    }

    @Test fun `series and tv are one title on TMDB, an unknown type is not asked for`() {
        listOf("series", "tv", " Show ", "anime").forEach { assertEquals(ContentType.SERIES, tmdbDetailsType(it)) }
        assertEquals(ContentType.MOVIE, tmdbDetailsType("movie"))
        assertNull(tmdbDetailsType("channel"))
        assertNull(tmdbDetailsType(null))
    }
}
