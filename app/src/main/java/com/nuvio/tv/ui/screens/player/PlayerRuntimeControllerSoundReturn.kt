package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.common.Player
import com.nuvio.tv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The audio fallbacks end with the sound switched off so the picture keeps going. When the sound had already played
 * on this stream, the failure was most likely the output refusing for a moment (after a seek, an HDMI hiccup), so the
 * player is rebuilt once with the sound back on, decoded by the app for the rest of the title, after 15 s of actual
 * playing. If it fails again it stays off. The rebuild is a full one, so the viewer is told what is happening.
 */
internal object SoundReturn {
    const val CHECK_MS = 5_000L
    const val PLAYING_STREAK = 3
    const val MAX_CHECKS = 240
    const val NOTICE_MS = 8_000L

    fun tries(audioPlayedBefore: Boolean, alreadyTried: Boolean): Boolean = audioPlayedBefore && !alreadyTried

    /** Any output Android reports will take decoded sound: HDMI, the TV's speakers, Bluetooth, USB, headphones. */
    fun outputReady(liveBitstream: Boolean, routeKey: String?): Boolean = liveBitstream || routeKey != null

    enum class Action { WAIT, REBUILD, STOP }

    /** One check every [CHECK_MS]: playing time counts only while the film really plays, a pause or seek starts over. */
    class Ticker {
        private var streak = 0
        var checks = 0
            private set

        fun tick(sameStream: Boolean, soundStillOff: Boolean, playing: Boolean, mayRebuild: Boolean): Action {
            if (!sameStream || !soundStillOff) return Action.STOP
            if (++checks > MAX_CHECKS) return Action.STOP
            if (!playing || !mayRebuild) {
                streak = 0
                return Action.WAIT
            }
            return if (++streak >= PLAYING_STREAK) Action.REBUILD else Action.WAIT
        }
    }
}

internal fun PlayerRuntimeController.startSoundReturnChecks() {
    val url = currentStreamUrl
    soundReturnJob?.cancel()
    soundReturnJob = scope.launch {
        val ticker = SoundReturn.Ticker()
        while (true) {
            delay(SoundReturn.CHECK_MS)
            if (isUsingMpvEngine()) return@launch
            val player = _exoPlayer
            val playing = player?.playbackState == Player.STATE_READY && player.isPlaying &&
                _uiState.value.pendingSeekPosition == null
            val mayRebuild = playing && !isReleasingPlayer && playbackRecoveryJob?.isActive != true && !isInBackground &&
                SoundReturn.outputReady(
                    liveBitstream = PassthroughOutputReturn.liveEncodings(context).isNotEmpty(),
                    routeKey = runCatching { AudioOutputRouteDetector.detect(context)?.key }.getOrNull()
                )
            when (ticker.tick(currentStreamUrl == url, url in audioDisabledForcedStreamUrls, playing, mayRebuild)) {
                SoundReturn.Action.WAIT -> Unit
                SoundReturn.Action.STOP -> {
                    Log.i(PlayerRuntimeController.TAG, "SOUND_RETURN stopped after ${ticker.checks} checks")
                    return@launch
                }
                SoundReturn.Action.REBUILD -> {
                    val positionMs = player?.currentPosition ?: 0L
                    Log.i(PlayerRuntimeController.TAG, "SOUND_RETURN rebuild positionMs=$positionMs")
                    soundReturnTriedStreamUrls.add(url)
                    audioDisabledForcedStreamUrls.remove(url)
                    markAudioPcmFallbackTried(AudioInitPcmRule.Reason.REFUSED_OUTPUT)
                    showSoundReturnNotice()
                    scheduleOwnedPlaybackRecovery(positionMs, 0L)
                    return@launch
                }
            }
        }
    }
}

private fun PlayerRuntimeController.showSoundReturnNotice() {
    val notice = context.getString(R.string.player_sound_return_notice)
    _uiState.update { it.copy(playerNotice = notice) }
    playerNoticeJob?.cancel()
    playerNoticeJob = scope.launch {
        delay(SoundReturn.NOTICE_MS)
        _uiState.update { it.copy(playerNotice = null) }
    }
}
