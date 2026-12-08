package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HDMI_TX_SETTLE_MS = 1_500L

/** Main thread, once at the first frame of a playback. The output mode can still be switching then, so the read waits. */
internal fun PlayerRuntimeController.noteHdmiOutputSoon() {
    val url = currentStreamUrl
    hdmiOutputNoteJob?.cancel()
    hdmiOutputNoteJob = scope.launch {
        delay(HDMI_TX_SETTLE_MS)
        if (url != currentStreamUrl) return@launch
        val detail = withContext(Dispatchers.IO) { PlaybackStatsDv.hdmiTxEventDetail() } ?: return@launch
        PlaybackRecorder.event(RecorderEvent.HDMI_TX, detail)
    }
}
