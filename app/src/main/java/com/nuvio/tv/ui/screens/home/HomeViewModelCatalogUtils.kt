package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.catalogTypeKey
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.stableKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

internal fun HomeViewModel.catalogKey(addonId: String, type: String, catalogId: String): String {
    return catalogRowLegacyKey(addonId, type, catalogId)
}

internal suspend fun HomeViewModel.buildHomeCatalogLoadSignature(addons: List<Addon>): String {
    val disabledKeys = disabledHomeCatalogKeys
    val ratingLimited = isRatingLimited()
    return withContext(Dispatchers.Default) { homeCatalogLoadSignature(addons, disabledKeys, ratingLimited) }
}

/**
 * A fixed-size fingerprint of everything a Home catalogue load depends on. The order of add-ons, catalogues and
 * hidden keys does not change it.
 */
internal fun homeCatalogLoadSignature(
    addons: List<Addon>,
    disabledKeys: Collection<String>,
    ratingLimited: Boolean = false
): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    fun hash(text: String): String = String(digest.digest(text.toByteArray(Charsets.UTF_8)), Charsets.ISO_8859_1)
    val catalogHashes = ArrayList<String>(addons.sumOf { it.catalogs.size })
    addons.forEach { addon ->
        val addonPart = listOf(
            addon.id,
            addon.baseUrl,
            addon.version,
            addon.configVersion?.toString().orEmpty(),
            addon.manifestLanguage.orEmpty(),
            addon.rawTypes.joinToString("|"),
            addon.resources.joinToString("|") { resource ->
                listOf(
                    resource.name,
                    resource.types.joinToString("/"),
                    resource.idPrefixes.orEmpty().joinToString("/")
                ).joinToString(":")
            },
            addon.idPrefixes.joinToString("|")
        ).joinToString("|")
        addon.catalogs.forEach { catalog ->
            val extraSignature = catalog.extra.joinToString(";") { extra ->
                listOf(
                    extra.name,
                    extra.isRequired.toString(),
                    extra.options.orEmpty().joinToString("|"),
                    extra.defaultValue.orEmpty(),
                    extra.optionsLimit?.toString().orEmpty()
                ).joinToString(":")
            }
            catalogHashes += hash(
                listOf(
                    addonPart,
                    catalog.apiType,
                    catalog.id,
                    catalog.name,
                    catalog.showInHome.toString(),
                    catalog.hasExplicitShowInHome.toString(),
                    catalog.pageSize?.toString().orEmpty(),
                    catalog.extraSupported.joinToString("|"),
                    catalog.extraRequired.joinToString("|"),
                    extraSignature
                ).joinToString("|")
            )
        }
    }
    catalogHashes.sort()
    catalogHashes.forEach { digest.update(it.toByteArray(Charsets.ISO_8859_1)) }
    digest.update("::".toByteArray(Charsets.US_ASCII))
    disabledKeys.sorted().forEach { key ->
        digest.update(key.toByteArray(Charsets.UTF_8))
        digest.update(','.code.toByte())
    }
    if (ratingLimited) digest.update("::limited".toByteArray(Charsets.US_ASCII))
    return java.math.BigInteger(1, digest.digest()).toString(16)
}

internal fun HomeViewModel.registerCatalogLoadJob(job: Job) {
    synchronized(activeCatalogLoadJobs) {
        activeCatalogLoadJobs.add(job)
    }
    job.invokeOnCompletion {
        synchronized(activeCatalogLoadJobs) {
            activeCatalogLoadJobs.remove(job)
        }
    }
}

internal fun HomeViewModel.cancelInFlightCatalogLoads() {
    val jobsToCancel = synchronized(activeCatalogLoadJobs) {
        activeCatalogLoadJobs.toList().also { activeCatalogLoadJobs.clear() }
    }
    jobsToCancel.forEach { it.cancel() }
}

private fun HomeViewModel.reindexCatalogRow(
    key: String,
    previousRow: CatalogRow?,
    updatedRow: CatalogRow?
) {
    previousRow?.items?.forEach { item ->
        val keys = catalogItemKeyIndex[item.id] ?: return@forEach
        keys.remove(key)
        if (keys.isEmpty()) {
            catalogItemKeyIndex.remove(item.id)
        }
    }

    updatedRow?.items?.forEach { item ->
        catalogItemKeyIndex.getOrPut(item.id) { LinkedHashSet() }.add(key)
    }
}

internal fun HomeViewModel.hasAnyCatalogRows(): Boolean = synchronized(catalogStateLock) {
    catalogsMap.isNotEmpty()
}

internal fun HomeViewModel.hasRenderableCatalogRows(): Boolean = synchronized(catalogStateLock) {
    catalogsMap.values.any { it.items.isNotEmpty() }
}

internal fun HomeViewModel.isCatalogOrderEmpty(): Boolean = synchronized(catalogStateLock) {
    catalogOrder.isEmpty()
}

internal fun HomeViewModel.hasCatalogOrderEntries(): Boolean = synchronized(catalogStateLock) {
    catalogOrder.isNotEmpty()
}

internal fun HomeViewModel.readCatalogRow(key: String): CatalogRow? = synchronized(catalogStateLock) {
    catalogsMap[key]
}

internal fun HomeViewModel.replaceCatalogRow(key: String, row: CatalogRow) {
    synchronized(catalogStateLock) {
        val previousRow = catalogsMap[key]
        val previousById = previousRow?.items?.associateBy { it.id }
        val mergedItems = if (previousById != null) {
            row.items.map { newItem ->
                val prev = previousById[newItem.id]
                if (prev?.mdbListRatings != null && newItem.mdbListRatings == null) {
                    newItem.copy(
                        mdbListRatings = prev.mdbListRatings,
                        mdbListRatingOrder = prev.mdbListRatingOrder,
                        imdbRating = prev.mdbListRatings.imdb?.toFloat() ?: newItem.imdbRating
                    )
                } else newItem
            }
        } else row.items
        val mergedRow = if (mergedItems !== row.items) row.copy(items = mergedItems) else row
        catalogsMap.put(key, mergedRow)
        reindexCatalogRow(key, previousRow, mergedRow)
    }
}

internal inline fun HomeViewModel.updateCatalogRow(
    key: String,
    transform: (CatalogRow) -> CatalogRow
): CatalogRow? {
    return synchronized(catalogStateLock) {
        val currentRow = catalogsMap[key] ?: return@synchronized null
        val updatedRow = transform(currentRow)
        if (updatedRow != currentRow) {
            catalogsMap[key] = updatedRow
            reindexCatalogRow(key, currentRow, updatedRow)
        }
        updatedRow
    }
}

internal fun HomeViewModel.clearCatalogData() {
    synchronized(catalogStateLock) {
        catalogsMap.clear()
        catalogItemKeyIndex.clear()
        truncatedRowCache.clear()
        pendingLazyCatalogs.clear()
        placeholderDescriptors.clear()
    }
    lazyLoadRequestedKeys.clear()
}

internal fun HomeViewModel.snapshotCatalogKeys(): Set<String> = synchronized(catalogStateLock) {
    catalogsMap.keys.toSet()
}

internal fun HomeViewModel.snapshotCatalogState(): Pair<List<String>, Map<String, CatalogRow>> = synchronized(catalogStateLock) {
    catalogOrder.toList() to catalogsMap.toMap()
}

// A title can be in several rows with different data: prefer the row the user is on.
internal fun HomeViewModel.findCatalogItemById(itemId: String): MetaPreview? = synchronized(catalogStateLock) {
    val rows = catalogItemKeyIndex[itemId]?.toList().orEmpty().mapNotNull { catalogsMap[it] }
    val focusedRow = liveFocusedRowKey?.let { key -> rows.firstOrNull { it.stableKey() == key } }
    (listOfNotNull(focusedRow) + rows).firstNotNullOfOrNull { row ->
        row.items.firstOrNull { it.id == itemId }
    }
}

internal inline fun HomeViewModel.updateIndexedCatalogItem(
    itemId: String,
    transform: (MetaPreview) -> MetaPreview
): Boolean {
    return synchronized(catalogStateLock) {
        val rowKeys = catalogItemKeyIndex[itemId]?.toList().orEmpty()
        var changed = false

        rowKeys.forEach { key ->
            val row = catalogsMap[key] ?: return@forEach
            val itemIndex = row.items.indexOfFirst { it.id == itemId }
            if (itemIndex < 0) return@forEach

            val updatedItem = transform(row.items[itemIndex])
            if (updatedItem == row.items[itemIndex]) return@forEach

            val mutableItems = row.items.toMutableList()
            mutableItems[itemIndex] = updatedItem
            catalogsMap[key] = row.copy(items = mutableItems)
            truncatedRowCache.remove(key)
            changed = true
        }

        changed
    }
}

internal fun HomeViewModel.getTruncatedRowCacheEntry(key: String): HomeViewModel.TruncatedRowCacheEntry? = synchronized(catalogStateLock) {
    truncatedRowCache[key]
}

internal fun HomeViewModel.putTruncatedRowCacheEntry(key: String, entry: HomeViewModel.TruncatedRowCacheEntry) {
    synchronized(catalogStateLock) {
        truncatedRowCache[key] = entry
    }
}

internal fun HomeViewModel.removeTruncatedRowCacheEntry(key: String) {
    synchronized(catalogStateLock) {
        truncatedRowCache.remove(key)
    }
}

internal fun HomeViewModel.rebuildCatalogOrder(addons: List<Addon>) {
    val homeCatalogOrderKeys = builtInCatalogs.withDefaultFirst(homeCatalogOrderKeys)
    val defaultOrder = buildDefaultCatalogOrder(addons)
    val collectionKeys = collectionsCache.map { "collection_${it.id}" }
    val allAvailable = (defaultOrder + collectionKeys).toSet()

    if (followAddonsOrderEnabled) {
        // In follow addons order mode, addon catalogs always stay in manifest order.
        // Collections are positioned based on their relative position in saved order.
        val savedValid = homeCatalogOrderKeys
            .asSequence()
            .filter { it in allAvailable }
            .distinct()
            .toList()

        val collectionKeysSet = collectionKeys.toSet()

        if (savedValid.isNotEmpty()) {
            val result = mergeFollowingAddonOrder(savedValid, defaultOrder, collectionKeys, collectionKeysSet)

            // Normalize: push collections that ended up mid-addon-block to the block boundary
            val addonKeyToOwner = buildAddonKeyOwnerMap(addons)
            val normalized = normalizeCollectionBoundaries(result, addonKeyToOwner)

            synchronized(catalogStateLock) {
                catalogOrder.clear()
                catalogOrder.addAll(normalized)
            }
        } else {
            // No saved order - manifest order + collections at end
            synchronized(catalogStateLock) {
                catalogOrder.clear()
                catalogOrder.addAll(defaultOrder + collectionKeys)
            }
        }
    } else {
        val savedValid = homeCatalogOrderKeys
            .asSequence()
            .filter { it in allAvailable }
            .distinct()
            .toList()

        val savedSet = savedValid.toSet()
        val unsavedCatalogs = defaultOrder.filterNot { it in savedSet }
        val unsavedCollections = collectionKeys.filterNot { it in savedSet }
        val mergedOrder = savedValid + unsavedCatalogs + unsavedCollections

        synchronized(catalogStateLock) {
            catalogOrder.clear()
            catalogOrder.addAll(mergedOrder)
        }
    }
}

/**
 * Follow add-on order: add-on catalogs keep manifest order, collections sit where the saved order put them.
 * Sets and an index keep it linear, so set-ups with thousands of catalogues stay quick on the screen thread.
 */
internal fun mergeFollowingAddonOrder(
    savedValid: List<String>,
    defaultOrder: List<String>,
    collectionKeys: List<String>,
    collectionKeysSet: Set<String> = collectionKeys.toSet()
): List<String> {
    val result = mutableListOf<String>()
    val inResult = HashSet<String>()
    val defaultIndex = HashMap<String, Int>(defaultOrder.size * 2)
    defaultOrder.forEachIndexed { index, key -> defaultIndex.putIfAbsent(key, index) }
    var addonPointer = 0

    for (savedKey in savedValid) {
        if (savedKey in collectionKeysSet) {
            if (inResult.add(savedKey)) result.add(savedKey)
        } else {
            // Addon catalog - advance manifest pointer to include all up to this one
            val targetIdx = defaultIndex[savedKey] ?: -1
            if (targetIdx >= 0) {
                while (addonPointer <= targetIdx) {
                    val ak = defaultOrder[addonPointer]
                    if (inResult.add(ak)) {
                        result.add(ak)
                    }
                    addonPointer++
                }
            }
        }
    }
    // Append remaining addon keys
    while (addonPointer < defaultOrder.size) {
        val ak = defaultOrder[addonPointer]
        if (inResult.add(ak)) {
            result.add(ak)
        }
        addonPointer++
    }
    // Append any collections not in saved order
    for (ck in collectionKeys) {
        if (inResult.add(ck)) {
            result.add(ck)
        }
    }
    return result
}

private fun HomeViewModel.buildDefaultCatalogOrder(addons: List<Addon>): List<String> {
    val orderedKeys = LinkedHashSet<String>()
    addons.forEach { addon ->
        addon.catalogs
            .filterNot {
                !it.shouldShowOnHome() || isCatalogDisabled(
                    addonBaseUrl = addon.baseUrl,
                    addonId = addon.id,
                    type = it.apiType,
                    catalogId = it.id,
                    catalogName = it.name
                )
            }
            .forEach { catalog ->
                val key = catalogKey(
                    addonId = addon.id,
                    type = catalog.apiType,
                    catalogId = catalog.id
                )
                orderedKeys.add(key)
            }
    }
    return orderedKeys.toList()
}

internal fun HomeViewModel.isCatalogDisabled(
    addonBaseUrl: String,
    addonId: String,
    type: String,
    catalogId: String,
    catalogName: String
): Boolean = isHomeCatalogDisabled(
    disabledHomeCatalogKeys = disabledHomeCatalogKeys,
    addonBaseUrl = addonBaseUrl,
    addonId = addonId,
    type = type,
    catalogId = catalogId,
    catalogName = catalogName
)

internal fun HomeViewModel.disableCatalogKey(
    addonBaseUrl: String,
    type: String,
    catalogId: String,
    catalogName: String
): String = disableHomeCatalogKey(addonBaseUrl, type, catalogId, catalogName)

internal fun disableHomeCatalogKey(
    addonBaseUrl: String,
    type: String,
    catalogId: String,
    catalogName: String
): String {
    return "${addonBaseUrl}_${catalogTypeKey(type)}_${catalogId}_${catalogName}"
}

internal fun isHomeCatalogDisabled(
    disabledHomeCatalogKeys: Set<String>,
    addonBaseUrl: String,
    addonId: String,
    type: String,
    catalogId: String,
    catalogName: String
): Boolean {
    if (disableHomeCatalogKey(addonBaseUrl, type, catalogId, catalogName) in disabledHomeCatalogKeys) {
        return true
    }
    // Backward compatibility with previously stored keys.
    return catalogRowLegacyKey(addonId, type, catalogId) in disabledHomeCatalogKeys
}

internal fun collectHomeCatalogsToLoad(
    addons: List<Addon>,
    disabledHomeCatalogKeys: Set<String>,
    heroCatalogKeys: Set<String>
): Pair<List<Pair<Addon, CatalogDescriptor>>, List<Pair<Addon, CatalogDescriptor>>> {
    val catalogsToLoad = addons.flatMap { addon ->
        addon.catalogs
            .filterNot { catalog ->
                !catalog.shouldShowOnHome() || isHomeCatalogDisabled(
                    disabledHomeCatalogKeys = disabledHomeCatalogKeys,
                    addonBaseUrl = addon.baseUrl,
                    addonId = addon.id,
                    type = catalog.apiType,
                    catalogId = catalog.id,
                    catalogName = catalog.name
                )
            }
            .map { catalog -> addon to catalog }
    }

    val alreadyLoadingKeys = catalogsToLoad.map { (addon, catalog) ->
        catalogRowLegacyKey(addonId = addon.id, type = catalog.apiType, catalogId = catalog.id)
    }.toSet()

    val heroOnlyCatalogs = if (heroCatalogKeys.isNotEmpty()) {
        addons.flatMap { addon ->
            addon.catalogs
                .filter { catalog ->
                    val key = catalogRowLegacyKey(addonId = addon.id, type = catalog.apiType, catalogId = catalog.id)
                    key in heroCatalogKeys && key !in alreadyLoadingKeys && !catalog.isSearchOnlyCatalog()
                }
                .map { catalog -> addon to catalog }
        }
    } else {
        emptyList()
    }

    return catalogsToLoad to heroOnlyCatalogs
}

internal fun splitEagerHomeCatalogs(
    catalogsToLoad: List<Pair<Addon, CatalogDescriptor>>,
    heroCatalogKeys: Set<String>,
    homeLayout: HomeLayout,
    eagerCount: Int = HOME_EAGER_CATALOG_COUNT,
    gridEagerLimit: Int? = null
): Pair<List<Pair<Addon, CatalogDescriptor>>, List<Pair<Addon, CatalogDescriptor>>> {
    return if (homeLayout == HomeLayout.GRID) {
        if (gridEagerLimit != null) {
            catalogsToLoad.take(gridEagerLimit) to catalogsToLoad.drop(gridEagerLimit)
        } else {
            catalogsToLoad to emptyList()
        }
    } else {
        catalogsToLoad.withIndex()
            .partition { (index, entry) ->
                val (addon, catalog) = entry
                index < eagerCount ||
                    catalogRowLegacyKey(addonId = addon.id, type = catalog.apiType, catalogId = catalog.id) in heroCatalogKeys
            }
            .let { (eager, lazy) -> eager.map { it.value } to lazy.map { it.value } }
    }
}

internal fun CatalogDescriptor.shouldShowOnHome(): Boolean {
    if (isSearchOnlyCatalog()) return false
    return !hasExplicitShowInHome || showInHome
}

internal fun MetaPreview.hasHeroArtwork(): Boolean {
    return !background.isNullOrBlank()
}

private val CATALOG_YEAR_REGEX = Regex("\\b(19|20)\\d{2}\\b")

internal fun HomeViewModel.extractYear(releaseInfo: String?): String? {
    if (releaseInfo.isNullOrBlank()) return null
    return CATALOG_YEAR_REGEX.find(releaseInfo)?.value
}

private fun buildAddonKeyOwnerMap(addons: List<Addon>): Map<String, String> {
    val map = mutableMapOf<String, String>()
    addons.forEach { addon ->
        addon.catalogs.forEach { catalog ->
            val key = catalogRowLegacyKey(addon.id, catalog.apiType, catalog.id)
            map[key] = addon.id
        }
    }
    return map
}

private fun normalizeCollectionBoundaries(
    order: List<String>,
    addonKeyToOwner: Map<String, String>
): List<String> {
    val result = order.toMutableList()
    var changed = true
    while (changed) {
        changed = false
        var i = 0
        while (i < result.size) {
            val key = result[i]
            if (!key.startsWith("collection_")) {
                i++
                continue
            }
            val prevOwner = findOwnerBefore(result, i, addonKeyToOwner)
            val nextOwner = findOwnerAfter(result, i, addonKeyToOwner)
            if (prevOwner != null && nextOwner != null && prevOwner == nextOwner) {
                // Collection is mid-block, push to end of this addon block
                result.removeAt(i)
                var insertPos = i
                while (insertPos < result.size &&
                    !result[insertPos].startsWith("collection_") &&
                    addonKeyToOwner[result[insertPos]] == prevOwner
                ) {
                    insertPos++
                }
                result.add(insertPos, key)
                if (insertPos != i) changed = true
                i++
            } else {
                i++
            }
        }
    }
    return result
}

private fun findOwnerBefore(order: List<String>, index: Int, owners: Map<String, String>): String? {
    for (j in index - 1 downTo 0) {
        if (!order[j].startsWith("collection_")) return owners[order[j]]
    }
    return null
}

private fun findOwnerAfter(order: List<String>, index: Int, owners: Map<String, String>): String? {
    for (j in index + 1 until order.size) {
        if (!order[j].startsWith("collection_")) return owners[order[j]]
    }
    return null
}

/** The app and navigation frames that asked for a Home view model, for telling a second one apart in a log. */
internal fun homeViewModelCaller(frames: Array<StackTraceElement> = Throwable().stackTrace): String =
    frames.asSequence()
        .filter { f -> f.className.let { it.startsWith("com.nuvio.") || it.startsWith("androidx.navigation.") } }
        .filterNot { it.className.startsWith("com.nuvio.tv.ui.screens.home.HomeViewModel") }
        .take(6)
        .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        .ifEmpty { "unknown" }
