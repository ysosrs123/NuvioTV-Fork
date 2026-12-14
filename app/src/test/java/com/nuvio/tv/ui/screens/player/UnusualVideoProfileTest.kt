package com.nuvio.tv.ui.screens.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnusualVideoProfileTest {
    @Test fun hevcProfileFourIsRangeExtensions() {
        assertEquals(UnusualVideoProfile.HevcRangeExtensions, UnusualVideoProfile.of("hvc1.4.10.L120.9C.08"))
        assertEquals(UnusualVideoProfile.HevcRangeExtensions, UnusualVideoProfile.of("hev1.A4.10.L120.90"))
    }

    @Test fun h264High10IsTenBit() {
        assertEquals(UnusualVideoProfile.H264TenBit, UnusualVideoProfile.of("avc1.6E0033"))
        assertEquals(UnusualVideoProfile.H264TenBit, UnusualVideoProfile.of("mp4a.40.2, avc3.6e0029"))
        assertEquals(UnusualVideoProfile.HevcRangeExtensions, UnusualVideoProfile.of("mp4a.40.2, hvc1.4.10.L120.9C.08"))
    }

    @Test fun commonProfilesAreNotUnusual() {
        assertNull(UnusualVideoProfile.of("hvc1.2.4.L153.B0"))
        assertNull(UnusualVideoProfile.of("hvc1.1.6.L120.90"))
        assertNull(UnusualVideoProfile.of("avc1.640028"))
        assertNull(UnusualVideoProfile.of("hvc1.14.10.L120"))
        assertNull(UnusualVideoProfile.of(null))
        assertNull(UnusualVideoProfile.of("dvh1.08.06"))
    }

    @Test fun onlyFilesBiggerThan1080pAreAskedForA1080pCopy() {
        assertTrue(UnusualVideoProfile.isAbove1080p(3840, 2160))
        assertTrue(UnusualVideoProfile.isAbove1080p(2560, 1080))
        assertFalse(UnusualVideoProfile.isAbove1080p(1920, 1080))
        assertFalse(UnusualVideoProfile.isAbove1080p(1920, 1088))
        assertFalse(UnusualVideoProfile.isAbove1080p(1280, 720))
        assertFalse(UnusualVideoProfile.isAbove1080p(1080, 1920))
        assertTrue(UnusualVideoProfile.isAbove1080p(2160, 3840))
    }

    @Test fun aNamedProfileComesFirstThenTheSizeAdvice() {
        assertEquals(BoxCardText.RangeExtensions, BoxCardText.choose(UnusualVideoProfile.HevcRangeExtensions, true, 3840, 2160))
        assertEquals(BoxCardText.TenBitH264, BoxCardText.choose(UnusualVideoProfile.H264TenBit, false, 0, 0))
        assertEquals(BoxCardText.NoDetail, BoxCardText.choose(null, false, 3840, 2160))
        assertEquals(BoxCardText.AskFor1080p, BoxCardText.choose(null, true, 3840, 2160))
        assertEquals(BoxCardText.AnotherCopy, BoxCardText.choose(null, true, 1920, 1080))
        assertEquals(BoxCardText.AnotherCopy, BoxCardText.choose(null, true, 1080, 1920))
    }

    @Test fun aBoxTooSlowForSoftwareSaysSoForRangeExtensionsOnly() {
        assertEquals(
            BoxCardText.RangeExtensionsTooSlow,
            BoxCardText.choose(UnusualVideoProfile.HevcRangeExtensions, true, 1920, 1080, softwareTooSlow = true)
        )
        assertEquals(
            BoxCardText.TenBitH264,
            BoxCardText.choose(UnusualVideoProfile.H264TenBit, true, 1920, 1080, softwareTooSlow = true)
        )
        assertEquals(BoxCardText.AnotherCopy, BoxCardText.choose(null, true, 1920, 1080, softwareTooSlow = true))
    }

    @Test fun aDecoderThatFailsOnAnUnusualProfileIsTheBox() {
        val failed = PlaybackException.ERROR_CODE_DECODING_FAILED
        assertTrue(failedOnUnusualProfile(failed, videoRenderer = true, codecs = "hvc1.4.10.L120.9D.08"))
        assertTrue(failedOnUnusualProfile(failed, videoRenderer = true, codecs = "avc1.6E0028"))
        assertFalse(failedOnUnusualProfile(failed, videoRenderer = true, codecs = "hvc1.2.4.L153.B0"))
        assertFalse(failedOnUnusualProfile(failed, videoRenderer = false, codecs = "hvc1.4.10.L120.9D.08"))
        assertFalse(failedOnUnusualProfile(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, videoRenderer = true, codecs = "hvc1.4.10.L120.9D.08"))
    }
}
