package com.nuvio.tv.ui.screens.player

import androidx.media3.common.PlaybackException

/**
 * A source Arc chose itself that still answers a server error (500, 502, 503, 504) before the first picture, after the
 * loader has spent its own retries, is left for the next source. A source the viewer picked, a 503 that names a wait,
 * a rate limit and anything after the first picture keep the usual recovery.
 */
internal object ServerErrorStartMoveOn {
    private val SERVER_ERRORS = setOf(500, 502, 503, 504)

    fun applies(
        errorCode: Int,
        httpStatus: Int?,
        retryAfter: String?,
        chosenByArc: Boolean,
        firstFrameRendered: Boolean
    ): Boolean {
        if (!chosenByArc || firstFrameRendered) return false
        if (errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) return false
        if (httpStatus == null || httpStatus !in SERVER_ERRORS) return false
        return !(httpStatus == 503 && !retryAfter.isNullOrBlank())
    }

    /** False when the rule does not apply or no other source could be started: the caller goes on as before. */
    inline fun movesOn(
        errorCode: Int,
        httpStatus: Int?,
        retryAfter: String?,
        chosenByArc: Boolean,
        firstFrameRendered: Boolean,
        startNextSource: () -> Boolean
    ): Boolean =
        applies(errorCode, httpStatus, retryAfter, chosenByArc, firstFrameRendered) && startNextSource()
}
