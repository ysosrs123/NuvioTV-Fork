package com.nuvio.tv.livetv.calendar

import com.nuvio.tv.data.mdblist.MDBLIST_DYNAMIC_LIST_KEY_PREFIX
import com.nuvio.tv.data.mdblist.MDBLIST_EXTERNAL_LIST_KEY_PREFIX
import com.nuvio.tv.data.mdblist.MDBLIST_LIKED_LIST_KEY_PREFIX
import com.nuvio.tv.domain.model.LibraryEntry

private val discoveryLists = listOf(MDBLIST_DYNAMIC_LIST_KEY_PREFIX, MDBLIST_EXTERNAL_LIST_KEY_PREFIX, MDBLIST_LIKED_LIST_KEY_PREFIX)

internal fun LibraryEntry.isSavedCalendarSeries(): Boolean =
    (type.equals("series", true) || type.equals("tv", true)) &&
        (listKeys.isEmpty() || listKeys.any { key -> discoveryLists.none(key::startsWith) })

internal fun LibraryEntry.seriesAliases() = listOfNotNull(id, imdbId, tmdbId?.let { "tmdb:$it" },
    traktId?.let { "trakt:$it" }, simklId?.let { "simkl:$it" })
