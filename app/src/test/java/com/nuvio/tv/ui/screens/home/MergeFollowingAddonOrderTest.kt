package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeFollowingAddonOrderTest {
    @Test
    fun collectionsKeepTheirSavedPlaceAndCatalogsKeepManifestOrder() {
        val defaultOrder = listOf("a1", "a2", "a3", "b1")
        val collections = listOf("collection_x", "collection_y")
        val merged = mergeFollowingAddonOrder(listOf("a2", "collection_x", "b1"), defaultOrder, collections)
        assertEquals(listOf("a1", "a2", "collection_x", "a3", "b1", "collection_y"), merged)
    }

    @Test
    fun savedKeysThatNoLongerExistAreSkipped() {
        val merged = mergeFollowingAddonOrder(listOf("gone", "collection_x"), listOf("a1", "a2"), listOf("collection_x"))
        assertEquals(listOf("collection_x", "a1", "a2"), merged)
    }

    @Test
    fun thousandsOfCataloguesStayQuick() {
        val defaultOrder = List(5_000) { "addon_$it" }
        val saved = defaultOrder.reversed()
        val started = System.nanoTime()
        val merged = mergeFollowingAddonOrder(saved, defaultOrder, emptyList())
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals(defaultOrder, merged)
        assertTrue("took $ms ms", ms < 1_000)
    }
}
