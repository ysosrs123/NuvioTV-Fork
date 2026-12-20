package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProvenOutsideChecksTest {
    private val film = 8_000_000L

    @Test
    fun halfTheFilmRateOrLessIsProvenSlow() {
        assertTrue(PlayerErrorCauses.provenSlow(3_999_999L, film))
        assertFalse(PlayerErrorCauses.provenSlow(4_000_000L, film))
        assertFalse(PlayerErrorCauses.provenSlow(1_000_000L, null))
        assertFalse(PlayerErrorCauses.provenSlow(1_000_000L, 0L))
    }

    /** Report 1055: 0.17 to 0.20 MB/s against 1.06 MB/s (2.73 GB over 2570 s). */
    @Test
    fun report1055IsProvenSlow() {
        val needs = 2_730_000_000L * 8L / 2_570L
        assertTrue(PlayerErrorCauses.provenSlow(200_000L * 8L, needs))
    }

    @Test
    fun deliveryCountsOnlyTimeSpentBuffering() {
        val delivery = RebufferDelivery()
        delivery.started(0L, 1_000_000L)
        delivery.ended(6_000L, 3_000_000L)
        delivery.started(60_000L, 50_000_000L)
        assertEquals(Delivery(4_000_000L, 12_000L), delivery.measured(66_000L, 52_000_000L))
        assertNull(RebufferDelivery().apply { started(0L, 0L) }.measured(4_000L, 1_000_000L))
    }

    /** Reports 962 and 963: nine stops of about a second each, 8.95 s in all, at 14 Mbit/s for a 62 Mbit/s file. */
    @Test
    fun manyShortStopsAddUp() {
        val delivery = RebufferDelivery()
        var bytes = 0L
        (0 until 9).forEach { i ->
            delivery.started(i * 20_000L, bytes)
            bytes += 1_750_000L
            delivery.ended(i * 20_000L + 1_000L, bytes)
        }
        val measured = delivery.measured(200_000L, bytes)!!
        assertEquals(14_000_000L, measured.bitsPerSecond)
        assertTrue(SlowDeliveryCheck.slow(measured, 62_000_000L, rebuffers = 9, bufferingNow = false))
    }

    @Test
    fun shortStopsAndUncountedRoutesMeasureNothing() {
        val delivery = RebufferDelivery()
        delivery.started(0L, 0L)
        delivery.ended(1_500L, 100_000L)
        assertNull(delivery.measured(2_000L, 100_000L))
        delivery.started(5_000L, null)
        assertNull(delivery.measured(30_000L, 9_000_000L))
        delivery.started(40_000L, 9_000_000L)
        delivery.reset()
        assertNull(delivery.measured(60_000L, 19_000_000L))
    }

    @Test
    fun slowDeliveryNeedsStopsBytesAndAProvenShortfall() {
        val slow = Delivery(bytes = 3_000_000L, ms = 20_000L)
        assertTrue(SlowDeliveryCheck.slow(slow, film, rebuffers = 2, bufferingNow = false))
        assertTrue(SlowDeliveryCheck.slow(slow, film, rebuffers = 1, bufferingNow = true))
        assertFalse(SlowDeliveryCheck.slow(slow, film, rebuffers = 1, bufferingNow = false))
        assertFalse(SlowDeliveryCheck.slow(slow, null, rebuffers = 3, bufferingNow = true))
        assertFalse(SlowDeliveryCheck.slow(Delivery(100_000L, 20_000L), film, rebuffers = 3, bufferingNow = true))
        assertFalse(SlowDeliveryCheck.slow(Delivery(12_000_000L, 20_000L), film, rebuffers = 3, bufferingNow = true))
        assertFalse(SlowDeliveryCheck.slow(null, film, rebuffers = 3, bufferingNow = true))
    }

    @Test
    fun threeDifferentServersMakeItEverySource() {
        val seen = SlowSourcesSeen()
        seen.record("cdn1.alpha.com", 2_000_000L, 0L)
        seen.record("cdn2.alpha.com", 2_500_000L, 1_000L)
        seen.record("dl.beta.net", 1_000_000L, 2_000L)
        assertNull("one server's links count once", seen.everywhere(3_000L))
        seen.record("files.gamma.co.uk", 3_000_000L, 4_000L)
        val found = seen.everywhere(5_000L)!!
        assertEquals(3, found.sources)
        assertEquals(3_000_000L, found.fastestBitsPerSecond)
        assertEquals(listOf("alpha.com", "beta.net", "gamma.co.uk"), found.hosts)
    }

    @Test
    fun oldMeasurementsAndUnknownHostsDoNotCount() {
        val seen = SlowSourcesSeen()
        seen.record("a.one.com", 1_000_000L, 0L)
        seen.record(null, 1_000_000L, 1_000L)
        seen.record("b.two.com", 1_000_000L, SlowSourcesSeen.WINDOW_MS)
        seen.record("c.three.com", 1_000_000L, SlowSourcesSeen.WINDOW_MS + 1_000L)
        assertNull(seen.everywhere(SlowSourcesSeen.WINDOW_MS + 2_000L))
    }

    @Test
    fun serverKeys() {
        assertEquals("example.com", SlowSourcesSeen.serverKey("CDN3.Example.com:8443"))
        assertEquals("example.com.au", SlowSourcesSeen.serverKey("dl.example.com.au"))
        assertEquals(SlowSourcesSeen.IP, SlowSourcesSeen.serverKey("10.0.0.5"))
        assertEquals(SlowSourcesSeen.IP, SlowSourcesSeen.serverKey("203.0.113.9:8080"))
        assertEquals(SlowSourcesSeen.IP, SlowSourcesSeen.serverKey("[2001:db8::1]"))
        assertEquals(SlowSourcesSeen.IP, SlowSourcesSeen.serverKey("2001:db8::1"))
        assertNull(SlowSourcesSeen.serverKey(" "))
    }

    @Test
    fun bareIpAddressesCountAsOneServer() {
        val seen = SlowSourcesSeen()
        seen.record("10.0.0.5", 1_000_000L, 0L)
        seen.record("203.0.113.9", 1_000_000L, 1_000L)
        seen.record("cdn.alpha.com", 1_000_000L, 2_000L)
        assertNull(seen.everywhere(3_000L))
    }

    /** Arc fetching much else over the same stretch (artwork, thumbnails) shared the line: that proves nothing. */
    @Test
    fun aStretchWhereArcFetchedMuchElseDoesNotCount() {
        assertTrue(SlowSourcesSeen.lineWasPlayers(playerBytes = 10_000_000L, arcBytes = 12_000_000L))
        assertFalse(SlowSourcesSeen.lineWasPlayers(playerBytes = 10_000_000L, arcBytes = 40_000_000L))
        assertFalse("unknown counts as no", SlowSourcesSeen.lineWasPlayers(10_000_000L, null))
        val seen = SlowSourcesSeen()
        seen.record("a.one.com", 1_000_000L, 0L, lineWasPlayers = false)
        seen.record("b.two.com", 1_000_000L, 1_000L)
        seen.record("c.three.com", 1_000_000L, 2_000L)
        assertNull(seen.everywhere(3_000L))
    }

    @Test
    fun arcsIntakeIsMeasuredOverTheSameStretch() {
        val delivery = RebufferDelivery()
        delivery.reset(nowMs = 1_000L, arcRx = 500_000L)
        delivery.started(10_000L, 2_000_000L, arcRx = 3_000_000L)
        delivery.ended(16_000L, 4_000_000L, arcRx = 5_500_000L)
        assertEquals(2_500_000L, delivery.measured(17_000L, 4_000_000L, 5_600_000L)?.arcBytes)
        delivery.started(20_000L, 4_000_000L, arcRx = null)
        assertNull("one stop Android did not count makes the total unknown", delivery.measured(26_000L, 5_000_000L, 9_000_000L)?.arcBytes)
        assertEquals(Delivery(3_000_000L, 20_000L, 8_500_000L), delivery.sinceStart(21_000L, 3_000_000L, 9_000_000L))
        assertNull(RebufferDelivery().sinceStart(5_000L, 1L, 1L))
    }

    /** A subtitle or sound report while the film plays keeps Send; only a stopped film loses it. */
    @Test
    fun aReportCheckBlocksOnlyWhenPlaybackStopped() {
        assertFalse(ReportOpenCheck.playbackStopped(firstFrameShown = true, errorShown = false, bufferingNow = false))
        assertTrue(ReportOpenCheck.playbackStopped(firstFrameShown = false, errorShown = false, bufferingNow = false))
        assertTrue(ReportOpenCheck.playbackStopped(firstFrameShown = true, errorShown = true, bufferingNow = false))
        assertTrue(ReportOpenCheck.playbackStopped(firstFrameShown = true, errorShown = false, bufferingNow = true))
    }

    @Test
    fun fullStorageIsTheBoxsWhenArcHoldsLittle() {
        val gb = 1024L * 1024L * 1024L
        val mb = 1024L * 1024L
        assertTrue(StorageFullCheck.boxFull(usableBytes = 50 * mb, totalBytes = 8 * gb, arcBytes = 300 * mb))
        assertFalse("Arc's own cache is the likelier filler", StorageFullCheck.boxFull(50 * mb, 8 * gb, 3 * gb))
        assertFalse("over 500 MB", StorageFullCheck.boxFull(50 * mb, 32 * gb, 600 * mb))
        assertFalse("over a tenth of the used space", StorageFullCheck.boxFull(10 * mb, 2 * gb, 400 * mb))
        assertFalse("room left", StorageFullCheck.boxFull(1 * gb, 8 * gb, 100 * mb))
        assertFalse("unknown", StorageFullCheck.boxFull(50 * mb, 8 * gb, null))
    }

    @Test
    fun aDecoderNoIsTheBoxsOnlyWithoutDolbyVisionConversionOrAnAlternative() {
        assertTrue(DecodeProof.allowed(dolbyVision = false, arcConverted = false, alternativeMime = null, alternativeDecodable = false))
        assertFalse(DecodeProof.allowed(true, false, null, false))
        assertFalse(DecodeProof.allowed(false, true, null, false))
        assertFalse(DecodeProof.allowed(false, false, "video/hevc", alternativeDecodable = true))
        assertTrue(DecodeProof.allowed(false, false, "video/hevc", alternativeDecodable = false))
        val dv = androidx.media3.common.Format.Builder().setSampleMimeType("video/hevc").setCodecs("dvhe.07.06").build()
        assertTrue(DecodeProof.isDolbyVision(dv))
        val dvMime = androidx.media3.common.Format.Builder().setSampleMimeType("video/dolby-vision").build()
        assertTrue(DecodeProof.isDolbyVision(dvMime))
        val hevc = androidx.media3.common.Format.Builder().setSampleMimeType("video/hevc").setCodecs("hvc1.2.4.L153.B0").build()
        assertFalse(DecodeProof.isDolbyVision(hevc))
    }

    @Test
    fun rareProfilesFromTheCodecsString() {
        assertEquals(RareProfile("4:2:2 / 4:4:4", null), VideoProfiles.rare("hvc1.4.10.L153.B0"))
        assertEquals("4:2:2 / 4:4:4", VideoProfiles.rareProfile("hev1.A4.10.L120"))
        assertNull(VideoProfiles.rare("hvc1.2.4.L153.B0"))
        assertEquals("10-bit", VideoProfiles.rareProfile("avc1.6E0033"))
        assertEquals("4:2:2", VideoProfiles.rareProfile("avc1.7A0033"))
        assertEquals("4:4:4", VideoProfiles.rareProfile("avc1.F40033"))
        assertNull(VideoProfiles.rare("avc1.640028"))
        assertNull(VideoProfiles.rare(null))
    }

    @Test
    fun softwareDecodingThatFallsBehindOnABoxWithNoChip() {
        assertTrue(SoftwareDecodeCheck.isSoftware("c2.android.av1.decoder"))
        assertTrue(SoftwareDecodeCheck.isSoftware("Libdav1dVideoRenderer dav1d"))
        assertFalse(SoftwareDecodeCheck.isSoftware("OMX.amlogic.hevc.decoder.awesome2"))
        assertNull(SoftwareDecodeCheck.droppedPercent(200, 50))
        assertEquals(25, SoftwareDecodeCheck.droppedPercent(300, 100))
        assertTrue(SoftwareDecodeCheck.tooSlow(software = true, hardwareDecoderExists = false, droppedPercent = 25))
        assertFalse("the box has a chip, so the choice was Arc's", SoftwareDecodeCheck.tooSlow(true, true, 40))
        assertFalse(SoftwareDecodeCheck.tooSlow(true, false, 10))
        assertFalse(SoftwareDecodeCheck.tooSlow(false, false, 60))
    }

    @Test
    fun aDecoderThatNeverShowedAPictureIsProvenOnlyWithEvidence() {
        val rext = VideoProfiles.rare("hvc1.4.10.L153.B0")
        assertEquals(SoftwareDecodeCheck.NeverDecoded.Software, SoftwareDecodeCheck.neverDecoded(true, false, null, true))
        assertEquals(SoftwareDecodeCheck.NeverDecoded.Profile, SoftwareDecodeCheck.neverDecoded(false, true, rext, false))
        assertNull(SoftwareDecodeCheck.neverDecoded(false, true, rext, profileListed = true))
        assertNull(SoftwareDecodeCheck.neverDecoded(false, true, null, true))
        assertNull(SoftwareDecodeCheck.neverDecoded(true, true, null, true))
    }

    /** Report 1279: software HEVC on a 900 MB Fire TV Lite, the box's list said no, then the decoder stopped answering. */
    @Test
    fun aStuckSoftwareDecoderOnARefusedVideoIsTheBox() {
        assertTrue(SoftwareDecodeCheck.unresponsiveInSoftware(true, C.FORMAT_EXCEEDS_CAPABILITIES))
        assertTrue(SoftwareDecodeCheck.unresponsiveInSoftware(true, C.FORMAT_UNSUPPORTED_SUBTYPE))
        assertFalse(SoftwareDecodeCheck.unresponsiveInSoftware(false, C.FORMAT_EXCEEDS_CAPABILITIES))
        assertFalse(SoftwareDecodeCheck.unresponsiveInSoftware(true, C.FORMAT_HANDLED))
        assertFalse(SoftwareDecodeCheck.unresponsiveInSoftware(true, null))
    }

    @Test
    fun retryAfterInSecondsOrAsADate() {
        assertEquals(1859L, PlayerErrorCauses.retryAfterSeconds("1859"))
        assertNull(PlayerErrorCauses.retryAfterSeconds("0"))
        assertNull(PlayerErrorCauses.retryAfterSeconds("soon"))
        assertNull(PlayerErrorCauses.retryAfterSeconds(null))
        val now = 1_796_500_000_000L
        assertEquals(120L, PlayerErrorCauses.retryAfterSeconds("Mon, 07 Dec 2026 11:08:40 GMT", nowMs = 1_796_641_600_000L))
        assertNull(PlayerErrorCauses.retryAfterSeconds("Mon, 07 Dec 2026 11:08:40 GMT", nowMs = now + 10_000_000_000L))
        assertEquals("1859", mapOf("retry-after" to listOf("1859")).retryAfterHeader())
    }

    @Test
    fun waitTexts() {
        assertEquals("40 s", PlayerErrorCauses.waitText(40L))
        assertEquals("31 min", PlayerErrorCauses.waitText(1859L))
        assertEquals("2 h", PlayerErrorCauses.waitText(7_000L))
    }

    @Test
    fun onlyAPlaylistWithNoBytesIsEmpty() {
        assertTrue(PlayerErrorCauses.isEmptyPlaylist(true, true, 0L))
        assertFalse(PlayerErrorCauses.isEmptyPlaylist(true, true, 512L))
        assertFalse(PlayerErrorCauses.isEmptyPlaylist(true, false, null))
        assertFalse(PlayerErrorCauses.isEmptyPlaylist(false, true, 0L))
    }
}
