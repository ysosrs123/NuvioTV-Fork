package com.nuvio.tv.ui.screens.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player

/**
 * Wraps a [Player] so that [getBufferedPercentage] never throws when
 * Media3 [MediaSession] internals call [androidx.media3.common.util.Util.percentInt].
 * [onSessionPlayPause] hears play and pause that arrive from outside the app (TV remote over HDMI, the system).
 * While [leaving] is true the player has been stopped on Back and waits for its release: a play key from outside
 * would prepare the film again under the screen returned to, so start commands do nothing, and the session hears
 * nothing more of the player: the pause and stop at Back then send no state to the system on the screen thread.
 */
internal class SafeMediaSessionPlayer(
    player: Player,
    private val onSessionPlayPause: (playing: Boolean) -> Unit = {},
    private val leaving: () -> Boolean = { false },
) : ForwardingPlayer(player) {

    override fun play() {
        if (leaving()) return
        onSessionPlayPause(true)
        super.play()
    }

    override fun prepare() {
        if (leaving()) return
        super.prepare()
    }

    override fun pause() {
        onSessionPlayPause(false)
        super.pause()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady && leaving()) return
        onSessionPlayPause(playWhenReady)
        super.setPlayWhenReady(playWhenReady)
    }

    private val quietListeners = HashMap<Player.Listener, Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        val quiet = QuietWhileLeaving(listener, leaving)
        synchronized(quietListeners) { quietListeners[listener] = quiet }
        super.addListener(quiet)
    }

    override fun removeListener(listener: Player.Listener) {
        val quiet = synchronized(quietListeners) { quietListeners.remove(listener) } ?: listener
        super.removeListener(quiet)
    }

    override fun getBufferedPercentage(): Int {
        return try {
            super.getBufferedPercentage().coerceIn(0, 100)
        } catch (_: IllegalArgumentException) {
            // Util.percentInt overflow — live stream with huge bufferedPosition
            100
        }
    }
}

/**
 * Passes every event on, except the ones a pause and a stop raise while [leaving] is true. Every method is written
 * out: interface delegation does not forward the listener's Java default methods.
 */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal class QuietWhileLeaving(
    private val listener: Player.Listener,
    private val leaving: () -> Boolean
) : Player.Listener {

    override fun onEvents(player: Player, events: Player.Events) {
        if (!leaving()) listener.onEvents(player, events)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!leaving()) listener.onPlayWhenReadyChanged(playWhenReady, reason)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!leaving()) listener.onIsPlayingChanged(isPlaying)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (!leaving()) listener.onPlaybackStateChanged(playbackState)
    }

    override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) {
        if (!leaving()) listener.onPlayerStateChanged(playWhenReady, playbackState)
    }

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
        if (!leaving()) listener.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)
    }

    override fun onIsLoadingChanged(isLoading: Boolean) {
        if (!leaving()) listener.onIsLoadingChanged(isLoading)
    }

    override fun onLoadingChanged(isLoading: Boolean) {
        if (!leaving()) listener.onLoadingChanged(isLoading)
    }

    override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
        if (!leaving()) listener.onAvailableCommandsChanged(availableCommands)
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
    ) {
        if (!leaving()) listener.onPositionDiscontinuity(oldPosition, newPosition, reason)
    }

    override fun onPositionDiscontinuity(reason: Int) {
        if (!leaving()) listener.onPositionDiscontinuity(reason)
    }

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) =
        listener.onTimelineChanged(timeline, reason)

    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) =
        listener.onMediaItemTransition(mediaItem, reason)

    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = listener.onTracksChanged(tracks)

    override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) =
        listener.onMediaMetadataChanged(mediaMetadata)

    override fun onPlaylistMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) =
        listener.onPlaylistMetadataChanged(mediaMetadata)

    override fun onTrackSelectionParametersChanged(parameters: androidx.media3.common.TrackSelectionParameters) =
        listener.onTrackSelectionParametersChanged(parameters)

    override fun onRepeatModeChanged(repeatMode: Int) = listener.onRepeatModeChanged(repeatMode)

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) =
        listener.onShuffleModeEnabledChanged(shuffleModeEnabled)

    override fun onPlayerError(error: androidx.media3.common.PlaybackException) = listener.onPlayerError(error)

    override fun onPlayerErrorChanged(error: androidx.media3.common.PlaybackException?) =
        listener.onPlayerErrorChanged(error)

    override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) =
        listener.onPlaybackParametersChanged(playbackParameters)

    override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) =
        listener.onSeekBackIncrementChanged(seekBackIncrementMs)

    override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) =
        listener.onSeekForwardIncrementChanged(seekForwardIncrementMs)

    override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) =
        listener.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)

    override fun onAudioSessionIdChanged(audioSessionId: Int) = listener.onAudioSessionIdChanged(audioSessionId)

    override fun onAudioAttributesChanged(audioAttributes: androidx.media3.common.AudioAttributes) =
        listener.onAudioAttributesChanged(audioAttributes)

    override fun onVolumeChanged(volume: Float) = listener.onVolumeChanged(volume)

    override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) =
        listener.onSkipSilenceEnabledChanged(skipSilenceEnabled)

    override fun onDeviceInfoChanged(deviceInfo: androidx.media3.common.DeviceInfo) =
        listener.onDeviceInfoChanged(deviceInfo)

    override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = listener.onDeviceVolumeChanged(volume, muted)

    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = listener.onVideoSizeChanged(videoSize)

    override fun onSurfaceSizeChanged(width: Int, height: Int) = listener.onSurfaceSizeChanged(width, height)

    override fun onRenderedFirstFrame() = listener.onRenderedFirstFrame()

    override fun onCues(cues: List<androidx.media3.common.text.Cue>) = listener.onCues(cues)

    override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) = listener.onCues(cueGroup)

    override fun onMetadata(metadata: androidx.media3.common.Metadata) = listener.onMetadata(metadata)

    override fun equals(other: Any?): Boolean = other is QuietWhileLeaving && other.listener == listener

    override fun hashCode(): Int = listener.hashCode()
}
