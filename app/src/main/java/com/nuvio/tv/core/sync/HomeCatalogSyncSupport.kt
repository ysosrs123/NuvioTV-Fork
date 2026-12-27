package com.nuvio.tv.core.sync

import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.domain.model.catalogTypeKey
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.core.catalog.BuiltInCatalogs
import com.nuvio.tv.domain.model.WatchedTitlesMode
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.model.isHomeRequestEligible

internal data class LocalHomeCatalogSettingsState(
    val orderKeys: List<String> = emptyList(),
    val disabledKeys: Set<String> = emptySet(),
    val customTitles: Map<String, String> = emptyMap(),
    val hideUnreleasedContent: Boolean = false,
    val watchedTitlesMode: WatchedTitlesMode = WatchedTitlesMode.SHOW,
    val hidePlanToWatch: Boolean = false,
    val hideWatching: Boolean = false
)

private data class HomeCatalogSyncEntry(
    val key: String,
    val addonId: String = "",
    val addonBaseUrl: String = "",
    val type: String = "",
    val catalogId: String = "",
    val catalogName: String = "",
    val isCollection: Boolean = false,
    val collectionId: String = ""
)

internal fun homeCatalogKey(addonId: String, type: String, catalogId: String): String {
    return catalogRowLegacyKey(addonId, type, catalogId)
}

internal fun homeCollectionKey(collectionId: String): String {
    return "collection_${collectionId}"
}

internal fun isDeviceOnlyCatalogKey(key: String): Boolean =
    ServerCatalog.isServerKey(key) || BuiltInCatalogs.isBuiltInKey(key)

internal fun List<String>.withLocalServerKeys(local: List<String>): List<String> =
    local.withIndex()
        .filter { isDeviceOnlyCatalogKey(it.value) }
        .fold(filterNot(::isDeviceOnlyCatalogKey).toMutableList()) { keys, (index, key) ->
            keys.apply { add(index.coerceAtMost(size), key) }
        }

/** Rows kept on this device are never in a list from elsewhere, so their on/off stays as set here. */
internal fun withLocalDeviceOnlyDisabled(incoming: Iterable<String>, local: Iterable<String>): List<String> =
    (incoming.filterNot(::isDeviceOnlyCatalogKey) + local.filter(::isDeviceOnlyCatalogKey)).distinct()

private const val COLLECTION_KEY_PREFIX = "collection_"

/**
 * An order made from the rows a page could show, with the [saved] rows it couldn't put back behind their old
 * neighbours. Their add-on or server may be switched off or out of reach just now.
 */
internal fun List<String>.withRowsNotShown(saved: List<String>, shown: Set<String>): List<String> {
    val order = toMutableList()
    val present = order.toHashSet()
    var neighbour: String? = null
    for (key in saved) {
        if (key !in present && key !in shown && !key.startsWith(COLLECTION_KEY_PREFIX)) {
            order.add(neighbour?.let { order.indexOf(it) + 1 } ?: 0, key)
            present += key
        }
        if (key in present) neighbour = key
    }
    return order
}

/** An installed add-on whose manifest hasn't been read, so neither its id nor its rows are known. */
private val Addon.isUnread: Boolean
    get() = version.isEmpty() && catalogs.isEmpty() && id == baseUrl

internal fun List<Addon>.anyWithoutRows(): Boolean = any { !it.enabled || it.isUnread }

/**
 * The [account]'s rows whose add-on is installed here but switched off or not read yet. While one add-on is unread,
 * a row nobody here knows may be its row, so it stays.
 */
internal fun rowsOfAbsentAddons(account: List<SyncCatalogItem>, addons: List<Addon>): List<SyncCatalogItem> {
    val unread = addons.any { it.isUnread }
    val off = addons.filter { !it.enabled && !it.isUnread }.mapTo(HashSet()) { it.id }
    val on = addons.filter { it.enabled && !it.isUnread }.mapTo(HashSet()) { it.id }
    return account.filter { !it.isCollection && it.addonId !in on && (it.addonId in off || unread) }
}

internal fun homeLegacyDisabledCatalogKey(
    addonBaseUrl: String,
    type: String,
    catalogId: String,
    catalogName: String
): String {
    return "${addonBaseUrl}_${catalogTypeKey(type)}_${catalogId}_${catalogName}"
}

internal fun hasLegacyHomeCatalogDisabledKeyFormat(key: String): Boolean {
    return key.contains("://")
}

internal fun isHomeCatalogDisabled(
    disabledKeys: Set<String>,
    addonId: String,
    addonBaseUrl: String,
    type: String,
    catalogId: String,
    catalogName: String
): Boolean {
    return homeCatalogKey(addonId, type, catalogId) in disabledKeys ||
        homeLegacyDisabledCatalogKey(addonBaseUrl, type, catalogId, catalogName) in disabledKeys
}

internal fun buildHomeCatalogSyncPayload(
    addons: List<Addon>,
    collections: List<Collection>,
    localState: LocalHomeCatalogSettingsState,
    absentRows: List<SyncCatalogItem> = emptyList()
): SyncHomeCatalogPayload {
    val catalogEntries = buildCatalogEntries(addons)
    val absentByKey = absentRows.associateBy { homeCatalogKey(it.addonId, it.type, it.catalogId) } -
        catalogEntries.mapTo(HashSet()) { it.key }
    val collectionEntries = collections.map { collection ->
        HomeCatalogSyncEntry(
            key = homeCollectionKey(collection.id),
            isCollection = true,
            collectionId = collection.id
        )
    }
    val entryByKey = (catalogEntries + collectionEntries).associateBy { it.key }
    val catalogKeys = catalogEntries.map { it.key }
    val collectionKeys = collectionEntries.map { it.key }

    val savedValid = localState.orderKeys
        .asSequence()
        .filter { it in entryByKey || it in absentByKey }
        .distinct()
        .toList()
    val savedSet = savedValid.toSet()
    val mergedOrder = savedValid +
        catalogKeys.filterNot { it in savedSet } +
        collectionKeys.filterNot { it in savedSet } +
        absentByKey.keys.filterNot { it in savedSet }

    val items = mergedOrder.mapIndexedNotNull { index, key ->
        absentByKey[key]?.let { row ->
            return@mapIndexedNotNull if (key in savedSet || key in localState.disabledKeys) {
                row.copy(enabled = key !in localState.disabledKeys, order = index, customTitle = localState.customTitles[key].orEmpty())
            } else {
                row.copy(order = index)
            }
        }
        val entry = entryByKey[key] ?: return@mapIndexedNotNull null
        if (entry.isCollection) {
            SyncCatalogItem(
                addonId = "",
                type = "",
                catalogId = "",
                enabled = key !in localState.disabledKeys,
                order = index,
                customTitle = localState.customTitles[key].orEmpty(),
                isCollection = true,
                collectionId = entry.collectionId
            )
        } else {
            SyncCatalogItem(
                addonId = entry.addonId,
                type = entry.type,
                catalogId = entry.catalogId,
                enabled = !isHomeCatalogDisabled(
                    disabledKeys = localState.disabledKeys,
                    addonId = entry.addonId,
                    addonBaseUrl = entry.addonBaseUrl,
                    type = entry.type,
                    catalogId = entry.catalogId,
                    catalogName = entry.catalogName
                ),
                order = index,
                customTitle = localState.customTitles[key].orEmpty(),
                isCollection = false,
                collectionId = ""
            )
        }
    }

    return SyncHomeCatalogPayload(
        hideUnreleasedContent = localState.hideUnreleasedContent,
        watchedTitlesMode = localState.watchedTitlesMode.name,
        hidePlanToWatch = localState.hidePlanToWatch,
        hideWatching = localState.hideWatching,
        items = items
    )
}

private fun buildCatalogEntries(addons: List<Addon>): List<HomeCatalogSyncEntry> {
    val entries = mutableListOf<HomeCatalogSyncEntry>()
    val seenKeys = mutableSetOf<String>()

    addons.enabledAddons().forEach { addon ->
        addon.catalogs
            .filter { it.shouldShowOnHomeForSync() }
            .forEach { catalog ->
                val key = homeCatalogKey(addon.id, catalog.apiType, catalog.id)
                if (seenKeys.add(key)) {
                    entries.add(
                        HomeCatalogSyncEntry(
                            key = key,
                            addonId = addon.id,
                            addonBaseUrl = addon.baseUrl,
                            type = catalog.apiType,
                            catalogId = catalog.id,
                            catalogName = catalog.name
                        )
                    )
                }
            }
    }

    return entries
}

private fun CatalogDescriptor.shouldShowOnHomeForSync(): Boolean {
    if (isSearchOnlyCatalog()) return false
    if (hasExplicitShowInHome) return showInHome
    return isHomeRequestEligible()
}
