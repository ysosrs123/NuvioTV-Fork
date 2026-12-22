package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.Player

/**
 * Sets a trailer's volume. At zero its sound track is switched off too: a silent track still opens a sound output,
 * which can wake a soundbar or make it click each time a trailer starts or stops.
 */
internal fun Player.applyTrailerVolume(volume: Float) {
    val silent = volume <= 0f
    if (trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO) != silent) {
        trackSelectionParameters = trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, silent)
            .build()
    }
    this.volume = volume
}
