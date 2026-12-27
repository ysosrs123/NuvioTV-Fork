package com.nuvio.tv.core.sync

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.WatchedTitlesMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCatalogSyncSupportTest {

    @Test
    fun `build payload uses explicit showInHome value for required non-search extras`() {
        val addon = testAddon(
            id = "com.test.catalog-extras",
            baseUrl = "https://extras.example/manifest.json",
            catalogs = listOf(
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "required-no-default",
                    name = "Required without default",
                    extra = listOf(CatalogExtra(name = "genre", isRequired = true))
                ),
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "explicit-home",
                    name = "Explicitly shown",
                    extra = listOf(CatalogExtra(name = "genre", isRequired = true)),
                    showInHome = true,
                    hasExplicitShowInHome = true
                ),
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "explicit-hidden",
                    name = "Explicitly hidden",
                    extra = listOf(CatalogExtra(name = "genre", isRequired = true)),
                    showInHome = false,
                    hasExplicitShowInHome = true
                ),
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "required-with-default",
                    name = "Required with default",
                    extra = listOf(
                        CatalogExtra(
                            name = "genre",
                            isRequired = true,
                            defaultValue = "action"
                        )
                    )
                ),
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "explicit-search-home",
                    name = "Explicit search catalog",
                    extra = listOf(CatalogExtra(name = "search", isRequired = true)),
                    showInHome = true,
                    hasExplicitShowInHome = true
                )
            )
        )

        val payload = buildHomeCatalogSyncPayload(
            addons = listOf(addon),
            collections = emptyList(),
            localState = LocalHomeCatalogSettingsState()
        )

        assertEquals(
            listOf("explicit-home", "required-with-default"),
            payload.items.map { it.catalogId }
        )
    }

    @Test
    fun `manifest case is synced while old order disabled flags and titles survive`() {
        val addon = testAddon(
            id = "aio-metadata",
            baseUrl = "https://example.com/manifest.json",
            catalogs = listOf(
                CatalogDescriptor(type = ContentType.MOVIE, id = "movies", name = "Movies"),
                CatalogDescriptor(type = ContentType.SERIES, rawType = "Series", id = "series-list", name = "Series")
            )
        )
        val oldKey = "aio-metadata_series_series-list"
        val payload = buildHomeCatalogSyncPayload(
            addons = listOf(addon),
            collections = emptyList(),
            localState = LocalHomeCatalogSettingsState(
                orderKeys = listOf(oldKey),
                disabledKeys = setOf(oldKey),
                customTitles = mapOf(oldKey to "My shows")
            )
        )

        assertEquals("series-list", payload.items.first().catalogId)
        assertEquals("Series", payload.items.first().type)
        assertEquals("My shows", payload.items.first().customTitle)
        assertFalse(payload.items.first().enabled)
        assertEquals(oldKey, homeCatalogKey("aio-metadata", "Series", "series-list"))
        assertEquals(
            homeLegacyDisabledCatalogKey(addon.baseUrl, "series", "series-list", "Series"),
            homeLegacyDisabledCatalogKey(addon.baseUrl, "Series", "series-list", "Series")
        )
    }

    @Test
    fun `payload carries the watched titles choice`() {
        val payload = buildHomeCatalogSyncPayload(
            addons = emptyList(),
            collections = emptyList(),
            localState = LocalHomeCatalogSettingsState(watchedTitlesMode = WatchedTitlesMode.HIDE)
        )

        assertEquals(WatchedTitlesMode.HIDE.name, payload.watchedTitlesMode)
    }

    @Test
    fun `build payload keeps disabled catalog when only legacy disable key exists`() {
        val addon = testAddon(
            id = "com.test.addon",
            baseUrl = "https://example.com/manifest.json",
            catalogs = listOf(
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "top",
                    name = "Top",
                    showInHome = true,
                    hasExplicitShowInHome = true
                )
            )
        )

        val payload = buildHomeCatalogSyncPayload(
            addons = listOf(addon),
            collections = emptyList(),
            localState = LocalHomeCatalogSettingsState(
                disabledKeys = setOf(
                    homeLegacyDisabledCatalogKey(
                        addonBaseUrl = addon.baseUrl,
                        type = "movie",
                        catalogId = "top",
                        catalogName = "Top"
                    )
                )
            )
        )

        assertEquals(1, payload.items.size)
        assertEquals("com.test.addon", payload.items.single().addonId)
        assertFalse(payload.items.single().enabled)
    }

    @Test
    fun `build payload includes all visible catalogs even when saved order is empty`() {
        val firstAddon = testAddon(
            id = "com.test.first",
            baseUrl = "https://first.example/manifest.json",
            catalogs = listOf(
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "top",
                    name = "Top",
                    showInHome = true,
                    hasExplicitShowInHome = true
                )
            )
        )
        val secondAddon = testAddon(
            id = "com.test.second",
            baseUrl = "https://second.example/manifest.json",
            catalogs = listOf(
                CatalogDescriptor(
                    type = ContentType.SERIES,
                    id = "latest",
                    name = "Latest",
                    showInHome = true,
                    hasExplicitShowInHome = true
                )
            )
        )

        val payload = buildHomeCatalogSyncPayload(
            addons = listOf(firstAddon, secondAddon),
            collections = emptyList(),
            localState = LocalHomeCatalogSettingsState()
        )

        assertEquals(
            listOf(
                homeCatalogKey("com.test.first", "movie", "top"),
                homeCatalogKey("com.test.second", "series", "latest")
            ),
            payload.items.map { homeCatalogKey(it.addonId, it.type, it.catalogId) }
        )
        assertTrue(payload.items.all { it.enabled })
    }

    @Test
    fun `build payload carries hide unreleased content setting`() {
        val payload = buildHomeCatalogSyncPayload(
            addons = emptyList(),
            collections = emptyList(),
            localState = LocalHomeCatalogSettingsState(hideUnreleasedContent = true)
        )

        assertTrue(payload.hideUnreleasedContent)
        assertEquals(emptyList<SyncCatalogItem>(), payload.items)
    }

    @Test
    fun `build payload excludes catalogs from disabled addons`() {
        val addon = testAddon(
            id = "com.test.disabled",
            baseUrl = "https://disabled.example/manifest.json",
            catalogs = listOf(
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "top",
                    name = "Top",
                    showInHome = true,
                    hasExplicitShowInHome = true
                )
            )
        ).copy(enabled = false)

        val payload = buildHomeCatalogSyncPayload(
            addons = listOf(addon),
            collections = emptyList(),
            localState = LocalHomeCatalogSettingsState()
        )

        assertEquals(emptyList<SyncCatalogItem>(), payload.items)
    }

    @Test
    fun `build payload appends collections after catalogs and preserves disabled collections`() {
        val addon = testAddon(
            id = "com.test.addon",
            baseUrl = "https://example.com/manifest.json",
            catalogs = listOf(
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = "top",
                    name = "Top",
                    showInHome = true,
                    hasExplicitShowInHome = true
                )
            )
        )
        val collection = Collection(id = "col-1", title = "Favorites")

        val payload = buildHomeCatalogSyncPayload(
            addons = listOf(addon),
            collections = listOf(collection),
            localState = LocalHomeCatalogSettingsState(
                disabledKeys = setOf(homeCollectionKey("col-1"))
            )
        )

        assertEquals(2, payload.items.size)
        assertTrue(payload.items.last().isCollection)
        assertEquals("col-1", payload.items.last().collectionId)
        assertFalse(payload.items.last().enabled)
    }

    @Test
    fun `rows of an add-on that is switched off keep their place, name and switch`() {
        val on = testAddon("on", "https://on.example", listOf(row("a"), row("b")))
        val off = testAddon("off", "https://off.example", listOf(row("x"))).copy(enabled = false)
        val account = listOf(item("on", "a", 0), item("off", "x", 1, title = "Mine"), item("on", "b", 2))

        val payload = buildHomeCatalogSyncPayload(
            addons = listOf(on),
            collections = emptyList(),
            localState = LocalHomeCatalogSettingsState(
                orderKeys = listOf(key("on", "b"), key("off", "x"), key("on", "a")),
                disabledKeys = setOf(key("off", "x")),
                customTitles = mapOf(key("off", "x") to "Mine")
            ),
            absentRows = rowsOfAbsentAddons(account, listOf(on, off))
        )

        assertEquals(listOf("b", "x", "a"), payload.items.map { it.catalogId })
        assertEquals(listOf(0, 1, 2), payload.items.map { it.order })
        assertEquals("Mine", payload.items[1].customTitle)
        assertFalse(payload.items[1].enabled)
    }

    @Test
    fun `rows stay while the add-on they may belong to has not been read`() {
        val on = testAddon("on", "https://on.example", listOf(row("a")))
        val account = listOf(item("on", "a", 0), item("late", "x", 1, enabled = false, title = "Mine"))

        assertEquals(listOf(account[1]), rowsOfAbsentAddons(account, listOf(on, unread("https://late.example"))))

        val payload = buildHomeCatalogSyncPayload(listOf(on), emptyList(), LocalHomeCatalogSettingsState(), listOf(account[1]))
        assertEquals(listOf(account[0], account[1]), payload.items)
    }

    @Test
    fun `rows of a removed add-on go, and so does a row its add-on no longer offers`() {
        val on = testAddon("on", "https://on.example", listOf(row("a")))
        val off = testAddon("off", "https://off.example", listOf(row("x"))).copy(enabled = false)
        val account = listOf(item("on", "a", 0), item("on", "gone", 1), item("removed", "x", 2))

        assertEquals(emptyList<SyncCatalogItem>(), rowsOfAbsentAddons(account, listOf(on)))
        assertEquals(emptyList<SyncCatalogItem>(), rowsOfAbsentAddons(account, listOf(on, off)))
        assertEquals(listOf("removed"), rowsOfAbsentAddons(account, listOf(on, unread("https://late.example"))).map { it.addonId })
    }

    @Test
    fun `a collection is never taken from the account's copy`() {
        val account = listOf(SyncCatalogItem(addonId = "", type = "", catalogId = "", isCollection = true, collectionId = "c"))

        assertEquals(emptyList<SyncCatalogItem>(), rowsOfAbsentAddons(account, listOf(unread("https://late.example"))))
    }

    @Test
    fun `only an add-on that is off or unread asks for the account's rows`() {
        val on = testAddon("on", "https://on.example", listOf(row("a")))
        val withoutRows = testAddon("streams", "https://streams.example", emptyList())

        assertFalse(listOf(on, withoutRows).anyWithoutRows())
        assertTrue(listOf(on, withoutRows.copy(enabled = false)).anyWithoutRows())
        assertTrue(listOf(on, unread("https://late.example")).anyWithoutRows())
    }

    @Test
    fun `rows a page could not show go back behind their old neighbour`() {
        val saved = listOf("first", "a", "x", "y", "b", "collection_old")

        assertEquals(listOf("first", "b", "a", "x", "y"), listOf("b", "a").withRowsNotShown(saved, setOf("a", "b")))
        assertEquals(listOf("b", "a"), listOf("b", "a").withRowsNotShown(listOf("a", "b"), setOf("a", "b")))
        assertEquals(listOf("b"), listOf("b").withRowsNotShown(listOf("a", "b"), setOf("a", "b")))
    }

    private fun row(id: String) = CatalogDescriptor(type = ContentType.MOVIE, id = id, name = id, showInHome = true, hasExplicitShowInHome = true)

    private fun key(addonId: String, id: String) = homeCatalogKey(addonId, "movie", id)

    private fun item(addonId: String, id: String, order: Int, enabled: Boolean = true, title: String = "") =
        SyncCatalogItem(addonId = addonId, type = "movie", catalogId = id, enabled = enabled, order = order, customTitle = title)

    private fun unread(url: String) = testAddon(id = url, baseUrl = url, catalogs = emptyList()).copy(version = "")

    private fun testAddon(
        id: String,
        baseUrl: String,
        catalogs: List<CatalogDescriptor>
    ): Addon {
        return Addon(
            id = id,
            name = id,
            displayName = id,
            version = "1.0.0",
            description = null,
            logo = null,
            baseUrl = baseUrl,
            catalogs = catalogs,
            types = listOf(ContentType.MOVIE, ContentType.SERIES),
            resources = listOf(AddonResource(name = "catalog", types = emptyList(), idPrefixes = null))
        )
    }
}
