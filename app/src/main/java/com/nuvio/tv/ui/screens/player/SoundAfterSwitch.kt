@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C

/** Sound was off for the switch; a source change on the same player must not keep it off. */
internal fun PlayerRuntimeController.returnSoundAfterSwitch() {
    if (!afrAudioQuiesced) return
    afrAudioQuiesced = false
    val player = _exoPlayer ?: return
    player.trackSelectionParameters = player.trackSelectionParameters
        .buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
        .build()
}
