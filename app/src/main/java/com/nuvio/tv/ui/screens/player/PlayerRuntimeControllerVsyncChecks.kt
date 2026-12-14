package com.nuvio.tv.ui.screens.player

import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import com.nuvio.tv.core.player.DisplayRefreshMeter
import com.nuvio.tv.core.player.VsyncCheckPlan
import com.nuvio.tv.core.player.VsyncMoment
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class VsyncCheckState {
    var switchJob: Job? = null
    var resumeJob: Job? = null
    var lastReading: DisplayRefreshMeter.Reading? = null
    var pausedAtMs: Long = -1L
    var lastResumeCheckMs: Long? = null
}

internal fun PlayerRuntimeController.scheduleSwitchVsyncCheck(reading: DisplayRefreshMeter.Reading) {
    val state = vsyncChecks
    state.lastReading = reading
    state.switchJob?.cancel()
    state.switchJob = scope.launch {
        delay(VsyncCheckPlan.afterSwitchDelayMs())
        runVsyncCheck(VsyncMoment.AFTER_SWITCH)
    }
}

internal fun PlayerRuntimeController.noteVsyncPlayState(isPlaying: Boolean, playWhenReady: Boolean) {
    val state = vsyncChecks
    val now = SystemClock.elapsedRealtime()
    if (!isPlaying) {
        if (!playWhenReady) {
            state.pausedAtMs = now
            state.resumeJob?.cancel()
        }
        return
    }
    val pausedAt = state.pausedAtMs
    if (pausedAt < 0) return
    state.pausedAtMs = -1L
    val delayMs = VsyncCheckPlan.afterResumeDelayMs(now - pausedAt, now, state.lastResumeCheckMs) ?: return
    state.resumeJob?.cancel()
    state.resumeJob = scope.launch {
        delay(delayMs)
        if (runVsyncCheck(VsyncMoment.AFTER_RESUME)) state.lastResumeCheckMs = SystemClock.elapsedRealtime()
    }
}

private fun PlayerRuntimeController.runVsyncCheck(moment: VsyncMoment): Boolean {
    if (!VsyncCheckPlan.runsNow(_uiState.value.isPlaying, hasRenderedFirstFrame)) return false
    val reading = vsyncChecks.lastReading ?: DisplayRefreshMeter.latest
    val androidHz = reading?.androidHz ?: displayRefreshRate()
    DisplayRefreshMeter.check(moment, androidHz, reading?.seamless)
    return true
}

private fun PlayerRuntimeController.displayRefreshRate(): Float = runCatching {
    context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
}.getOrNull() ?: 0f
