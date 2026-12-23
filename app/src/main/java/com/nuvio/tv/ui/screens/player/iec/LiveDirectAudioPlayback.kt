package com.nuvio.tv.ui.screens.player.iec

import android.os.SystemClock
import androidx.media3.common.Format
import com.nuvio.tv.ui.screens.player.PassthroughWaterLevelPacer

internal object LiveDirectAudioPlayback {
    @Volatile
    private var passthroughLive: Boolean = false

    @Volatile
    private var onPassthroughLiveCleared: (() -> Unit)? = null

    @Volatile
    private var decodedOutputOwner: Any? = null

    @Volatile
    private var decodedOnlyPlayer: Boolean = false

    @Volatile
    private var probeClosedAtMs: Long? = null

    @Volatile
    private var outputChangedAtMs: Long? = null

    @Volatile
    private var ownTrackOpen: Boolean = false

    @Volatile
    private var ownTrackClosedAtMs: Long? = null

    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    fun setPassthroughLive(live: Boolean) {
        val wasLive = passthroughLive
        passthroughLive = live
        if (wasLive && !live) {
            onPassthroughLiveCleared?.invoke()
        }
    }

    fun isPassthroughLive(): Boolean = passthroughLive

    /**
     * [owner] is being configured, for decoded sound or not. It takes over from any earlier sink, whose close may come
     * late or never.
     */
    @Synchronized
    fun takeOverDecodedOutput(owner: Any, live: Boolean) {
        decodedOutputOwner = if (live) owner else null
    }

    /** [owner] closed. An older sink that closes late cannot clear a newer one's mark. */
    @Synchronized
    fun clearDecodedOutput(owner: Any) {
        if (decodedOutputOwner === owner) decodedOutputOwner = null
    }

    /** The current player, or the one about to replace it, only ever decodes. */
    fun setDecodedOnlyPlayer(decodedOnly: Boolean) {
        decodedOnlyPlayer = decodedOnly
    }

    /** The IEC probe opens a 192 kHz output, which must not happen around a decoded output on the same HDMI link. */
    fun probeMustWaitForDecoded(): Boolean = decodedOnlyPlayer || decodedOutputOwner != null

    fun noteProbeClosed() {
        probeClosedAtMs = clock()
    }

    fun msSinceProbeClosed(): Long? = probeClosedAtMs?.let { clock() - it }

    fun noteOutputChanged() {
        outputChangedAtMs = clock()
    }

    fun msSinceOutputChanged(): Long? = outputChangedAtMs?.let { clock() - it }

    /** A bitstream AudioTrack of ours really opened; "live" alone is set before any track exists. */
    fun noteOwnTrackOpened() {
        ownTrackOpen = true
    }

    fun noteOwnTrackClosed() {
        if (!ownTrackOpen) return
        ownTrackOpen = false
        ownTrackClosedAtMs = clock()
    }

    fun ownTrackOpen(): Boolean = ownTrackOpen

    fun msSinceOwnTrackClosed(): Long? = ownTrackClosedAtMs?.let { clock() - it }

    fun setOnPassthroughLiveCleared(listener: (() -> Unit)?) {
        onPassthroughLiveCleared = listener
    }

    fun resetForTest() {
        passthroughLive = false
        decodedOutputOwner = null
        decodedOnlyPlayer = false
        probeClosedAtMs = null
        outputChangedAtMs = null
        ownTrackOpen = false
        ownTrackClosedAtMs = null
        clock = { SystemClock.elapsedRealtime() }
        onPassthroughLiveCleared = null
    }

    fun isDirectPassthroughFormat(format: Format): Boolean {
        return PassthroughWaterLevelPacer.isPassthroughMime(format.sampleMimeType)
    }
}
