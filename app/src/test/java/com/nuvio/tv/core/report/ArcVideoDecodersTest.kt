package com.nuvio.tv.core.report

import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcVideoDecodersTest {

    @After
    fun tearDown() = ArcVideoDecoders.clear()

    @Test
    fun `nothing held reads none`() {
        assertEquals("none", ArcVideoDecoders.describe(nowMs = 10_000L, releasing = 0))
    }

    @Test
    fun `open and recently closed decoders are listed with their owners`() {
        val player = Any()
        val trailer = Any()
        ArcVideoDecoders.opened(player, "player", "OMX.MS.AVC.Decoder", nowMs = 1_000L)
        ArcVideoDecoders.opened(trailer, "trailer", "c2.x.hevc.decoder", nowMs = 2_000L)
        ArcVideoDecoders.closed(trailer, nowMs = 12_000L)

        assertEquals(
            "player OMX.MS.AVC.Decoder open 12.0 s; trailer c2.x.hevc.decoder closed 1.0 s ago; 1 still being released",
            ArcVideoDecoders.describe(nowMs = 13_000L, releasing = 1)
        )
    }

    @Test
    fun `a close older than the window is left out`() {
        val trailer = Any()
        ArcVideoDecoders.opened(trailer, "trailer", "c2.x.hevc.decoder", nowMs = 0L)
        ArcVideoDecoders.closed(trailer, nowMs = 1_000L)

        assertEquals("none", ArcVideoDecoders.describe(nowMs = 60_000L, releasing = 0))
    }

    @Test
    fun `a decoder whose owner has gone reads closed without a time`() {
        val player = Any()
        ArcVideoDecoders.opened(player, "player", "OMX.MS.HEVC.Decoder", alive = { false }, nowMs = 0L)

        assertEquals("player OMX.MS.HEVC.Decoder closed", ArcVideoDecoders.describe(nowMs = 5_000L, releasing = 0))
    }

    @Test
    fun `released players do not pile up in the map`() {
        repeat(200) { i ->
            ArcVideoDecoders.opened(Any(), "trailer", "c2.x.hevc.decoder", alive = { false }, nowMs = i * 1_000L)
        }

        assertTrue(ArcVideoDecoders.heldCount() <= 1)
    }

    @Test
    fun `a released player lets its decoder go without asking the player`() {
        val time = AnalyticsListener.EventTime(0L, Timeline.EMPTY, 0, null, 0L, Timeline.EMPTY, 0, null, 0L, 0L)
        val listener = ArcVideoDecoders.watching("trailer") { true }

        listener.onVideoDecoderInitialized(time, "c2.x.hevc.decoder", 0L, 0L)
        assertEquals(1, ArcVideoDecoders.heldCount())

        listener.onPlayerReleased(time)
        assertEquals(0, ArcVideoDecoders.heldCount())
        assertEquals("trailer c2.x.hevc.decoder closed 1.0 s ago", ArcVideoDecoders.describe(nowMs = 1_000L, releasing = 0))
    }

    @Test
    fun `held decoders are capped even when their owners never say they closed`() {
        repeat(50) { i ->
            ArcVideoDecoders.opened(Any(), "player", "OMX.MS.AVC.Decoder", nowMs = i * 1_000L)
        }

        assertEquals(12, ArcVideoDecoders.heldCount())
        assertTrue(ArcVideoDecoders.describe(nowMs = 60_000L, releasing = 0).startsWith("player OMX.MS.AVC.Decoder open 22.0 s"))
    }

    @Test
    fun `reason names the cause, the root, Android's code and its hints`() {
        assertEquals(
            "CodecException: Error 0xfffffff4, from IllegalStateException: no instance, " +
                "android error 1100 (insufficient resources), Android says it may pass, diag android.media.MediaCodec.error_neg_12",
            ArcVideoDecoders.reasonText(
                causeClass = "CodecException",
                causeMessage = "Error 0xfffffff4",
                rootClass = "IllegalStateException",
                rootMessage = "no instance",
                codecError = 1100,
                transient = true,
                recoverable = false,
                diagnostic = "android.media.MediaCodec.error_neg_12"
            )
        )
    }

    @Test
    fun `reason is empty when nothing is known`() {
        assertEquals(null, ArcVideoDecoders.reasonText(null, null, null, null, null, null, null, null))
    }

    @Test
    fun `codec error names`() {
        assertEquals("insufficient resources", ArcVideoDecoders.codecErrorName(1100))
        assertEquals("codec reclaimed by Android", ArcVideoDecoders.codecErrorName(1101))
        assertEquals("other", ArcVideoDecoders.codecErrorName(0))
    }

    @Test
    fun `limits list software decoders and the refused decoder's instance count`() {
        assertEquals(
            "video/avc decoders: OMX.MS.AVC.Decoder, c2.android.avc.decoder (software); OMX.MS.AVC.Decoder allows 2 at once",
            ArcVideoDecoders.limitsText(
                mime = "video/avc",
                decoders = listOf("OMX.MS.AVC.Decoder" to false, "c2.android.avc.decoder" to true),
                refused = "OMX.MS.AVC.Decoder",
                allowedAtOnce = 2
            )
        )
        assertEquals(
            "video/hevc decoders: none; OMX.MS.HEVC.Decoder allows an unknown number at once",
            ArcVideoDecoders.limitsText("video/hevc", emptyList(), "OMX.MS.HEVC.Decoder", -1)
        )
    }

    @Test
    fun `codec lines keep only Android's codec tags, newest last`() {
        val lines = listOf(
            "12-14 10:13:01.100 W/JankStats( 7159): JANK: 52ms",
            "12-14 10:13:01.200 E/ACodec  ( 7159): Unable to instantiate codec 'OMX.MS.AVC.Decoder' with err 0xfffffff4.",
            "12-14 10:13:01.210 E/MediaCodec( 7159): Codec reported err 0xfffffff4, actionCode 0, while in state 1",
            "12-14 10:13:01.300 I/NuvioExoEvent( 7159): EXO_EVENT: name=player_error",
            "12-14 10:13:01.400 W/OMXClient( 7159): component OMX.MS.AVC.Decoder busy",
            "not a log line"
        )

        assertEquals(
            listOf(lines[1], lines[2], lines[4]),
            ArcVideoDecoders.codecLines(lines)
        )
        assertEquals(listOf(lines[4]), ArcVideoDecoders.codecLines(lines, max = 1))
    }

    @Test
    fun `refusal details read the decoder failure inside the player error`() {
        val format = Format.Builder().setSampleMimeType("video/avc").build()
        val init = MediaCodecRenderer.DecoderInitializationException(format, IllegalStateException("boom"), false, -49999)
        val details = ArcVideoDecoders.refusalDetails(RuntimeException("player error", init))

        assertEquals("none found", details["decodersTried"])
        assertEquals("video/avc", details["decoderMime"])
        assertTrue(details["reason1"].orEmpty().startsWith("IllegalStateException: boom"))
    }

    @Test
    fun `other errors give no refusal details`() {
        assertEquals(emptyMap<String, String>(), ArcVideoDecoders.refusalDetails(RuntimeException("no decoder here")))
    }
}
