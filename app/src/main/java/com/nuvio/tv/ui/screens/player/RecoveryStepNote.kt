package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent

/** One recorder line per recovery step, so a report shows what followed a player error. */
internal object RecoveryStepNote {
    const val SAME_LINK_REBUILD = "same_link_rebuild"
    const val SAME_PLAYER_RETRY = "same_player_retry"
    const val NEXT_SOURCE = "next_source"
    const val TO_MPV = "to_mpv"

    fun line(step: String, reason: String? = null): String {
        val cleanReason = reason?.filter { it.isLetterOrDigit() || it == '_' || it == '-' }?.take(MAX_REASON_CHARS)
        return if (cleanReason.isNullOrEmpty()) "recovery step=$step" else "recovery step=$step reason=$cleanReason"
    }

    fun record(step: String, reason: String? = null) {
        PlaybackRecorder.event(RecorderEvent.ERROR, line(step, reason))
    }

    private const val MAX_REASON_CHARS = 48
}
