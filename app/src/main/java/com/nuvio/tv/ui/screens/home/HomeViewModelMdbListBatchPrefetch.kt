package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

private const val ROW_FOCUS_DEBOUNCE_MS = 250L

internal fun HomeViewModel.onFocusedRowChangedForMdbBatch(rowKey: String?) {
    if (rowKey == null || !isMdbBatchPrefetchWanted()) return

    val isFirst = !mdbBatchHasFired
    mdbBatchRowFocusJob?.cancel()
    mdbBatchRowFocusJob = viewModelScope.launch(Dispatchers.IO) {
        if (!mdbListRepository.isAvailable(currentMdbListSettings)) return@launch
        if (!isFirst) delay(ROW_FOCUS_DEBOUNCE_MS)
        mdbBatchHasFired = true
        batchFetchRatingsForRowAndNext(rowKey)
    }
}

internal fun HomeViewModel.onCatalogRowItemsChanged(rowKey: String) {
    if (!isMdbBatchPrefetchWanted()) return

    viewModelScope.launch(Dispatchers.IO) {
        if (!mdbListRepository.isAvailable(currentMdbListSettings)) return@launch
        val row = readCatalogRow(rowKey) ?: return@launch
        val newItems = row.items.filter { it.mdbListRatings == null && it.id !in mdbBatchNegativeIds }
        if (newItems.isEmpty()) return@launch
        batchFetchRatingsForItems(newItems)
    }
}

internal suspend fun HomeViewModel.batchFetchRatingsForRowAndNext(focusedRowKey: String) {
    if (focusedRowKey == MODERN_CONTINUE_WATCHING_ROW_KEY ||
        focusedRowKey == MODERN_UPCOMING_ROW_KEY ||
        focusedRowKey == MODERN_COMING_UP_ROW_KEY
    ) return

    val allRows = _modernHomePresentation.value.rows.list
    val focusedIdx = allRows.indexOfFirst { it.key == focusedRowKey }
    if (focusedIdx < 0) return

    val targetRowKeys = mutableListOf(focusedRowKey)
    for (i in (focusedIdx + 1) until allRows.size) {
        val nextRow = allRows[i]
        if (nextRow.key != MODERN_CONTINUE_WATCHING_ROW_KEY &&
            nextRow.key != MODERN_UPCOMING_ROW_KEY &&
            nextRow.key != MODERN_COMING_UP_ROW_KEY
        ) {
            targetRowKeys.add(nextRow.key)
            break
        }
    }

    val itemsToFetch = mutableListOf<MetaPreview>()
    for (rk in targetRowKeys) {
        val carouselRow = allRows.firstOrNull { it.key == rk } ?: continue
        for (carouselItem in carouselRow.items.list) {
            val meta = carouselItem.metaPreview ?: continue
            if (meta.id in mdbBatchNegativeIds) continue
            val current = findCatalogItemById(meta.id)
            if (current?.mdbListRatings != null) continue
            itemsToFetch.add(current ?: meta)
        }
    }

    if (itemsToFetch.isEmpty()) return
    batchFetchRatingsForItems(itemsToFetch)
}

internal suspend fun HomeViewModel.batchFetchRatingsForItems(items: List<MetaPreview>) {
    if (items.isEmpty()) return
    val batchToken = Any()
    val toFetch = items.distinctBy { it.id }.filter { item ->
        item.id !in mdbBatchNegativeIds && mdbBatchInFlightOwners.putIfAbsent(item.id, batchToken) == null
    }
    if (toFetch.isEmpty()) return

    // Answers are applied together a few times a second: each update rebuilds the home rows.
    val pending = ConcurrentHashMap<String, MDBListRatings>()
    fun flushPending() {
        val batch = pending.keys.toList().mapNotNull { id -> pending.remove(id)?.let { id to it } }.toMap()
        runCatching { updateCatalogItemsMdbListRatings(batch) }
    }
    try {
        coroutineScope {
            val flusher = launch {
                while (true) {
                    delay(MDB_BATCH_FLUSH_INTERVAL_MS)
                    flushPending()
                }
            }
            toFetch.map { item ->
                async(Dispatchers.IO) {
                    try {
                        val result = mdbListRepository.getRatingsForMeta(
                            meta = item.toMdbMeta(),
                            fallbackItemId = item.id,
                            fallbackItemType = item.apiType
                        )
                        if (result != null) {
                            pending[item.id] = result.ratings
                        } else {
                            mdbBatchNegativeIds.add(item.id)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }.awaitAll()
            flusher.cancel()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    } finally {
        try {
            flushPending()
        } finally {
            toFetch.forEach { mdbBatchInFlightOwners.remove(it.id, batchToken) }
        }
    }
}

private const val MDB_BATCH_FLUSH_INTERVAL_MS = 250L

private fun HomeViewModel.isMdbBatchPrefetchWanted(): Boolean =
    currentMdbListSettings.enabled && currentMdbListSettings.showOnHero

private fun MetaPreview.toMdbMeta(): Meta = Meta(
    id = id,
    type = type,
    name = name,
    poster = poster,
    posterShape = posterShape,
    background = background,
    logo = logo,
    description = description,
    releaseInfo = releaseInfo,
    imdbRating = imdbRating,
    scoreSource = scoreSource,
    genres = genres,
    runtime = runtime,
    director = director,
    cast = emptyList(),
    videos = emptyList(),
    country = country,
    awards = null,
    language = language,
    links = links
)
