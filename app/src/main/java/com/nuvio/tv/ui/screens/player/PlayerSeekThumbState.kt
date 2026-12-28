package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.tv.livetv.thumbs.SeekrSpriteTrack
import tv.seekr.previews.core.SeekrContent

/** A window of one playable item inside a seek-preview track, with the offsets that map an
 * absolute playback position onto positions within that item's part of the sprites. */
internal data class SeekrWindow(
    val content: SeekrContent,
    val durationMs: Long,
    val startMs: Long = 0,
    val endMs: Long = durationMs,
    val offsetMs: Long = 0,
) {
    fun positionInTrack(positionMs: Long) = (positionMs - startMs + offsetMs).coerceIn(0, durationMs)
}

/** State of the player-side seekr preview track shared with [com.nuvio.tv.livetv.thumbs.SeekThumbAbove]. */
internal class SeekrPreviewState {
    private var seekrOnly = false
    private var window: SeekrWindow? = null
    private var onFailure: (() -> Unit)? = null
    var track by mutableStateOf<SeekrSpriteTrack?>(null)
        private set
    var allowGeneration by mutableStateOf(false)
        private set

    fun cueAt(positionMs: Long) = window.let { part ->
        if (part != null && (positionMs < part.startMs || positionMs >= part.endMs)) null
        else track?.cueAt(part?.positionInTrack(positionMs) ?: positionMs)
    }

    fun reset() {
        onFailure = null
        window = null
        track = null
        allowGeneration = false
    }

    fun resolved(result: SeekrSpriteTrack?, seekrOnly: Boolean, window: SeekrWindow? = null, onFailure: (() -> Unit)? = null) {
        this.window = window
        this.onFailure = onFailure
        this.seekrOnly = seekrOnly
        track = result
        allowGeneration = result == null && !seekrOnly
    }

    fun tileUnavailable(failedTrack: SeekrSpriteTrack) {
        if (failedTrack !== track) return
        onFailure?.invoke()
        resolved(null, seekrOnly)
    }
}