package com.nuvio.tv.ui.screens.player

/**
 * The dot beside the Underruns row. On a direct compressed track the player compares samples written with the TV's own
 * play position, so a coarse position counts underruns nobody hears. When the track itself reports none, the numbers
 * stay and the row carries no warning.
 */
internal fun underrunDot(playerCount: Int, trackCount: Int?, directTrack: Boolean, recency: StatsDot): StatsDot = when {
    trackCount != null && trackCount > playerCount -> StatsDot.WARN
    directTrack && trackCount == 0 && playerCount > 0 -> StatsDot.NONE
    else -> recency
}
