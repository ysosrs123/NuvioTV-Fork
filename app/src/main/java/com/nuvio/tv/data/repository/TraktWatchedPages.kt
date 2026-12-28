package com.nuvio.tv.data.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Failed or shifting pages must not replace a complete watched-history snapshot. */
internal suspend fun <T> fetchTraktWatchedPages(
    maxPages: Int,
    fetch: suspend (Int) -> Pair<List<T>, Int?>?
): List<T>? {
    val (first, advertised) = fetch(1) ?: return null
    if (first.isEmpty()) return first
    val result = first.toMutableList()
    if (advertised == null) {
        // Some Trakt responses omit the page count and return short intermediate pages.
        for (page in 2..maxPages) {
            val (items, count) = fetch(page) ?: return null
            result += items
            if (items.isEmpty() || (count != null && page >= count)) return result
        }
        return null
    }
    if (advertised !in 1..maxPages) return null
    for (pages in (2..advertised).chunked(4)) {
        val batch = coroutineScope { pages.map { page -> async { fetch(page) } }.awaitAll() }
        for (response in batch) {
            val (items, count) = response ?: return null
            if (items.isEmpty() || (count != null && count != advertised)) return null
            result += items
        }
    }
    return result
}
