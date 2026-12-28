package com.nuvio.tv.ui.screens.stream

import android.content.res.Resources
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.ui.streamchoice.ReasonText

/** The reasons for Play best's source, each said once: [button] on the button, [beside] in the block beside the list. */
internal data class PlayBestWords(val button: List<Reason>, val beside: List<Reason>) {
    /** The viewer's own order chose the source, not the points: the button names it instead of calling it the best. */
    val byOrder: Boolean get() = button.any { it.kind == ReasonKind.SOURCE_PRIORITY }

    /** What the source is, without [byOrder]. Where the line is too long, [shorter] 1 leaves out that it is ready, 2 the sound as well. */
    fun facts(res: Resources, shorter: Int = 0): String = ReasonText.line(res, button.filter {
        it.kind != ReasonKind.SOURCE_PRIORITY && !(shorter > 0 && it.kind == ReasonKind.READY_TO_PLAY) && !(shorter > 1 && it.kind in SOUND)
    }, max = Int.MAX_VALUE)

    companion object {
        const val SHORTEST = 2
        private val SOUND = setOf(ReasonKind.ATMOS, ReasonKind.LOSSLESS, ReasonKind.STEREO)
        private val ON_BUTTON = SOUND + setOf(
            ReasonKind.SOURCE_PRIORITY, ReasonKind.ADDON_ORDER, ReasonKind.TOP_GROUP, ReasonKind.MAY_BUFFER, ReasonKind.CORE_TRACK, ReasonKind.RESOLUTION, ReasonKind.REMUX,
            ReasonKind.DOLBY_VISION, ReasonKind.PLAYS_AS_HDR10, ReasonKind.HDR10_PLUS, ReasonKind.HDR10, ReasonKind.READY_TO_PLAY, ReasonKind.NEEDS_DOWNLOAD
        )

        fun of(reasons: List<Reason>): PlayBestWords = reasons.partition { it.kind in ON_BUTTON }.let { (button, beside) -> PlayBestWords(button, beside) }
    }
}
