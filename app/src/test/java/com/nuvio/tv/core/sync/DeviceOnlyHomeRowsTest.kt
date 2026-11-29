package com.nuvio.tv.core.sync

import com.nuvio.tv.core.scout.ScoutCatalogProvider
import com.nuvio.tv.core.scout.ScoutMixCatalogProvider
import com.nuvio.tv.core.scout.ask.AskCatalogProvider
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceOnlyHomeRowsTest {

    private val tiles = "collection_" + ScoutCatalogProvider.TILES_COLLECTION_ID
    private val mixes = "collection_" + ScoutMixCatalogProvider.COLLECTION_ID
    private val ask = AskCatalogProvider.homeKey("dinosaurs")
    private val picked = catalogRowLegacyKey(ScoutCatalogProvider.ADDON_ID, "scout", ScoutCatalogProvider.CATALOG_PICKED)
    private val addonRow = "aio-metadata_movie_top"
    private val userCollection = "collection_7f3a9c"

    @Test
    fun `every Scout row stays on the device`() {
        listOf(tiles, mixes, ask, picked).forEach { assertTrue(it, isDeviceOnlyCatalogKey(it)) }
    }

    @Test
    fun `add-on rows and the user's own collections still sync`() {
        assertFalse(isDeviceOnlyCatalogKey(addonRow))
        assertFalse(isDeviceOnlyCatalogKey(userCollection))
    }

    @Test
    fun `a pull from the account keeps Scout rows switched off`() {
        val result = withLocalDeviceOnlyDisabled(
            incoming = listOf(addonRow),
            local = setOf(tiles, mixes, ask, picked, userCollection)
        )
        assertEquals(setOf(addonRow, tiles, mixes, ask, picked), result.toSet())
    }

    @Test
    fun `a list from elsewhere cannot switch a Scout row off`() {
        assertEquals(listOf(addonRow), withLocalDeviceOnlyDisabled(listOf(addonRow, tiles), emptySet()))
    }

    @Test
    fun `Scout rows keep their place when the account order arrives`() {
        val local = listOf(addonRow, userCollection, mixes, tiles)
        val incoming = listOf(userCollection, addonRow)
        assertEquals(listOf(userCollection, addonRow, mixes, tiles), incoming.withLocalServerKeys(local))
    }
}
