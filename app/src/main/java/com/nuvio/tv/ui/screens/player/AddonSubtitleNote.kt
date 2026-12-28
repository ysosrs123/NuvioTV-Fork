package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent
import com.nuvio.tv.domain.model.Subtitle

/** What a report says about an add-on subtitle in ExoPlayer: which one is on, how it is drawn, what became of it. */
internal object AddonSubtitleNote {

    fun note(step: String, way: String, subtitle: Subtitle, detail: String = "") =
        PlaybackRecorder.event(RecorderEvent.TRACK, line(step, way, subtitle, detail))

    // The start of the line is what ProblemRecording.startsSettling looks for.
    fun line(step: String, way: String, subtitle: Subtitle, detail: String = ""): String =
        "subtitle_selected addon=$step engine=exo way=$way lang=${subtitle.lang} type=${typeOf(subtitle.url)}" +
            if (detail.isEmpty()) "" else " $detail"

    fun label(subtitle: Subtitle): String =
        "Add-on: ${subtitle.addonName} | ${subtitle.lang} | ${typeOf(subtitle.url)}"

    private fun typeOf(url: String): String =
        PlayerSubtitleUtils.mimeTypeFromUrl(url).substringAfterLast('/')
}
