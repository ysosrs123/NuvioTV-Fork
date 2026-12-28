package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.core.player.DeniedTranscodePlanner
import com.nuvio.tv.core.player.SurroundFormatResolver
import com.nuvio.tv.data.local.AudioOutputChannels
import com.nuvio.tv.data.local.DeniedCodecHandling
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.SurroundChannelTarget
import com.nuvio.tv.data.local.SurroundFormatMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class SurroundResolveInputs(
    val routeKey: String?,
    val isBluetooth: Boolean,
    val softwareDecodersAvailable: Boolean,
    val forceOpticalActive: Boolean,
    val effectiveDownmixEnabled: Boolean,
    val effectiveAudioOutputChannels: AudioOutputChannels,
    val surroundAacToAc3Allowed: Boolean = false
)

internal data class SurroundResolveResult(
    val resolution: SurroundFormatResolver.Resolution,
    val targetChannels: Int?,
    val downmixEnabled: Boolean,
    val audioOutputChannels: AudioOutputChannels,
    val deniedTranscodeMimes: Set<String>,
    val forceAc3: Boolean = false,
    val screenTakesOnlyPcm: Boolean = false
)

internal fun downmixStopsAutoTranscode(
    downmixEnabled: Boolean,
    outputChannels: AudioOutputChannels
): Boolean = downmixEnabled && outputChannels.channelCount <= 2

internal fun resolveSurroundForRoute(
    context: Context,
    playerSettings: PlayerSettings,
    inputs: SurroundResolveInputs
): SurroundResolveResult {
    val currentRouteKey = inputs.routeKey
    var screenTakesOnlyPcm = false
    val surroundResolution = if (inputs.isBluetooth) {
        SurroundFormatResolver.Resolution.INERT
    } else {
        val chainSnapshot = AudioChainProbe.snapshot(context, currentRouteKey)
        val learnedDeniedGroups = AudioRejectionReverifier.ledger.learnedFor(
            currentRouteKey,
            playerSettings.audioRejectionsConfirmed
        )
        val manualMode = playerSettings.surroundFormatMode == SurroundFormatMode.MANUAL
        screenTakesOnlyPcm = !manualMode && !inputs.forceOpticalActive && inputs.softwareDecodersAvailable &&
            AudioChainProbe.screenTakesOnlyPcm(
                chainSnapshot.direct,
                currentRouteKey,
                AudioChainProbe.hdmiPlugSnapshot(context)
            )
        SurroundFormatResolver.resolve(
            manualMode = manualMode,
            allowAc3 = playerSettings.allowAc3Passthrough,
            allowEac3 = playerSettings.allowEac3Passthrough,
            allowTrueHd = playerSettings.allowTruehdPassthrough,
            allowDts = playerSettings.allowDtsPassthrough,
            allowDtsHd = playerSettings.allowDtshdPassthrough,
            manualTranscodePreferred =
                playerSettings.deniedCodecHandling == DeniedCodecHandling.TRANSCODE_AC3,
            manualChannelTargetChannels = when (playerSettings.surroundChannelTarget) {
                SurroundChannelTarget.AUTO -> null
                SurroundChannelTarget.CH_2_0 -> 2
                SurroundChannelTarget.CH_5_1 -> 6
                SurroundChannelTarget.CH_7_1 -> 8
            },
            direct = if (screenTakesOnlyPcm) AudioChainProbe.NOTHING_DIRECT else chainSnapshot.direct,
            rawMaxPcmChannels = chainSnapshot.maxPcmChannels,
            routeIsBluetooth = false,
            routeIsHdmiArc = SurroundFormatResolver.routeKeyIsHdmiArc(currentRouteKey),
            softwareDecodersAvailable = inputs.softwareDecodersAvailable,
            forceOpticalActive = inputs.forceOpticalActive,
            learnedDeniedGroups = learnedDeniedGroups,
            tvArcSoundbar = playerSettings.surroundTvArcSoundbar,
            downmixChosen = downmixStopsAutoTranscode(
                inputs.effectiveDownmixEnabled,
                inputs.effectiveAudioOutputChannels
            )
        )
    }
    val surroundTargetChannels = surroundResolution.inferredChannelTarget
    val surroundDownmixEnabled = inputs.effectiveDownmixEnabled || surroundTargetChannels != null
    val surroundAudioOutputChannels = when {
        surroundTargetChannels == null -> inputs.effectiveAudioOutputChannels
        inputs.effectiveDownmixEnabled &&
            inputs.effectiveAudioOutputChannels.channelCount <= surroundTargetChannels ->
            inputs.effectiveAudioOutputChannels
        else -> surroundTargetToOutputChannels(surroundTargetChannels, inputs.effectiveAudioOutputChannels)
    }
    val deniedTranscodeMimes = DeniedTranscodePlanner.effectiveTranscodeMimes(
        policy = surroundResolution.policy,
        transcodeDeniedToAc3 = surroundResolution.transcodePreferred,
        forcePassthroughActive = inputs.forceOpticalActive,
        surroundAacToAc3 = surroundResolution.surroundAacToAc3 && inputs.surroundAacToAc3Allowed
    )
    return SurroundResolveResult(
        resolution = surroundResolution,
        targetChannels = surroundTargetChannels,
        downmixEnabled = surroundDownmixEnabled,
        audioOutputChannels = surroundAudioOutputChannels,
        deniedTranscodeMimes = deniedTranscodeMimes,
        forceAc3 = inputs.forceOpticalActive,
        screenTakesOnlyPcm = screenTakesOnlyPcm
    )
}

internal suspend fun PlayerRuntimeController.applySurroundResolutionInPlace(reason: String) {
    if (_exoPlayer == null || isUsingMpvEngine()) return
    val inputs = surroundResolveInputs ?: return
    if (inputs.isBluetooth || currentAudioOutputRoute?.isBluetooth == true) return
    val settings = currentPlayerSettingsForReport
    val player = _exoPlayer
    var surround = readSurroundInPlace(inputs, settings)
    if (isReleasingPlayer || _exoPlayer !== player) return
    if (settings.surroundFormatMode != SurroundFormatMode.MANUAL &&
        surroundResolveNeedsReselect(lastAppliedSurroundResolve, surround)
    ) {
        val applied = lastAppliedSurroundResolve
        val pluggedNow = applied != null && !audioServiceRead { AudioChainProbe.hdmiPlugSnapshot(context) }.unplugged
        if (isReleasingPlayer || _exoPlayer !== player) return
        var delayMs = SurroundRecheckGuard.firstConfirmDelayMs(
            appliedWhileUnplugged = lastAppliedSurroundHdmi?.unplugged == true,
            pluggedNow = pluggedNow,
            onlyAddsFormats = applied != null && SurroundRecheckGuard.onlyAddsFormats(applied, surround)
        )
        Log.d(
            PlayerRuntimeController.TAG,
            "SURROUND_RESOLVE_CONFIRM: reason=$reason formats differ; reading again in $delayMs ms"
        )
        var readings = 1
        val settled = SurroundRecheckGuard.settledReading(
            first = surround,
            read = {
                readings++
                AudioChainProbe.invalidate()
                audioServiceRead { AudioOutputRouteDetector.detect(context) }?.let { currentAudioOutputRoute = it }
                readSurroundInPlace(inputs, settings)
            },
            wait = {
                AudioChainProbe.invalidate()
                delay(delayMs)
                delayMs = SurroundRecheckGuard.CONFIRM_DELAY_MS
            }
        )
        if (isReleasingPlayer || _exoPlayer !== player || currentAudioOutputRoute?.isBluetooth == true) {
            AudioChainProbe.invalidate()
            return
        }
        if (settled == null) {
            AudioChainProbe.invalidate()
            Log.i(
                PlayerRuntimeController.TAG,
                "SURROUND_RESOLVE_UNSETTLED: reason=$reason readings=$readings; formats kept"
            )
            queuePlaybackRawEventLine("surround_resolve_unsettled reason=$reason readings=$readings")
            return
        }
        surround = settled
        if (surroundResolveNeedsReselect(lastAppliedSurroundResolve, surround) &&
            keepFormatsForPlayingBitstream(reason, surround)
        ) {
            AudioChainProbe.invalidate()
            return
        }
        if (isReleasingPlayer || _exoPlayer !== player) return
    }
    commitSurroundResolution(reason, surround, inputs, settings)
}

private suspend fun PlayerRuntimeController.keepFormatsForPlayingBitstream(
    reason: String,
    next: SurroundResolveResult
): Boolean {
    val sink = playbackSpeedAwareAudioSink ?: return false
    val bitstreamPlaying = sink.isIecHbrActive() || sink.isDirectPlaybackActive()
    if (!bitstreamPlaying) return false
    val hdmi = audioServiceRead { AudioChainProbe.hdmiPlugSnapshot(context) }
    val plugListLost = SurroundRecheckGuard.plugListLostFormats(
        atApply = lastAppliedSurroundHdmi?.encodings,
        now = hdmi.encodings
    )
    val decision = SurroundRecheckGuard.decide(
        current = lastAppliedSurroundResolve,
        next = next,
        bitstreamPlaying = true,
        hdmiUnplugged = hdmi.unplugged,
        plugListLostFormats = plugListLost
    )
    if (plugListLost) {
        Log.i(
            PlayerRuntimeController.TAG,
            "SURROUND_RESOLVE_HDMI_LIST: reason=$reason formats gone from the HDMI plug report " +
                "(${lastAppliedSurroundHdmi?.encodings} -> ${hdmi.encodings}); applying"
        )
    }
    if (decision != SurroundRecheckGuard.Decision.KEEP_FOR_BITSTREAM) return false
    val nextPolicy = next.resolution.policy
    Log.i(
        PlayerRuntimeController.TAG,
        "SURROUND_RESOLVE_KEPT: reason=$reason bitstream playing, HDMI plugged in; " +
            "formats kept for this title, not applied: [ac3=${nextPolicy.allowAc3} eac3=${nextPolicy.allowEac3} " +
            "truehd=${nextPolicy.allowTrueHd} dts=${nextPolicy.allowDts} dtshd=${nextPolicy.allowDtsHd}] " +
            "route=${currentAudioOutputRoute?.key}"
    )
    queuePlaybackRawEventLine(
        "surround_resolve_kept reason=$reason ac3=${nextPolicy.allowAc3} eac3=${nextPolicy.allowEac3} " +
            "truehd=${nextPolicy.allowTrueHd} dts=${nextPolicy.allowDts} dtshd=${nextPolicy.allowDtsHd}"
    )
    return true
}

private suspend fun PlayerRuntimeController.readSurroundInPlace(
    inputs: SurroundResolveInputs,
    settings: PlayerSettings
): SurroundResolveResult {
    val routed = inputs.copy(routeKey = currentAudioOutputRoute?.key ?: inputs.routeKey)
    return audioServiceRead { resolveSurroundForRoute(context, settings, routed) }
}

/** The audio service can take seconds to answer while the box switches its HDMI output. */
internal suspend fun <T> audioServiceRead(
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    read: () -> T
): T = withContext(dispatcher) { read() }

private suspend fun PlayerRuntimeController.commitSurroundResolution(
    reason: String,
    surround: SurroundResolveResult,
    inputs: SurroundResolveInputs,
    settings: PlayerSettings
) {
    val routeKey = currentAudioOutputRoute?.key ?: inputs.routeKey
    val policy = surround.resolution.policy
    val policyChanged = playbackSpeedAwareAudioSink?.setPassthroughPolicy(policy) == true
    playbackSpeedAwareAudioSink?.setAc3TranscodeMimes(surround.deniedTranscodeMimes)
    currentAudioPassthroughPolicy = policy
    ffmpegAudioRenderer?.applyDownmixSettings(
        downmixEnabled = surround.downmixEnabled,
        audioOutputChannels = surround.audioOutputChannels,
        downmixNormalizationEnabled = !settings.maintainOriginalAudioOnDownmix,
        forceOpticalPassthrough = inputs.forceOpticalActive,
        deniedTranscodeMimes = surround.deniedTranscodeMimes
    )
    val changed = surroundResolveNeedsReselect(lastAppliedSurroundResolve, surround) || policyChanged
    lastAppliedSurroundResolve = surround
    if (changed) lastAppliedSurroundHdmi = audioServiceRead { AudioChainProbe.hdmiPlugSnapshot(context) }
    Log.i(
        PlayerRuntimeController.TAG,
        "SURROUND_RESOLVE_INPLACE: reason=$reason changed=$changed route=$routeKey " +
            "policy=[ac3=${policy.allowAc3} eac3=${policy.allowEac3} truehd=${policy.allowTrueHd} " +
            "dts=${policy.allowDts} dtshd=${policy.allowDtsHd} learned=${policy.learnedDeniedGroups}] " +
            "transcodePreferred=${surround.resolution.transcodePreferred} " +
            "channelTarget=${surround.targetChannels} tvArcSoundbar=${settings.surroundTvArcSoundbar}"
    )
    queuePlaybackRawEventLine(
        "surround_resolve_inplace reason=$reason changed=$changed " +
            "ac3=${policy.allowAc3} eac3=${policy.allowEac3} truehd=${policy.allowTrueHd} " +
            "dts=${policy.allowDts} dtshd=${policy.allowDtsHd} " +
            "transcodePreferred=${surround.resolution.transcodePreferred} " +
            "channelTarget=${surround.targetChannels} tvArcSoundbar=${settings.surroundTvArcSoundbar}"
    )
    if (SpeakerlessBoxRoute.hdmiSoundOff(routeKey)) logHdmiSoundOff(reason, routeKey)
    if (changed && surround.screenTakesOnlyPcm) logScreenTakesOnlyPcm(reason)
    if (changed) {
        com.nuvio.tv.core.report.PlaybackRecorder.event(
            com.nuvio.tv.core.report.RecorderEvent.SURROUND,
            "reason=$reason mode=${settings.surroundFormatMode.name} ac3=${policy.allowAc3} eac3=${policy.allowEac3} " +
                "truehd=${policy.allowTrueHd} dts=${policy.allowDts} dtshd=${policy.allowDtsHd} " +
                "transcode=${surround.resolution.transcodePreferred}"
        )
    }
    if (!changed) return
    val wasPlaying = hasActivePlayIntent() && !userPausedManually
    val player = _exoPlayer ?: return
    if (!reselectForAudioChange(player)) return
    if (!wasPlaying || userPausedManually) {
        player.playWhenReady = false
        player.pause()
    }
}

/**
 * Sends the sink's capabilities signal and reselects. A player that is stopped or has no tracks yet gets it once its
 * tracks are in ([resendPendingAudioReselect]): a selection made just before the change must not keep the old formats.
 */
internal fun PlayerRuntimeController.reselectForAudioChange(player: ExoPlayer): Boolean {
    if (!audioReselectHasPlayingPeriod(player.playbackState, player.currentTracks.isEmpty)) {
        audioReselectPendingFor = player
        return false
    }
    audioReselectPendingFor = null
    playbackSpeedAwareAudioSink?.notifyAudioProcessingRequirementChanged()
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().build()
    return true
}

internal fun PlayerRuntimeController.resendPendingAudioReselect(player: ExoPlayer) {
    if (isReleasingPlayer) return
    if (!audioReselectResendDue(audioReselectPendingFor, player, player.playbackState, player.currentTracks.isEmpty)) {
        return
    }
    reselectForAudioChange(player)
}

/**
 * A reselect has no playing period on a stopped player or before the first tracks and fails inside the player. The
 * sink's capabilities signal reselects too, so it waits for the same moment.
 */
internal fun audioReselectHasPlayingPeriod(playbackState: Int, tracksEmpty: Boolean): Boolean =
    playbackState != Player.STATE_IDLE && !tracksEmpty

/** Only for the player the signal was held back from; a player built since reads the formats fresh. */
internal fun audioReselectResendDue(pendingFor: Any?, player: Any, playbackState: Int, tracksEmpty: Boolean): Boolean =
    pendingFor != null && pendingFor === player && audioReselectHasPlayingPeriod(playbackState, tracksEmpty)

internal fun surroundResolveNeedsReselect(
    previous: SurroundResolveResult?,
    next: SurroundResolveResult
): Boolean = previous != next

internal fun logScreenTakesOnlyPcm(reason: String) {
    Log.i(PlayerRuntimeController.TAG, "SURROUND_SCREEN_PCM_ONLY: reason=$reason; the box claims every format, decoding")
    com.nuvio.tv.core.report.PlaybackRecorder.event(
        com.nuvio.tv.core.report.RecorderEvent.SURROUND,
        "reason=$reason screen_lists_only_pcm boxClaims=everything decoding"
    )
}

internal fun PlayerRuntimeController.logHdmiSoundOff(reason: String, routeKey: String?) {
    Log.i(
        PlayerRuntimeController.TAG,
        "AUDIO_ROUTE_HDMI_SOUND_OFF: reason=$reason route=$routeKey; no HDMI sound on this box, " +
            "the film holds its place until HDMI sound returns"
    )
    queuePlaybackRawEventLine("audio_route_hdmi_sound_off reason=$reason route=$routeKey")
}
