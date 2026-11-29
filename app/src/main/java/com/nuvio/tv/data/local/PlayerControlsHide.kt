package com.nuvio.tv.data.local

object PlayerControlsHide {
    const val DEFAULT_SECONDS = 8
    val choicesSeconds = listOf(3, 5, 8, 12)

    fun sanitize(seconds: Int?): Int =
        seconds?.takeIf { it in choicesSeconds } ?: DEFAULT_SECONDS

    fun delayMs(seconds: Int): Long = sanitize(seconds) * 1000L

    /** With the skip bar off a tap shows nothing; a held button still shows where it is going. */
    fun skipBarShows(enabled: Boolean, held: Boolean, alreadyShown: Boolean): Boolean =
        enabled || held || alreadyShown
}
