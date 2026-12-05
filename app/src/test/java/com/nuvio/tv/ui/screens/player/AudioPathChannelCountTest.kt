package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AudioPathChannelCountTest {

    private val mask51 = 0xFC
    private val mask71 = 0x18FC

    private fun source(mime: String, channels: Int): Format =
        Format.Builder().setSampleMimeType(mime).setChannelCount(channels).build()

    @Test
    fun atmosDdPlus_usesTheBedCount_notTheRouteMask() {
        val joc51 = source(MimeTypes.AUDIO_E_AC3_JOC, 6)
        assertEquals(6, audioPathChannelCount(C.ENCODING_E_AC3_JOC, mask71, joc51))
        val joc71 = source(MimeTypes.AUDIO_E_AC3_JOC, 8)
        assertEquals(8, audioPathChannelCount(C.ENCODING_E_AC3_JOC, mask71, joc71))
    }

    @Test
    fun atmosDdPlus_withoutAMatchingSource_isLeftOut() {
        assertEquals(Format.NO_VALUE, audioPathChannelCount(C.ENCODING_E_AC3_JOC, mask71, null))
        val dts = source(MimeTypes.AUDIO_DTS, 6)
        assertEquals(Format.NO_VALUE, audioPathChannelCount(C.ENCODING_E_AC3_JOC, mask71, dts))
    }

    @Test
    fun atmosDdPlus_fromASourceLabelledPlainDdPlus_usesItsCount() {
        val plain = source(MimeTypes.AUDIO_E_AC3, 6)
        assertEquals(6, audioPathChannelCount(C.ENCODING_E_AC3_JOC, mask71, plain))
    }

    @Test
    fun otherEncodings_keepCountingTheChannelMask() {
        val plain = source(MimeTypes.AUDIO_E_AC3, 6)
        assertEquals(8, audioPathChannelCount(C.ENCODING_E_AC3, mask71, plain))
        assertEquals(6, audioPathChannelCount(C.ENCODING_AC3, mask51, source(MimeTypes.AUDIO_DTS, 6)))
        assertEquals(2, audioPathChannelCount(C.ENCODING_PCM_16BIT, 0x0C, null))
        assertEquals(0, audioPathChannelCount(C.ENCODING_PCM_FLOAT, 0, null))
    }
}
