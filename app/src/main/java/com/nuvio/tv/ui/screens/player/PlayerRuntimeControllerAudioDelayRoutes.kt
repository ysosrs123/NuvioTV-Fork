package com.nuvio.tv.ui.screens.player

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.nuvio.tv.data.local.AudioOutputChannels
import com.nuvio.tv.ui.screens.player.iec.LiveDirectAudioPlayback
import com.nuvio.tv.ui.screens.player.iec.PlatformIecAudioTrackFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Debounce window so flapping add/remove events coalesce into one route decision. */
private const val AUDIO_ROUTE_CHANGE_DEBOUNCE_MS = 700L

private val HDMI_OUTPUT_TYPES = setOf(
    AudioDeviceInfo.TYPE_HDMI,
    AudioDeviceInfo.TYPE_HDMI_ARC,
    AudioDeviceInfo.TYPE_HDMI_EARC
)

internal enum class BluetoothRoutePlaybackAction {
    NONE,
    UPDATE_SINK_IN_PLACE,
    UPDATE_MPV_IN_PLACE,
}

/**
 * Bluetooth connect/disconnect must never rebuild the player: that restarts video from a
 * seek point and shows the loading overlay. Update PCM/passthrough (Exo) or stereo/delay
 * (MPV) on the live engine instead.
 */
internal fun decideBluetoothRoutePlaybackAction(
    wasBluetooth: Boolean,
    isBluetooth: Boolean,
    usingMpv: Boolean,
    oldRouteKey: String? = null,
    newRouteKey: String? = null
): BluetoothRoutePlaybackAction {
    val bluetoothStateChanged = wasBluetooth != isBluetooth
    val bluetoothDeviceChanged = isBluetooth &&
        !oldRouteKey.isNullOrBlank() &&
        !newRouteKey.isNullOrBlank() &&
        oldRouteKey != newRouteKey
    if (!bluetoothStateChanged && !bluetoothDeviceChanged) {
        return BluetoothRoutePlaybackAction.NONE
    }
    return if (usingMpv) {
        BluetoothRoutePlaybackAction.UPDATE_MPV_IN_PLACE
    } else {
        BluetoothRoutePlaybackAction.UPDATE_SINK_IN_PLACE
    }
}

/**
 * Android answers every callback registration with an "added" event listing the outputs already
 * connected. Each new player registers again, so that echo is not a route change and must not
 * reset what was learned about the output during the same playback.
 */
internal fun addsOnlyKnownOutputs(knownOutputIds: Set<Int>, addedOutputIds: Collection<Int>): Boolean =
    addedOutputIds.isNotEmpty() && addedOutputIds.all { it in knownOutputIds }

internal object MpvBluetoothAudioPolicy {
    const val STEREO_CHANNELS = "stereo"
    const val AUTO_CHANNELS = "auto"

    fun audioChannels(isBluetooth: Boolean): String {
        return if (isBluetooth) STEREO_CHANNELS else AUTO_CHANNELS
    }

    fun shouldClearAudioSpdif(isBluetooth: Boolean): Boolean = isBluetooth
}

internal fun audioDelayMsToSeconds(delayMs: Int): Double {
    return delayMs.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS) / 1000.0
}

internal suspend fun PlayerRuntimeController.applyStoredAudioDelayForCurrentRouteIfEnabled() {
    if (!rememberAudioDelayPerDeviceEnabled) return

    val route = audioServiceRead { AudioOutputRouteDetector.detect(context) } ?: return
    currentAudioOutputRoute = route

    val formatClass = knownAudioDelayFormatClassFor(route)
    val storedDelayMs = loadStoredAudioDelayMs(route.key, formatClass)
    audioDelayParts = audioDelayParts.withDevice(storedDelayMs)
    showAudioDelayClass(formatClass)
    applyEffectiveAudioDelay()
    logAppliedAudioDelay(storedDelayMs, route.key, formatClass)
}

internal fun PlayerRuntimeController.persistAudioDelayForCurrentRoute(delayMs: Int) {
    if (!rememberAudioDelayPerDeviceEnabled) return

    val route = AudioOutputRouteDetector.detect(context) ?: currentAudioOutputRoute ?: return
    currentAudioOutputRoute = route
    val formatClass = knownAudioDelayFormatClassFor(route)
    scope.launch { saveAudioDelay(route, formatClass, delayMs) }
}

private suspend fun PlayerRuntimeController.saveAudioDelay(route: AudioOutputRoute, formatClass: AudioDelayFormatClass?, delayMs: Int) {
    audioDelayRouteDataStore.saveDelayMs(
        route.key,
        delayMs,
        classKey = formatClass?.let { audioDelayClassKey(route.key, it) },
        otherClassKeys = formatClass?.others.orEmpty().associate { audioDelayClassKey(route.key, it) to sharedBitstreamKey(route.key, it) }
    )
}

/** The sync test: heard at once, kept only by [keepTriedAudioDelay]. */
internal fun PlayerRuntimeController.tryAudioDelay(delayMs: Int) {
    audioDelayParts = audioDelayParts.withManualTotal(delayMs)
    applyEffectiveAudioDelay()
}

/** Done in the sync test: keeps the tried value for this output and kind of sound, and has films use the kept values. */
internal suspend fun PlayerRuntimeController.keepTriedAudioDelay() {
    val route = currentAudioOutputRoute ?: audioServiceRead { AudioOutputRouteDetector.detect(context) } ?: return
    val formatClass = knownAudioDelayFormatClassFor(route) ?: return
    playerSettingsDataStore.setRememberAudioDelayPerDevice(true)
    saveAudioDelay(route, formatClass, audioDelayParts.totalMs)
}

/**
 * The output was opened or changed: when it now carries PCM instead of a bitstream or the other way round, the delay
 * saved for that class on this route replaces the device part. The stream part and the tweak on the stream stay.
 */
internal fun PlayerRuntimeController.refreshAudioDelayFormatClass(reason: String) {
    if (isReleasingPlayer) return
    val player = audioDelayClassPlayer() ?: return
    val route = currentAudioOutputRoute ?: return
    val resolvedClass = if (player is NuvioMpvSurfaceView) {
        resolveMpvAudioDelayFormatClass(route.isBluetooth, player.audioOutputFormatName())
    } else {
        val sink = playbackSpeedAwareAudioSink ?: return
        resolveAudioDelayFormatClass(
            isBluetooth = route.isBluetooth,
            outputConfigured = sink.activeInputFormat != null,
            iecActive = sink.isIecHbrActive(),
            iecOpenPending = sink.iecOpenPending(),
            directPassthrough = sink.isDirectPlaybackActive(),
            sentMime = sink.activeInputFormat?.sampleMimeType
        )
    }
    val formatClass = resolvedClass ?: return
    audioDelayFormatReading = AudioDelayClassReading(route.key, formatClass)
    // The sync test starts from the kept value even when films don't use it.
    if (!rememberAudioDelayPerDeviceEnabled && !com.nuvio.tv.core.synctest.SyncTest.active) return
    if (!shouldReapplyAudioDelayClass(audioDelayAppliedClass, formatClass)) return
    val stream = currentStreamUrl
    val partsBefore = audioDelayParts
    audioDelayClassJob?.cancel()
    audioDelayClassJob = scope.launch {
        val storedDelayMs = loadStoredAudioDelayMs(route.key, formatClass)
        val current = audioDelayClassReadStillCurrent(
            player, audioDelayClassPlayer(), stream, currentStreamUrl, route.key, currentAudioOutputRoute?.key
        )
        if (!current || audioDelayFormatReading?.formatClass != formatClass) return@launch
        if (audioDelayParts != partsBefore) return@launch
        audioDelayParts = audioDelayParts.withDevice(storedDelayMs)
        showAudioDelayClass(formatClass)
        applyEffectiveAudioDelay()
        logAppliedAudioDelay(storedDelayMs, route.key, formatClass, reason)
    }
}

/** The player a class reading belongs to: the ExoPlayer instance, or the mpv view that plays the current stream. */
private fun PlayerRuntimeController.audioDelayClassPlayer(): Any? = if (isUsingMpvEngine()) mpvView else _exoPlayer

private fun PlayerRuntimeController.knownAudioDelayFormatClassFor(route: AudioOutputRoute): AudioDelayFormatClass? =
    knownAudioDelayFormatClass(
        routeKey = route.key,
        isBluetooth = route.isBluetooth,
        reading = audioDelayFormatReading
    )

private suspend fun PlayerRuntimeController.loadStoredAudioDelayMs(
    routeKey: String,
    formatClass: AudioDelayFormatClass?
): Int {
    val classMs = formatClass?.let { audioDelayRouteDataStore.loadDelayMs(audioDelayClassKey(routeKey, it)) }
    val sharedMs = formatClass?.let { sharedBitstreamKey(routeKey, it) }?.let { audioDelayRouteDataStore.loadDelayMs(it) }
    return resolveStoredAudioDelayMs(classMs, sharedMs, audioDelayRouteDataStore.loadDelayMs(routeKey))
}

private fun PlayerRuntimeController.logAppliedAudioDelay(
    storedDelayMs: Int,
    routeKey: String,
    formatClass: AudioDelayFormatClass?,
    reason: String? = null
) {
    Log.d(
        PlayerRuntimeController.TAG,
        "Applied audio delay ${storedDelayMs}ms (+${audioDelayParts.streamMs}ms from stream, " +
            "${audioDelayParts.sessionAdjustMs}ms manual on stream) for route=$routeKey " +
            "class=${audioDelayClassLogName(formatClass)}" + (reason?.let { " after $it" } ?: "")
    )
}

internal fun PlayerRuntimeController.registerAudioDelayRouteCallback() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || audioOutputRouteCallback != null) return

    val audioManager = context.getSystemService(android.content.Context.AUDIO_SERVICE) as? AudioManager ?: return
    val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val addedOutputs = addedDevices.filter { it.isSink }.map { it.id }
            val repeat = addsOnlyKnownOutputs(knownAudioOutputDeviceIds, addedOutputs)
            knownAudioOutputDeviceIds = knownAudioOutputDeviceIds + addedOutputs
            if (repeat) {
                Log.d(
                    PlayerRuntimeController.TAG,
                    "Audio device added (count=${addedDevices.size}, outputs already connected); output findings kept"
                )
                if (!isReleasingPlayer && _exoPlayer != null && currentAudioOutputRoute?.isBluetooth != true) {
                    schedulePassthroughReturnCheck("player start")
                }
                return
            }
            onAudioOutputRouteMaybeChanged("added", addedDevices)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            knownAudioOutputDeviceIds = knownAudioOutputDeviceIds - removedDevices.map { it.id }.toSet()
            onAudioOutputRouteMaybeChanged("removed", removedDevices)
        }
    }

    runCatching {
        knownAudioOutputDeviceIds = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.id }.toSet()
        audioManager.registerAudioDeviceCallback(callback, null)
        audioOutputRouteCallback = callback
        Log.d(PlayerRuntimeController.TAG, "Registered audio output route callback")
    }.onFailure {
        Log.w(PlayerRuntimeController.TAG, "Failed to register audio route callback", it)
    }
}

/**
 * Each player gets its own IEC61937 probe and the tunnel watch's quiet time after an output change. A bitstream
 * track of the previous player whose release was not reported counts as closed from here.
 */
internal fun PlayerRuntimeController.rearmOutputChecksForNewPlayer() {
    LiveDirectAudioPlayback.noteOwnTrackClosed()
    PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo()
    noteOutputChangeForTunnelWatch()
    forgetAudioDelayFormatReading()
    showAudioDelayClass(null)
}

/** The class whose value is in use; the audio panel names it under the delay. */
internal fun PlayerRuntimeController.showAudioDelayClass(formatClass: AudioDelayFormatClass?) {
    audioDelayAppliedClass = formatClass
    if (_uiState.value.audioDelayClass != formatClass) _uiState.update { it.copy(audioDelayClass = formatClass) }
}

/** mpv opens each file on the same core, so a reading taken for the last file is dropped when the next one starts. */
internal fun PlayerRuntimeController.forgetAudioDelayFormatReading() {
    audioDelayClassJob?.cancel()
    audioDelayClassJob = null
    audioDelayFormatReading = null
}

/** An output that needed the plain writer in an earlier run starts on it; a new trip is saved for the route. */
internal suspend fun PlayerRuntimeController.restoreIecPlainWriterForRoute() {
    val routeKey = currentAudioOutputRoute?.key
    if (routeKey == null) {
        PlatformIecAudioTrackFactory.clearPlainWriterMarkedListener(this)
        return
    }
    PlatformIecAudioTrackFactory.setPlainWriterMarkedListener(this) {
        scope.launch { playerSettingsDataStore.rememberIecPlainWriterRoute(routeKey) }
    }
    val saved = runCatching { playerSettingsDataStore.iecPlainWriterRoutes() }.getOrDefault(emptySet())
    if (routeKey in saved) {
        PlatformIecAudioTrackFactory.restoreIecPlainWriter()
        Log.i(PlayerRuntimeController.TAG, "IEC plain writer remembered for route=$routeKey")
    }
}

internal fun PlayerRuntimeController.unregisterAudioDelayRouteCallback(offMain: Boolean = false) {
    PlatformIecAudioTrackFactory.clearPlainWriterMarkedListener(this)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
    val callback = audioOutputRouteCallback ?: return
    val audioManager = context.getSystemService(android.content.Context.AUDIO_SERVICE) as? AudioManager ?: return
    audioOutputRouteCallback = null
    val unregister = {
        runCatching {
            audioManager.unregisterAudioDeviceCallback(callback)
        }.onFailure {
            Log.w(PlayerRuntimeController.TAG, "Failed to unregister audio route callback", it)
        }
        Unit
    }
    // Leaving the screen: an event in the few milliseconds before the unregister runs finds no player to act on.
    if (offMain) com.nuvio.tv.core.player.ExitSideWork.post("audio route callback", unregister) else unregister()
}

private fun PlayerRuntimeController.onAudioOutputRouteMaybeChanged(
    reason: String,
    devices: Array<out AudioDeviceInfo>
) {
    if (isReleasingPlayer) return
    if (_exoPlayer == null && !isUsingMpvEngine()) return
    if (!SurroundRecheckGuard.eventHasOutput(devices.map { it.isSink })) {
        Log.d(
            PlayerRuntimeController.TAG,
            "Audio device $reason ignored (count=${devices.size}, no output device)"
        )
        return
    }
    noteOutputChangeForTunnelWatch()
    val sinks = devices.filter { it.isSink }
    val hdmiOutput = sinks.any { it.type in HDMI_OUTPUT_TYPES }
    LiveDirectAudioPlayback.noteOutputChanged()
    if (hdmiOutput && reason == "added") hdmiReturnedAtMs = android.os.SystemClock.elapsedRealtime()
    com.nuvio.tv.core.report.PlaybackRecorder.event(
        if (hdmiOutput) com.nuvio.tv.core.report.RecorderEvent.HDMI else com.nuvio.tv.core.report.RecorderEvent.SOUND_ROUTE,
        "$reason outputTypes=${sinks.map { it.type }}"
    )

    Log.d(
        PlayerRuntimeController.TAG,
        "Audio device $reason (count=${devices.size}); scheduling route re-probe"
    )

    audioRouteChangeJob?.cancel()
    audioRouteChangeJob = scope.launch {
        delay(AUDIO_ROUTE_CHANGE_DEBOUNCE_MS)
        if (isReleasingPlayer) return@launch

        val oldRoute = audioRouteChangeFromRoute ?: currentAudioOutputRoute
        audioRouteChangeFromRoute = oldRoute
        val newRoute = audioServiceRead { AudioOutputRouteDetector.detect(context) }
        if (isReleasingPlayer) {
            audioRouteChangeFromRoute = null
            return@launch
        }
        if (newRoute != null) {
            currentAudioOutputRoute = newRoute
        }
        AudioRejectionReverifier.ledger.invalidate()
        saveAudioRefusalEvidence()
        AudioChainProbe.invalidate()
        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo(routeChanged = true)
        restoreIecPlainWriterForRoute()
        applySurroundResolutionInPlace(reason)

        if (rememberAudioDelayPerDeviceEnabled) {
            applyStoredAudioDelayForCurrentRouteIfEnabled()
        }

        audioRouteChangeFromRoute = null
        val wasBluetooth = oldRoute?.isBluetooth == true
        val isBluetooth = (newRoute ?: currentAudioOutputRoute)?.isBluetooth == true
        val action = decideBluetoothRoutePlaybackAction(
            wasBluetooth = wasBluetooth,
            isBluetooth = isBluetooth,
            usingMpv = isUsingMpvEngine(),
            oldRouteKey = oldRoute?.key,
            newRouteKey = (newRoute ?: currentAudioOutputRoute)?.key
        )
        // mpv's output is reopened below; its format is read once the reopened output reports it.
        if (action != BluetoothRoutePlaybackAction.UPDATE_MPV_IN_PLACE) refreshAudioDelayFormatClass("route change")
        when (action) {
            BluetoothRoutePlaybackAction.NONE -> {
                Log.d(
                    PlayerRuntimeController.TAG,
                    "Audio route after device $reason: bluetooth=$isBluetooth (was=$wasBluetooth); player stays running"
                )
                if (reason == "added" && !isBluetooth) schedulePassthroughReturnCheck("device added")
            }
            BluetoothRoutePlaybackAction.UPDATE_SINK_IN_PLACE -> {
                if (_exoPlayer == null || isReleasingPlayer) return@launch
                Log.i(
                    PlayerRuntimeController.TAG,
                    "Bluetooth media route changed $wasBluetooth → $isBluetooth after device $reason; " +
                        "updating PCM policy in place (player stays running)"
                )
                applyBluetoothAudioRouteInPlace(isBluetooth)
            }
            BluetoothRoutePlaybackAction.UPDATE_MPV_IN_PLACE -> {
                Log.i(
                    PlayerRuntimeController.TAG,
                    "Bluetooth media route changed $wasBluetooth → $isBluetooth after device $reason; " +
                        "updating MPV stereo/delay in place (player stays running)"
                )
                applyMpvBluetoothAudioRouteInPlace(isBluetooth)
                refreshAudioDelayFormatClass("route change")
            }
        }
    }
}

/**
 * Rebuilds the player when the HDMI output is back and takes the current track as bitstream,
 * but the player was built while it did not (TV on another input, box asleep). Runs again a
 * little later because a receiver can report its formats a moment after the device appears.
 */
internal fun PlayerRuntimeController.schedulePassthroughReturnCheck(reason: String) {
    if (_exoPlayer == null || isUsingMpvEngine()) return
    passthroughReturnCheckJob?.cancel()
    passthroughReturnCheckJob = scope.launch {
        if (checkReturnedPassthrough(reason)) return@launch
        delay(PassthroughOutputReturn.SECOND_CHECK_DELAY_MS)
        checkReturnedPassthrough("$reason, second check")
    }
}

/** True when the output read in the background still belongs to the player and stream it was read for. */
internal fun passthroughReadStillCurrent(
    playerBefore: Any?,
    playerNow: Any?,
    streamBefore: String?,
    streamNow: String?
): Boolean = playerBefore != null && playerBefore === playerNow && streamBefore == streamNow

private suspend fun PlayerRuntimeController.checkReturnedPassthrough(reason: String): Boolean {
    if (isUsingMpvEngine()) return false
    val player = _exoPlayer ?: return false
    val stream = currentStreamUrl
    val (bluetooth, live) = withContext(Dispatchers.IO) {
        val bluetooth = AudioOutputRouteDetector.isBluetoothMediaOutput(context)
        bluetooth to if (bluetooth) emptySet() else PassthroughOutputReturn.liveEncodings(context)
    }
    if (!passthroughReadStillCurrent(player, _exoPlayer, stream, currentStreamUrl)) return false
    if (bluetooth) return false
    return rebuildForReturnedPassthroughIfNeeded(reason, live)
}

private fun PlayerRuntimeController.rebuildForReturnedPassthroughIfNeeded(reason: String, live: Set<Int>): Boolean {
    if (isReleasingPlayer || isInBackground || playbackRecoveryJob?.isActive == true) return false
    if (isUsingMpvEngine()) return false
    val player = _exoPlayer ?: return false
    val sink = playbackSpeedAwareAudioSink ?: return false
    val format = player.audioFormat ?: return false
    val encoding = PassthroughOutputReturn.encodingOf(format) ?: return false
    val rebuildsSoFar = passthroughReturnRebuilds[currentStreamUrl] ?: 0
    val rebuild = PassthroughOutputReturn.shouldRebuild(
        encoding = encoding,
        pinned = sink.pinnedOutputEncodings,
        live = live,
        alreadyBitstream = sink.isDirectPlaybackActive() || sink.isIecHbrActive(),
        claimedByIec = sink.demandsNonTunnelledVideo(format),
        policyDenies = currentAudioPassthroughPolicy?.deniesPassthrough(format.sampleMimeType) == true,
        forcedPcm = hasTriedAudioPcmFallback ||
            _uiState.value.playbackSpeed != 1f ||
            currentStreamUrl in preferFfmpegAudioStreamUrls,
        rebuildsSoFar = rebuildsSoFar
    )
    if (!rebuild) return false
    passthroughReturnRebuilds[currentStreamUrl] = rebuildsSoFar + 1
    Log.i(
        PlayerRuntimeController.TAG,
        "PASSTHROUGH_RETURN rebuild reason=$reason encoding=$encoding " +
            "pinned=${sink.pinnedOutputEncodings} live=$live route=${currentAudioOutputRoute?.key}"
    )
    scheduleOwnedPlaybackRecovery(player.currentPosition, 0L)
    return true
}

internal fun PlayerRuntimeController.applyBluetoothAudioRouteInPlace(isBluetooth: Boolean) {
    val wasPlaying = hasActivePlayIntent() && !userPausedManually
    val sink = playbackSpeedAwareAudioSink
    if (sink != null && sink.isBluetoothForcePcm() == isBluetooth) {
        Log.d(
            PlayerRuntimeController.TAG,
            "Bluetooth PCM policy already $isBluetooth; " +
                if (wasPlaying) "player keeps running" else "player stays paused"
        )
        if (!wasPlaying || userPausedManually) {
            _exoPlayer?.let { player ->
                player.playWhenReady = false
                player.pause()
            }
        }
        return
    }

    sink?.setBluetoothForcePcm(isBluetooth)

    val settings = currentPlayerSettingsForReport
    val forceOptical = !isBluetooth &&
        settings.forceOpticalPassthrough &&
        settings.decoderPriority != 0
    val downmixEnabled = settings.effectiveDownmixEnabled || isBluetooth
    val outputChannels = if (isBluetooth) {
        AudioOutputChannels.CHANNELS_2_0
    } else {
        settings.audioOutputChannels
    }
    ffmpegAudioRenderer?.setForceOpticalPassthrough(forceOptical)
    if (downmixEnabled) {
        ffmpegAudioRenderer?.setAudioOutputChannels(
            outputChannels.ffmpegLayoutName,
            outputChannels.channelCount
        )
        ffmpegAudioRenderer?.setDownmixNormalizationEnabled(!settings.maintainOriginalAudioOnDownmix)
    } else {
        ffmpegAudioRenderer?.setAudioOutputChannels(null, 0)
        ffmpegAudioRenderer?.setDownmixNormalizationEnabled(false)
    }

    _exoPlayer?.let { player ->
        reselectForAudioChange(player)
        if (!wasPlaying || userPausedManually) {
            player.playWhenReady = false
            player.pause()
        }
    }
}

internal fun PlayerRuntimeController.applyMpvBluetoothAudioRouteInPlace(isBluetooth: Boolean) {
    val view = mpvView ?: return
    val wasPlaying = hasActivePlayIntent() && !userPausedManually
    applyMpvPassthroughCodecs(view)
    view.applyBluetoothAudioRoute(isBluetooth, reloadOutput = true)
    // ao-reload can drop live properties; re-pin the current per-route delay.
    view.setAudioDelayMs(_uiState.value.audioDelayMs)
    view.applyAudioAmplificationDb(_uiState.value.audioAmplificationDb, _uiState.value.nightMode)
    if (!wasPlaying || userPausedManually) {
        view.setPaused(true)
    }
}
