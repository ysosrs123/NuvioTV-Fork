package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRoutingSnapshotTest {

    @Test
    fun iecActive_resolvesIecPassthrough() {
        val routing = resolveAudioRoutingSnapshot(
            sourceMime = MimeTypes.AUDIO_TRUEHD,
            sourceChannelCount = 8,
            isIecActive = true,
            isTranscodingAc3 = false,
            isAudioPathActive = false,
            sinkMime = MimeTypes.AUDIO_TRUEHD,
            sinkChannelCount = 8
        )
        assertNotNull(routing)
        assertEquals(AudioRoutingMode.PASSTHROUGH_IEC, routing?.mode)
        assertEquals("passthrough (IEC)", routing?.outputFormat)
        assertFalse(routing!!.isFallback)
    }

    @Test
    fun transcodeAc3_resolvesTranscodeAc3Fallback() {
        val routing = resolveAudioRoutingSnapshot(
            sourceMime = MimeTypes.AUDIO_TRUEHD,
            sourceChannelCount = 8,
            isIecActive = false,
            isTranscodingAc3 = true,
            isAudioPathActive = true,
            sinkMime = MimeTypes.AUDIO_AC3,
            sinkChannelCount = 6
        )
        assertNotNull(routing)
        assertEquals(AudioRoutingMode.TRANSCODE_AC3, routing?.mode)
        assertEquals("transcode AC-3 5.1", routing?.outputFormat)
        assertTrue(routing!!.isFallback)
    }

    @Test
    fun directPassthrough_resolvesDirectPassthrough() {
        val routing = resolveAudioRoutingSnapshot(
            sourceMime = MimeTypes.AUDIO_AC3,
            sourceChannelCount = 6,
            isIecActive = false,
            isTranscodingAc3 = false,
            isAudioPathActive = false,
            sinkMime = MimeTypes.AUDIO_AC3,
            sinkChannelCount = 6
        )
        assertNotNull(routing)
        assertEquals(AudioRoutingMode.PASSTHROUGH_DIRECT, routing?.mode)
        assertEquals("passthrough (direct)", routing?.outputFormat)
        assertFalse(routing!!.isFallback)
    }

    @Test
    fun surroundDecodedToStereoPcm_resolvesPcmFallback() {
        val routing = resolveAudioRoutingSnapshot(
            sourceMime = MimeTypes.AUDIO_TRUEHD,
            sourceChannelCount = 8,
            isIecActive = false,
            isTranscodingAc3 = false,
            isAudioPathActive = true,
            sinkMime = MimeTypes.AUDIO_RAW,
            sinkChannelCount = 2
        )
        assertNotNull(routing)
        assertEquals(AudioRoutingMode.PCM, routing?.mode)
        assertEquals("PCM 2.0 (fallback)", routing?.outputFormat)
        assertTrue(routing!!.isFallback)
    }

    @Test
    fun stereoAacDecodedToStereoPcm_resolvesNativePcm() {
        val routing = resolveAudioRoutingSnapshot(
            sourceMime = MimeTypes.AUDIO_AAC,
            sourceChannelCount = 2,
            isIecActive = false,
            isTranscodingAc3 = false,
            isAudioPathActive = false,
            sinkMime = MimeTypes.AUDIO_RAW,
            sinkChannelCount = 2
        )
        assertNotNull(routing)
        assertEquals(AudioRoutingMode.PCM, routing?.mode)
        assertEquals("PCM 2.0", routing?.outputFormat)
        assertFalse(routing!!.isFallback)
    }

    @Test
    fun multichannelFlacDecodedToMultichannelPcm_resolvesNativePcm() {
        val routing = resolveAudioRoutingSnapshot(
            sourceMime = MimeTypes.AUDIO_FLAC,
            sourceChannelCount = 6,
            isIecActive = false,
            isTranscodingAc3 = false,
            isAudioPathActive = false,
            sinkMime = MimeTypes.AUDIO_RAW,
            sinkChannelCount = 6
        )
        assertNotNull(routing)
        assertEquals(AudioRoutingMode.PCM, routing?.mode)
        assertEquals("PCM 5.1", routing?.outputFormat)
        assertFalse(routing!!.isFallback)
    }

    @Test
    fun nullSourceMime_returnsNull() {
        val routing = resolveAudioRoutingSnapshot(
            sourceMime = null,
            sourceChannelCount = -1,
            isIecActive = false,
            isTranscodingAc3 = false,
            isAudioPathActive = false,
            sinkMime = null,
            sinkChannelCount = -1
        )
        assertNull(routing)
    }

    private fun tunnelled(
        sinkMime: String?,
        sinkChannelCount: Int,
        sourceMime: String = MimeTypes.AUDIO_E_AC3,
        sourceChannelCount: Int = 6,
        isIecActive: Boolean = false,
        isTranscodingAc3: Boolean = false
    ) = resolveAudioRoutingSnapshot(
        sourceMime = sourceMime,
        sourceChannelCount = sourceChannelCount,
        isIecActive = isIecActive,
        isTranscodingAc3 = isTranscodingAc3,
        isAudioPathActive = true,
        sinkMime = sinkMime,
        sinkChannelCount = sinkChannelCount,
        isTunnelled = true
    )?.outputFormat

    @Test
    fun tunnelledPlayback_isNamedInTheLabel() {
        assertEquals("passthrough (direct, tunnelled)", tunnelled(MimeTypes.AUDIO_E_AC3, 6))
        assertEquals("PCM 5.1 (tunnelled)", tunnelled(MimeTypes.AUDIO_RAW, 6))
        assertEquals("PCM 2.0 (fallback, tunnelled)", tunnelled(MimeTypes.AUDIO_RAW, 2))
        assertEquals(
            "transcode AC-3 5.1 (tunnelled)",
            tunnelled(MimeTypes.AUDIO_AC3, 6, sourceMime = MimeTypes.AUDIO_DTS, isTranscodingAc3 = true)
        )
    }

    @Test
    fun iecPassthrough_neverCarriesTheTunnelNote() {
        assertEquals(
            "passthrough (IEC)",
            tunnelled(MimeTypes.AUDIO_TRUEHD, 8, sourceMime = MimeTypes.AUDIO_TRUEHD, sourceChannelCount = 8, isIecActive = true)
        )
    }

    @Test
    fun iecPassthrough_namesTheWayTrueHdGoesOut() {
        fun label(payload: com.nuvio.tv.ui.screens.player.iec.HbrPayload) = resolveAudioRoutingSnapshot(
            sourceMime = MimeTypes.AUDIO_TRUEHD,
            sourceChannelCount = 8,
            isIecActive = true,
            isTranscodingAc3 = false,
            isAudioPathActive = false,
            sinkMime = MimeTypes.AUDIO_TRUEHD,
            sinkChannelCount = 8,
            iecPayload = payload
        )?.outputFormat
        assertEquals("passthrough · IEC", label(com.nuvio.tv.ui.screens.player.iec.HbrPayload.IEC_BURST))
        assertEquals("passthrough · MAT", label(com.nuvio.tv.ui.screens.player.iec.HbrPayload.MAT))
    }

    private fun dtsHdOnIec(carrier: Int?, coreOnly: Long = 0L) = resolveAudioRoutingSnapshot(
        sourceMime = MimeTypes.AUDIO_DTS_HD,
        sourceChannelCount = 8,
        isIecActive = true,
        isTranscodingAc3 = false,
        isAudioPathActive = false,
        sinkMime = MimeTypes.AUDIO_DTS_HD,
        sinkChannelCount = 8,
        iecPayload = com.nuvio.tv.ui.screens.player.iec.HbrPayload.IEC_BURST,
        dtsHdCarrierChannels = carrier,
        dtsCoreOnlyBursts = coreOnly
    )!!

    @Test
    fun dtsHdOnIec_namesTheCarrierInUse() {
        assertEquals("passthrough · IEC · 8ch carrier", dtsHdOnIec(8).outputFormat)
        assertEquals("passthrough · IEC · 2ch carrier", dtsHdOnIec(2).outputFormat)
        assertEquals("passthrough · IEC", dtsHdOnIec(null).outputFormat)
        assertFalse(dtsHdOnIec(8).isFallback)
    }

    @Test
    fun dtsHdFramesSentAsCoreOnly_areCountedAndFlagged() {
        val routing = dtsHdOnIec(8, coreOnly = 12L)
        assertEquals("passthrough · IEC · 8ch carrier · core only ×12", routing.outputFormat)
        assertEquals(AudioRoutingMode.PASSTHROUGH_IEC, routing.mode)
        assertTrue(routing.isFallback)
    }

    private fun pcm(encoding: Int, channels: Int = 6, tunnelled: Boolean = false) = resolveAudioRoutingSnapshot(
        sourceMime = MimeTypes.AUDIO_FLAC,
        sourceChannelCount = 6,
        isIecActive = false,
        isTranscodingAc3 = false,
        isAudioPathActive = false,
        sinkMime = MimeTypes.AUDIO_RAW,
        sinkChannelCount = channels,
        isTunnelled = tunnelled,
        sinkPcmEncoding = encoding
    )?.outputFormat

    @Test
    fun pcm_namesTheSampleDepthHandedToTheOutput() {
        assertEquals("PCM 5.1 · 16-bit", pcm(androidx.media3.common.C.ENCODING_PCM_16BIT))
        assertEquals("PCM 5.1 · 24-bit", pcm(androidx.media3.common.C.ENCODING_PCM_24BIT))
        assertEquals("PCM 5.1 · float", pcm(androidx.media3.common.C.ENCODING_PCM_FLOAT))
        assertEquals("PCM 5.1", pcm(androidx.media3.common.Format.NO_VALUE))
        assertEquals("PCM 2.0 (fallback) · 16-bit", pcm(androidx.media3.common.C.ENCODING_PCM_16BIT, channels = 2))
        assertEquals("PCM 5.1 (tunnelled) · 16-bit", pcm(androidx.media3.common.C.ENCODING_PCM_16BIT, tunnelled = true))
    }

    @Test
    fun depthIsNeverShownForABitstream() {
        val label = resolveAudioRoutingSnapshot(
            sourceMime = MimeTypes.AUDIO_AC3,
            sourceChannelCount = 6,
            isIecActive = false,
            isTranscodingAc3 = false,
            isAudioPathActive = false,
            sinkMime = MimeTypes.AUDIO_AC3,
            sinkChannelCount = 6,
            sinkPcmEncoding = androidx.media3.common.C.ENCODING_PCM_16BIT
        )?.outputFormat
        assertEquals("passthrough (direct)", label)
    }

    @Test
    fun rate_showsTheOutputRateOnlyWhenItDiffers() {
        assertEquals("48 kHz", audioRateLabel(48_000, null))
        assertEquals("48 kHz", audioRateLabel(48_000, 48_000))
        assertEquals("96→48 kHz", audioRateLabel(96_000, 48_000))
        assertEquals("44.1 kHz", audioRateLabel(44_100, 44_100))
        assertEquals("44.1→48 kHz", audioRateLabel(44_100, 48_000))
        assertEquals("22.05 kHz", audioRateLabel(22_050, null))
        assertEquals("48 kHz", audioRateLabel(-1, 48_000))
        assertNull(audioRateLabel(-1, null))
    }
}
