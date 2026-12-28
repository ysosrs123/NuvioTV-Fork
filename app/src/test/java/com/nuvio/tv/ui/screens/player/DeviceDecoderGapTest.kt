package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceDecoderGapTest {
    private val dtsHd = MimeTypes.AUDIO_DTS_HD
    private val arc: (String) -> Boolean = { it == dtsHd || it == MimeTypes.AUDIO_AC3 }

    private fun silent(
        priority: Int = 0,
        tried: Boolean = false,
        mimes: List<String?> = listOf(dtsHd),
        playable: Boolean = false
    ) = DeviceDecoderGap.leavesFilmSilent(priority, tried, mimes, playable, arc)

    private fun lacks(
        code: Int = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        priority: Int = 0,
        tried: Boolean = false,
        mime: String? = dtsHd
    ) = DeviceDecoderGap.lacksDecoder(code, priority, tried, mime, arc)

    @Test
    fun `a film with only DTS-HD on a box and TV without DTS is decoded by Arc`() {
        assertTrue(silent())
        assertTrue(silent(mimes = listOf(null, dtsHd)))
    }

    @Test
    fun `one track that plays as it is leaves the setting alone`() {
        assertFalse(silent(mimes = listOf(dtsHd, MimeTypes.AUDIO_AC3), playable = true))
    }

    @Test
    fun `the other decoder settings have Arc's decoder already`() {
        assertFalse(silent(priority = 1))
        assertFalse(silent(priority = 2))
        assertFalse(lacks(priority = 1))
    }

    @Test
    fun `it is tried once, and only for sound Arc can decode`() {
        assertFalse(silent(tried = true))
        assertFalse(silent(mimes = listOf(MimeTypes.AUDIO_AC4)))
        assertFalse(lacks(tried = true))
        assertFalse(lacks(mime = MimeTypes.AUDIO_AC4))
    }

    @Test
    fun `a picked track without a decoder is decoded, other failures are not touched`() {
        assertTrue(lacks())
        assertFalse(lacks(code = PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertFalse(lacks(mime = MimeTypes.VIDEO_H265))
        assertFalse(lacks(mime = null))
    }

    @Test
    fun `later builds of the film start decoded`() {
        assertTrue(AudioInitPcmRule.keepsPcmForStream(AudioInitPcmRule.Reason.NO_DEVICE_DECODER))
        assertFalse(AudioInitPcmRule.keepsPcmForStream(AudioInitPcmRule.Reason.OTHER))
    }
}
