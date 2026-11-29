package com.nuvio.tv.ui.screens.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelledCodecRuntimeFailureTest {
    private val runtime = PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK

    @Test
    fun aVideoDecoderThatFailsUnderTunnellingIsRetriedWithoutIt() {
        assertTrue(tunnelledCodecRuntimeFailure(runtime, codecFailed = true, audioOutputFailure = false, tunnelled = true, tunnelAlreadyOff = false))
    }

    @Test
    fun onlyOncePerStream() {
        assertFalse(tunnelledCodecRuntimeFailure(runtime, codecFailed = true, audioOutputFailure = false, tunnelled = true, tunnelAlreadyOff = true))
    }

    @Test
    fun leavesOtherFailuresToTheirOwnSteps() {
        assertFalse(tunnelledCodecRuntimeFailure(runtime, codecFailed = true, audioOutputFailure = false, tunnelled = false, tunnelAlreadyOff = false))
        assertFalse(tunnelledCodecRuntimeFailure(runtime, codecFailed = true, audioOutputFailure = true, tunnelled = true, tunnelAlreadyOff = false))
        assertFalse(tunnelledCodecRuntimeFailure(runtime, codecFailed = false, audioOutputFailure = false, tunnelled = true, tunnelAlreadyOff = false))
        assertFalse(
            tunnelledCodecRuntimeFailure(
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                codecFailed = true,
                audioOutputFailure = false,
                tunnelled = true,
                tunnelAlreadyOff = false
            )
        )
    }

    @Test
    fun anAudioDecoderFailureDoesNotCount() {
        assertFalse(tunnelledCodecRuntimeFailure(runtime, codecFailed = true, audioOutputFailure = false, tunnelled = true,
            tunnelAlreadyOff = false, failingMimeType = "audio/eac3"))
        assertTrue(tunnelledCodecRuntimeFailure(runtime, codecFailed = true, audioOutputFailure = false, tunnelled = true,
            tunnelAlreadyOff = false, failingMimeType = "video/dolby-vision"))
    }
}
