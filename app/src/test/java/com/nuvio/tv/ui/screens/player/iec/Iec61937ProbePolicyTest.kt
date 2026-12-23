package com.nuvio.tv.ui.screens.player.iec

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Iec61937ProbePolicyTest {

    @After
    fun tearDown() {
        LiveDirectAudioPlayback.resetForTest()
        PlatformIecAudioTrackFactory.clearForTest()
    }

    @Test
    fun attempt_opensWhenNothingIsLive() {
        assertEquals(
            IecProbeAttemptAction.OPEN,
            iecProbeAttemptAction(
                usable = false,
                passthroughLive = false,
                ignoreLivePassthrough = false
            )
        )
    }

    @Test
    fun attempt_defersWhenPassthroughIsLive() {
        assertEquals(
            IecProbeAttemptAction.DEFER,
            iecProbeAttemptAction(
                usable = false,
                passthroughLive = true,
                ignoreLivePassthrough = false
            )
        )
    }

    @Test
    fun attempt_manualResetOpensEvenWhenPassthroughIsLive() {
        assertEquals(
            IecProbeAttemptAction.OPEN,
            iecProbeAttemptAction(
                usable = false,
                passthroughLive = true,
                ignoreLivePassthrough = true
            )
        )
    }

    @Test
    fun attempt_stopsWhenAlreadyUsable() {
        assertEquals(
            IecProbeAttemptAction.STOP_USABLE,
            iecProbeAttemptAction(
                usable = true,
                passthroughLive = true,
                ignoreLivePassthrough = false
            )
        )
    }

    @Test
    fun attempt_isPostponedWhileDecodedSoundPlays() {
        fun action(usable: Boolean = false, passthroughLive: Boolean = false, manual: Boolean = false) =
            iecProbeAttemptAction(usable, passthroughLive, ignoreLivePassthrough = manual, decodedOutput = true)
        assertEquals(IecProbeAttemptAction.POSTPONE, action())
        assertEquals(IecProbeAttemptAction.POSTPONE, action(passthroughLive = true))
        assertEquals(IecProbeAttemptAction.STOP_USABLE, action(usable = true))
        assertEquals(IecProbeAttemptAction.OPEN, action(manual = true))
    }

    @Test
    fun probe_doesNotStartForADecodingPlayerOrBesideDecodedSound() {
        val factory = PlatformIecAudioTrackFactory()
        LiveDirectAudioPlayback.setDecodedOnlyPlayer(true)
        factory.startProbe()
        assertFalse(factory.iecProbeRunning())
        assertFalse(PlatformIecAudioTrackFactory.iecSettledAt(192_000))

        LiveDirectAudioPlayback.setDecodedOnlyPlayer(false)
        LiveDirectAudioPlayback.takeOverDecodedOutput(this, true)
        factory.startProbe()
        assertFalse(factory.iecProbeRunning())
        assertFalse(PlatformIecAudioTrackFactory.iecSettledAt(192_000))
    }

    @Test
    fun decodedOutput_isNotClearedByAnOlderSinkThatClosesLate() {
        val old = Any()
        val new = Any()
        LiveDirectAudioPlayback.takeOverDecodedOutput(old, true)
        LiveDirectAudioPlayback.takeOverDecodedOutput(new, true)
        LiveDirectAudioPlayback.clearDecodedOutput(old)
        assertTrue(LiveDirectAudioPlayback.probeMustWaitForDecoded())
        LiveDirectAudioPlayback.clearDecodedOutput(new)
        assertFalse(LiveDirectAudioPlayback.probeMustWaitForDecoded())
    }

    @Test
    fun probeLine_saysWhenTheOutputOpened() {
        assertEquals(
            "iec_probe_closed rateHz=192000 usable=false openedMsBefore=35",
            iecProbeLine(192_000, usable = false, tookMs = 35L)
        )
    }

    @Test
    fun directFormat_trueForEncodedPassthrough_falseForPcm() {
        assertTrue(LiveDirectAudioPlayback.isDirectPassthroughFormat(format(MimeTypes.AUDIO_TRUEHD)))
        assertTrue(LiveDirectAudioPlayback.isDirectPassthroughFormat(format(MimeTypes.AUDIO_DTS_HD)))
        assertTrue(LiveDirectAudioPlayback.isDirectPassthroughFormat(format(MimeTypes.AUDIO_AC3)))
        assertTrue(LiveDirectAudioPlayback.isDirectPassthroughFormat(format(MimeTypes.AUDIO_E_AC3)))
        assertFalse(LiveDirectAudioPlayback.isDirectPassthroughFormat(format(MimeTypes.AUDIO_RAW)))
        assertFalse(LiveDirectAudioPlayback.isDirectPassthroughFormat(format(MimeTypes.AUDIO_AAC)))
    }

    @Test
    fun clearingPassthroughLive_notifiesListener() {
        var cleared = 0
        LiveDirectAudioPlayback.setOnPassthroughLiveCleared { cleared++ }
        LiveDirectAudioPlayback.setPassthroughLive(true)
        assertEquals(0, cleared)
        LiveDirectAudioPlayback.setPassthroughLive(true)
        assertEquals(0, cleared)
        LiveDirectAudioPlayback.setPassthroughLive(false)
        assertEquals(1, cleared)
        LiveDirectAudioPlayback.setPassthroughLive(false)
        assertEquals(1, cleared)
    }

    @Test
    fun openFailureImpact_onlyTheProbedEightChannelOutputsClearTheProbe() {
        assertEquals(IecOpenFailureImpact.INVALIDATE_192K, iecOpenFailureImpact(192_000, 8))
        assertEquals(IecOpenFailureImpact.INVALIDATE_176K, iecOpenFailureImpact(176_400, 8))
        assertEquals(IecOpenFailureImpact.NONE, iecOpenFailureImpact(48_000, 2))
        assertEquals(IecOpenFailureImpact.NONE, iecOpenFailureImpact(44_100, 2))
        assertEquals(IecOpenFailureImpact.NONE, iecOpenFailureImpact(192_000, 2))
        assertEquals(IecOpenFailureImpact.NONE, iecOpenFailureImpact(176_400, 2))
    }

    @Test
    fun plainDtsOpenFailure_keepsIecForTrueHdAndDtsHd() {
        PlatformIecAudioTrackFactory.clearForTest()
        PlatformIecAudioTrackFactory.probeFoundIecUsableForTest()
        val factory = PlatformIecAudioTrackFactory()

        assertNull(factory.openHbr(48_000, 2, bufferSizeBytes = 0, sessionId = 0, trueHd = false))
        assertNull(factory.openHbr(44_100, 2, bufferSizeBytes = 0, sessionId = 0, trueHd = false))
        assertNull(factory.openHbr(192_000, 2, bufferSizeBytes = 0, sessionId = 0, trueHd = false))

        assertTrue(factory.iec61937Ready())
        assertTrue(factory.iec61937ReadyAt(192_000))
        assertEquals(
            listOf(HbrOpenStep.IEC61937),
            hbrOpenSteps(
                trueHd = false,
                iecUsable = factory.iec61937ReadyAt(192_000),
                iecSettled = PlatformIecAudioTrackFactory.iecSettledAt(192_000),
                matSupported = false
            )
        )
    }

    @Test
    fun eightChannelOpenFailure_stillClearsTheProbe() {
        PlatformIecAudioTrackFactory.clearForTest()
        PlatformIecAudioTrackFactory.probeFoundIecUsableForTest()
        val factory = PlatformIecAudioTrackFactory()

        assertNull(factory.openHbr(192_000, 8, bufferSizeBytes = 0, sessionId = 0, trueHd = false))

        assertFalse(factory.iec61937Ready())
    }

    @Test
    fun openStepped_retriesTheFullSizeBeforeAnythingSmaller() {
        val tried = mutableListOf<Int>()
        val sleeps = mutableListOf<Long>()
        val result = openIecTrackStepped(
            minBufferBytes = 138_240,
            requestedBufferBytes = 3_072_000,
            frameSizeBytes = 16,
            stepDown = true,
            sleep = { sleeps.add(it) }
        ) { size ->
            tried.add(size)
            if (tried.size == 3) "track" else null
        }
        assertEquals("track" to 3_072_000, result)
        assertEquals(listOf(3_072_000, 3_072_000, 3_072_000), tried)
        assertEquals(listOf(FULL_SIZE_RETRY_MS, FULL_SIZE_RETRY_MS), sleeps)
    }

    @Test
    fun openStepped_aBoxShortOfAudioMemory_getsHalfInsteadOfTheMinimum() {
        val tried = mutableListOf<Int>()
        val sleeps = mutableListOf<Long>()
        val result = openIecTrackStepped(
            minBufferBytes = 138_240,
            requestedBufferBytes = 3_072_000,
            frameSizeBytes = 16,
            stepDown = true,
            sleep = { sleeps.add(it) }
        ) { size ->
            tried.add(size)
            if (size <= 1_000_000) "track" else null
        }
        assertEquals("track" to 768_000, result)
        assertEquals(listOf(3_072_000, 3_072_000, 3_072_000, 3_072_000, 1_536_000, 768_000), tried)
        assertTrue(tried.all { it % 16 == 0 })
        assertEquals(FULL_SIZE_OPEN_ATTEMPTS - 1, sleeps.size)
    }

    @Test
    fun openStepped_stepsKeepWholeFrames() {
        val tried = mutableListOf<Int>()
        openIecTrackStepped<String>(
            minBufferBytes = 10_000,
            requestedBufferBytes = 2_822_400 + 8,
            frameSizeBytes = 16,
            stepDown = true,
            sleep = {}
        ) { size ->
            tried.add(size)
            null
        }
        assertTrue(tried.drop(FULL_SIZE_OPEN_ATTEMPTS).dropLast(1).all { it % 16 == 0 && it > 10_000 })
        assertEquals(10_000, tried.last())
    }

    @Test
    fun openStepped_withoutStepDown_goesFromTheFullSizeToTheMinimum() {
        val tried = mutableListOf<Int>()
        val result = openIecTrackStepped(
            minBufferBytes = 138_240,
            requestedBufferBytes = 3_686_400,
            frameSizeBytes = 16,
            stepDown = false,
            sleep = {}
        ) { size ->
            tried.add(size)
            if (size == 138_240) "min" else null
        }
        assertEquals("min" to 138_240, result)
        assertEquals(List(FULL_SIZE_OPEN_ATTEMPTS) { 3_686_400 } + 138_240, tried)
    }

    @Test
    fun openStepped_aRouteThatOpensAtNoSize_sleepsOnlyBetweenTheFullSizeTries() {
        val tried = mutableListOf<Int>()
        val sleeps = mutableListOf<Long>()
        val result = openIecTrackStepped<String>(
            minBufferBytes = 138_240,
            requestedBufferBytes = 3_072_000,
            frameSizeBytes = 16,
            stepDown = true,
            sleep = { sleeps.add(it) }
        ) { size ->
            tried.add(size)
            null
        }
        assertNull(result)
        assertEquals(FULL_SIZE_OPEN_ATTEMPTS - 1, sleeps.size)
        assertEquals(138_240, tried.last())
        assertEquals(listOf(1_536_000, 768_000, 384_000, 192_000), tried.drop(FULL_SIZE_OPEN_ATTEMPTS).dropLast(1))
    }

    @Test
    fun openStepped_askingForTheMinimumOrLess_triesOnceWithoutSleeping() {
        val tried = mutableListOf<Int>()
        val sleeps = mutableListOf<Long>()
        val result = openIecTrackStepped<String>(
            minBufferBytes = 138_240,
            requestedBufferBytes = 0,
            frameSizeBytes = 16,
            stepDown = true,
            sleep = { sleeps.add(it) }
        ) { size ->
            tried.add(size)
            null
        }
        assertNull(result)
        assertEquals(listOf(138_240), tried)
        assertTrue(sleeps.isEmpty())
        assertNull(openIecTrackStepped(0, 3_072_000, 16, stepDown = true, sleep = {}) { "never" })
    }

    private fun format(mime: String): Format {
        return Format.Builder().setSampleMimeType(mime).build()
    }
}
