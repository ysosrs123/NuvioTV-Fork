package com.nuvio.tv.core.calendar

/** What the Home Coming up row shows from the Calendar; the Calendar itself follows everything as before. */
data class ComingUpFilter(
    val onHoldShows: Boolean = true,
    val notStartedShows: Boolean = true,
    val films: Boolean = true
) {
    val showsEverything: Boolean get() = onHoldShows && notStartedShows && films
}

/**
 * A show put on hold on Simkl counts as on hold even when it was partly watched elsewhere. A show counts as not started
 * when it is only saved (watchlist, Plan to watch, Planning, the library or a list) and nothing of it was watched.
 * Shows with the bell on always stay, and so do shows that come only from the Upcoming row (no origins), as those are
 * in Continue Watching.
 */
fun ComingUpFilter.keeps(record: CalendarTitleRecord): Boolean {
    if (showsEverything || CalendarOrigin.BELL in record.origins) return true
    if (record.type == CalendarTitleType.MOVIE) return films
    if (!onHoldShows && CalendarOrigin.SIMKL_ON_HOLD in record.origins) return false
    if (!notStartedShows && record.origins.isNotEmpty() && record.origins.none { it.started }) return false
    return true
}
