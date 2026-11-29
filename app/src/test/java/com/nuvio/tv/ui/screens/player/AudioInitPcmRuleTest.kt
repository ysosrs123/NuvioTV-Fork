package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioInitPcmRuleTest {

    /**
     * The order the error handler takes after a refused sound output (PlayerRuntimeControllerInitialization, the
     * same-output retry, then the shared budget of five rebuilds, the PCM rebuild, then safe audio, forced PCM and
     * sound off). The order is written out here, not run through the controller; each decision in it is the real one:
     * [PlaybackRecoveryGate], [CompressedOutputCheck.skipSameConfigRetry], [PlayerAudioFallbackPolicy] and the rule
     * under test. A rebuild that flushes the playback state starts the retry count over. Every build that still asks
     * for the refused output fails. [outputHeldElsewhere]: the refused format is listed live and the companion Dolby
     * open is refused too, so another app holds the output.
     */
    private fun builds(
        pcmAvailable: (tried: Boolean) -> Boolean,
        sameOutputRetry: (tried: Boolean, safe: Boolean) -> Boolean,
        outputHeldElsewhere: Boolean = false
    ): List<String> {
        val gate = PlaybackRecoveryGate()
        val headers = emptyMap<String, String>()
        var tried = false
        var safe = false
        var soundOff = false
        var budget = 0
        val out = mutableListOf<String>()
        while (out.size < 20) {
            gate.begin(URL, headers)
            out += when {
                soundOff -> "no sound"
                tried -> "pcm"
                safe -> "safe"
                else -> "forced"
            }
            if (tried || soundOff) return out
            val skip = sameOutputRetry(tried, safe) && CompressedOutputCheck.skipSameConfigRetry(
                pcmFallbackAvailable = pcmAvailable(tried),
                refusedListedLive = outputHeldElsewhere,
                ownTrackMayHold = false,
                companionOpened = if (outputHeldElsewhere) false else null
            )
            if (sameOutputRetry(tried, safe) && !skip && gate.canRetryAudio() && ++budget <= BUDGET) {
                gate.nextAudioDelayMs()
                continue
            }
            if (++budget > BUDGET) return out + "error card"
            if (pcmAvailable(tried)) {
                tried = true
                gate.cancel(resetIdentity = false)
                continue
            }
            when (PlayerAudioFallbackPolicy.nextStep(safe, tried, soundOff)) {
                PlayerAudioFallbackPolicy.Step.SAFE_AUDIO -> safe = true
                PlayerAudioFallbackPolicy.Step.FORCE_PCM -> tried = true
                PlayerAudioFallbackPolicy.Step.DISABLE_AUDIO -> soundOff = true
                null -> return out + "error card"
            }
            gate.cancel(resetIdentity = true)
        }
        return out
    }

    private fun before(decoderPriority: Int, tunneling: Boolean = false, held: Boolean = false) = builds(
        pcmAvailable = { tried -> !tried && decoderPriority == 1 && !tunneling },
        sameOutputRetry = { tried, _ -> !tried },
        outputHeldElsewhere = held
    )

    private fun now(decoderPriority: Int, tunneling: Boolean = false, held: Boolean = false) = builds(
        pcmAvailable = { tried -> AudioInitPcmRule.pcmFallbackAvailable(tried, tunneling) },
        sameOutputRetry = { tried, safe -> AudioInitPcmRule.sameOutputRetryAllowed(tried, safe) },
        outputHeldElsewhere = held
    )

    @Test
    fun outputHeldByAnotherApp_preferAppNowGoesToPcmAfterOneRefusal() {
        assertEquals(listOf("forced", "pcm"), before(decoderPriority = 1, held = true))
        assertEquals(listOf("forced", "forced", "forced", "safe", "safe", "safe", "error card"), before(2, held = true))
        assertEquals(listOf("forced", "pcm"), now(decoderPriority = 2, held = true))
    }

    @Test
    fun preferApp_usedToSpendAllSixBuildsOnTheRefusedOutput() {
        // Inbox 580: six builds in 40 s, each "AudioTrack init failed 0 Config(48000, 12, 5, 12288)", then the card.
        assertEquals(
            listOf("forced", "forced", "forced", "safe", "safe", "safe", "error card"),
            before(decoderPriority = 2)
        )
    }

    @Test
    fun preferApp_nowEndsInPcmAfterTheSameOutputWasTriedThreeTimes() {
        assertEquals(listOf("forced", "forced", "forced", "pcm"), now(decoderPriority = 2))
    }

    @Test
    fun deviceOnlyDecoders_endInPcmToo() {
        assertEquals(listOf("forced", "forced", "forced", "pcm"), now(decoderPriority = 0))
    }

    @Test
    fun preferDevice_isUnchanged() {
        assertEquals(before(decoderPriority = 1), now(decoderPriority = 1))
        assertEquals(listOf("forced", "forced", "forced", "pcm"), now(decoderPriority = 1))
    }

    @Test
    fun withTunnelling_theSafeBuildIsNotRetried_andPcmFollows() {
        assertEquals(
            listOf("forced", "forced", "forced", "safe", "safe", "safe", "error card"),
            before(decoderPriority = 1, tunneling = true)
        )
        assertEquals(
            listOf("forced", "forced", "forced", "safe", "pcm"),
            now(decoderPriority = 1, tunneling = true)
        )
    }

    @Test
    fun pcmIsTriedOncePerStream() {
        assertTrue(AudioInitPcmRule.pcmFallbackAvailable(pcmTried = false, tunnelingEnabled = false))
        assertFalse(AudioInitPcmRule.pcmFallbackAvailable(pcmTried = true, tunnelingEnabled = false))
        assertFalse(AudioInitPcmRule.sameOutputRetryAllowed(pcmTried = true, safeAudioActive = false))
    }

    @Test
    fun forcedDolbyDigital_isHonouredFirstAndLetGoForThePcmRebuild() {
        assertTrue(AudioInitPcmRule.forcedDolbyDigitalActive(true, 2, bluetoothOutput = false, pcmTried = false))
        assertFalse(AudioInitPcmRule.forcedDolbyDigitalActive(true, 2, bluetoothOutput = false, pcmTried = true))
        assertFalse(AudioInitPcmRule.forcedDolbyDigitalActive(true, 0, bluetoothOutput = false, pcmTried = false))
        assertFalse(AudioInitPcmRule.forcedDolbyDigitalActive(true, 1, bluetoothOutput = true, pcmTried = false))
        assertFalse(AudioInitPcmRule.forcedDolbyDigitalActive(false, 1, bluetoothOutput = false, pcmTried = false))
    }

    /** One film's builds: which reasons moved it to PCM, then what its next rebuild starts as. */
    private fun nextBuildIsPcm(vararg reasons: AudioInitPcmRule.Reason): Boolean {
        val kept = mutableSetOf<String>()
        for (reason in reasons) if (AudioInitPcmRule.keepsPcmForStream(reason)) kept += URL
        return AudioInitPcmRule.startsAsPcm(URL, iecDecodeUrls = emptySet(), keptPcmUrls = kept)
    }

    @Test
    fun refusedOutput_keepsTheFilmOnPcmForLaterRebuilds() {
        // Inbox 580: after the PCM rebuild a network-drop rebuild must not ask for Dolby Digital again.
        assertTrue(nextBuildIsPcm(AudioInitPcmRule.reasonForInitFailure(outputBusy = false)))
    }

    @Test
    fun outputHeldByAnotherApp_passthroughComesBackWhenItIsFreed() {
        // The busy-output return rebuilds once the output is free: that build must be a bitstream one again.
        assertEquals(AudioInitPcmRule.Reason.OUTPUT_BUSY, AudioInitPcmRule.reasonForInitFailure(outputBusy = true))
        assertFalse(nextBuildIsPcm(AudioInitPcmRule.reasonForInitFailure(outputBusy = true)))
    }

    @Test
    fun routeChangeOrStuckOutput_isNotKept() {
        // RecoveryRouteCheck RETRY_PCM, the stuck-output rung and the fallback ladder use the default reason.
        assertFalse(nextBuildIsPcm(AudioInitPcmRule.Reason.OTHER))
        assertFalse(nextBuildIsPcm(AudioInitPcmRule.Reason.OTHER, AudioInitPcmRule.Reason.OUTPUT_BUSY))
    }

    @Test
    fun iecDecodedStream_stillStartsAsPcm() {
        assertTrue(AudioInitPcmRule.startsAsPcm(URL, iecDecodeUrls = setOf(URL), keptPcmUrls = emptySet()))
        assertFalse(AudioInitPcmRule.startsAsPcm(URL, iecDecodeUrls = setOf("http://127.0.0.1/b.mkv"), keptPcmUrls = emptySet()))
    }

    private companion object {
        const val URL = "http://127.0.0.1/a.mkv"
        const val BUDGET = 5
    }
}
