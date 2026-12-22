package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle

/** Everything the automatic subtitle decision reads. Equal inputs always give the same decision. */
internal data class AutoSubtitleEvalInputs(
    val streamUrl: String,
    val targets: List<String>,
    val useForcedSubtitles: Boolean,
    val preferSdh: Boolean,
    val preferAddonSubtitles: Boolean,
    val preferredAudioLanguages: List<String>,
    val selectedAudioTrack: TrackInfo?,
    val subtitleTracks: List<TrackInfo>,
    val selectedSubtitleTrackIndex: Int,
    val addonSubtitles: List<Subtitle>,
    val selectedAddonSubtitle: Subtitle?,
    val isLoadingAddonSubtitles: Boolean,
    val textTracksScanned: Boolean,
    val playerReady: Boolean,
    val autoSubtitleSelected: Boolean,
    val userSelectedSubtitle: Boolean,
    val serverBurnedInSubtitle: Boolean
)

/**
 * Lets the progress tick re-run the automatic subtitle decision only when one of its inputs has
 * changed since the last run, so a clip with nothing to pick is not re-evaluated every tick.
 */
internal class AutoSubtitleEvalGate {
    private var lastInputs: AutoSubtitleEvalInputs? = null

    fun shouldEvaluate(inputs: AutoSubtitleEvalInputs): Boolean {
        if (inputs == lastInputs) return false
        lastInputs = inputs
        return true
    }

    /** Call when a new load starts, so its first tick always decides. */
    fun reset() {
        lastInputs = null
    }
}
