package com.nuvio.tv.ui.screens.detail

/**
 * Back on a details page, the trackers are asked again only when the player stopped while the page was away: that is
 * when Next to watch can have moved. Opening the page and coming back from a trailer, a cast page or Home ask nothing.
 */
internal fun trackerRefreshOnReturn(playbackStopsWhenLeft: Int?, playbackStopsNow: Int): Boolean =
    playbackStopsWhenLeft != null && playbackStopsNow != playbackStopsWhenLeft
