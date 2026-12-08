package com.nuvio.tv.ui.screens.player.iec

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer

class IecPlainWriterTest {

    private val clock = longArrayOf(0L)
    private val events = mutableListOf<String>()
    private val raw = RecordingSink()

    @Before
    fun setUp() {
        LiveDirectAudioPlayback.resetForTest()
    }

    @After
    fun tearDown() {
        LiveDirectAudioPlayback.resetForTest()
    }

    @Test
    fun offRateNextStep_truthTable() {
        for (trueHd in listOf(true, false)) {
            for (payload in listOf(HbrPayload.IEC_BURST, HbrPayload.MAT, null)) {
                for (keepAlive in listOf(true, false)) {
                    for (plainTried in listOf(true, false)) {
                        for (mat in listOf(true, false)) {
                            val expected = when {
                                !trueHd || payload != HbrPayload.IEC_BURST -> OffRateStep.RAW
                                keepAlive && !plainTried && !mat -> OffRateStep.PLAIN_IEC
                                else -> OffRateStep.MAT_OR_RAW
                            }
                            assertEquals(
                                "trueHd=$trueHd payload=$payload keepAlive=$keepAlive plain=$plainTried mat=$mat",
                                expected,
                                offRateNextStep(trueHd, payload, keepAlive, plainTried, mat)
                            )
                        }
                    }
                }
            }
        }
        assertEquals(OffRateStep.PLAIN_IEC, offRateNextStep(true, HbrPayload.IEC_BURST, true, false, false))
        assertEquals(OffRateStep.MAT_OR_RAW, offRateNextStep(true, HbrPayload.IEC_BURST, true, false, true))
        assertEquals(OffRateStep.MAT_OR_RAW, offRateNextStep(true, HbrPayload.IEC_BURST, true, true, false))
        assertEquals(OffRateStep.MAT_OR_RAW, offRateNextStep(true, HbrPayload.IEC_BURST, false, false, false))
        assertEquals(OffRateStep.RAW, offRateNextStep(false, HbrPayload.IEC_BURST, true, false, false))
        assertEquals(OffRateStep.RAW, offRateNextStep(true, HbrPayload.MAT, true, false, false))
    }

    @Test
    fun keepAliveRule() {
        assertTrue(iecKeepAliveFor(enabled = true, deep = false, plain = false))
        assertFalse(iecKeepAliveFor(enabled = true, deep = false, plain = true))
        assertFalse(iecKeepAliveFor(enabled = true, deep = true, plain = false))
        assertFalse(iecKeepAliveFor(enabled = false, deep = false, plain = false))
    }

    @Test
    fun outputNeedingADeepQueue_tripsOnceThenPlaysOnThePlainWriter() {
        val capped = NeedyTrack()
        val plain = NeedyTrack()
        val factory = Factory(capped, plain)
        val sink = sink(factory)
        sink.setAudioSessionId(7)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        play(sink, listOf(capped, plain), seconds = 30.0)

        assertEquals(1, events.count { it.startsWith("iec_plain_writer reason=head_rate=0.6") })
        assertTrue(factory.plainMarked)
        assertFalse(factory.tooSlowMarked)
        assertEquals(listOf(7, 0), factory.sessionIds)
        assertTrue(sink.isIecActive)
        assertEquals(HbrPayload.IEC_BURST, sink.iecPayload())
        assertFalse(sink.isKeepAliveActive)
        assertNull(sink.iecFillerWhilePlaying())
        assertEquals(0, plain.fillerWrites)
        assertTrue(plain.contentBytes > 0)
        assertTrue("queue kept near the buffer", plain.queuedMs >= 800)
        val plainAt = events.indexOfFirst { it.startsWith("iec_plain_writer") }
        assertTrue("no slow window on the plain track", events.drop(plainAt + 1).none { it.startsWith("iec_head_rate") })
        assertEquals(1, events.count { it.startsWith("iec_reopened") })
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
        assertEquals(0, raw.bytes)
    }

    @Test
    fun plainWriterOnTheRoute_newSinkOpensPlainAtOnce() {
        val track = NeedyTrack()
        val factory = Factory(track, plainOnRoute = true)
        val sink = sink(factory)
        sink.setAudioSessionId(7)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        sink.setVolume(0.2f)
        play(sink, listOf(track), seconds = 3.0)

        assertEquals(listOf(0), factory.sessionIds)
        assertTrue(sink.isIecActive)
        assertFalse(sink.isKeepAliveActive)
        assertEquals(0, track.fillerWrites)
        assertEquals(1f, track.lastVolume)
        assertTrue(events.none { it.startsWith("iec_plain_writer") })
    }

    @Test
    fun noPlainWriterOnTheRoute_keepsTheKeepAliveAndSession() {
        val track = NeedyTrack(needsMs = 0)
        val factory = Factory(track)
        val sink = sink(factory)
        sink.setAudioSessionId(7)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        play(sink, listOf(track), seconds = 3.0)

        assertEquals(listOf(7), factory.sessionIds)
        assertTrue(sink.isKeepAliveActive)
    }

    @Test
    fun plainWriteStall_headMovingNeverFallsBack_headStillFallsBackAfterTwoSeconds() {
        val track = StuckTrack(acceptMs = 300)
        val factory = Factory(track, plainOnRoute = true)
        val sink = sink(factory)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        var au = 0
        var steps = 0
        while (steps < 5_000) {
            if (!sink.handleBuffer(unit(au), au * AU_US, 1)) break
            au++
            steps++
            clock[0] += 1_000_000L
        }
        assertTrue("the track refuses writes", track.written > 0 && steps < 5_000)

        repeat(1_500) {
            track.head++
            if (sink.handleBuffer(unit(au), au * AU_US, 1)) au++
            clock[0] += 1_000_000L
        }
        assertTrue(sink.isIecActive)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })

        repeat(1_900) {
            if (sink.handleBuffer(unit(au), au * AU_US, 1)) au++
            clock[0] += 1_000_000L
        }
        assertTrue(sink.isIecActive)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })

        repeat(200) {
            if (sink.isIecActive && sink.handleBuffer(unit(au), au * AU_US, 1)) au++
            clock[0] += 1_000_000L
        }
        assertFalse(sink.isIecActive)
        assertTrue(events.any { it.startsWith("iec_fallback_to_raw reason=write_stall_ms=") })
    }

    @Test
    fun plainPauseAndResume_waitsForTheReceiverWithoutFallingBack() {
        val track = PausableTrack()
        val sink = plainSink(track)
        feed(sink, track, ms = 2_000, moving = true)
        val before = sink.getCurrentPositionUs(false)

        sink.pause()
        assertEquals(1, track.pauses)
        clock[0] += 5_000_000_000L
        val playsBefore = track.plays
        sink.play()
        assertTrue(track.plays > playsBefore)

        feed(sink, track, ms = 3_000, moving = false)
        assertTrue(sink.isIecActive)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
        val still = sink.getCurrentPositionUs(false)
        assertTrue("position does not go back", still >= before)
        assertTrue("position does not jump", still - before <= 50_000L)

        feed(sink, track, ms = 500, moving = true)
        assertTrue(sink.getCurrentPositionUs(false) > still)
        assertTrue(sink.isIecActive)
        assertEquals(0, track.fillerWrites)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
        assertEquals(0, raw.bytes)
    }

    @Test
    fun plainSeek_flushesInPlaceAndWaitsForTheReceiver() {
        val track = PausableTrack()
        val sink = plainSink(track)
        feed(sink, track, ms = 2_000, moving = true)

        sink.pause()
        sink.flush()
        assertEquals(1, track.flushes)
        ptsBaseUs = 60_000_000L
        au = 0
        sink.play()

        feed(sink, track, ms = 3_000, moving = false)
        assertTrue(sink.isIecActive)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })

        feed(sink, track, ms = 500, moving = true)
        val position = sink.getCurrentPositionUs(false)
        assertTrue("position follows the seek", position in 60_000_000L..61_000_000L)
        assertTrue(sink.isIecActive)
        assertEquals(0, track.fillerWrites)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
        assertEquals(0, raw.bytes)
    }

    @Test
    fun plainResume_onceTheHeadMoved_aTwoSecondStallStillFallsBack() {
        val track = PausableTrack()
        val sink = plainSink(track)
        feed(sink, track, ms = 2_000, moving = true)
        sink.pause()
        clock[0] += 1_000_000_000L
        sink.play()
        feed(sink, track, ms = 3_000, moving = false)
        feed(sink, track, ms = 500, moving = true)

        feed(sink, track, ms = 1_900, moving = false)
        assertTrue(sink.isIecActive)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })

        feed(sink, track, ms = 200, moving = false)
        assertFalse(sink.isIecActive)
        assertTrue(events.any { it.startsWith("iec_fallback_to_raw reason=write_stall_ms=") })
    }

    @Test
    fun plainResume_headNeverMoves_fallsBackAfterTheLongBudget() {
        val track = PausableTrack()
        val sink = plainSink(track)
        feed(sink, track, ms = 2_000, moving = true)
        sink.pause()
        sink.play()

        feed(sink, track, ms = 9_900, moving = false)
        assertTrue(sink.isIecActive)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })

        feed(sink, track, ms = 200, moving = false)
        assertFalse(sink.isIecActive)
        assertTrue(events.any { it.startsWith("iec_fallback_to_raw reason=write_stall_ms=") })
    }

    @Test
    fun plainSeek_headPinnedAtTheOldValue_isLeftOutUntilTheNewStreamPassesIt() {
        val track = OldHeadTrack(countsOn = false)
        val sink = plainSink(track)
        feedOld(sink, track, ms = 3_000)
        assertTrue(track.reportedHead() > 400_000L)

        seek(sink)
        feedOld(sink, track, ms = 8_000)

        assertTrue("the new stream passed the old head", track.reportedHead() > track.oldHead)
        assertTrue(sink.isIecActive)
        assertFalse(sink.isKeepAliveActive)
        assertTrue(events.none { it.startsWith("iec_head_rate") })
        assertTrue(events.none { it.startsWith("iec_reopened") || it.startsWith("iec_fallback_to_raw") })
        assertEquals(0, raw.bytes)
    }

    @Test
    fun plainSeek_headCountingOnFromTheOldValue_isRebasedSoASlowOutputIsStillSeen() {
        val track = OldHeadTrack(countsOn = true)
        val factory = Factory(track, plainOnRoute = true)
        val sink = sink(factory)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feedOld(sink, track, ms = 3_000)

        seek(sink)
        feedOld(sink, track, ms = 2_000)
        assertTrue(sink.isIecActive)
        assertTrue(events.none { it.startsWith("iec_head_rate") })

        track.rate = 0.6
        feedOld(sink, track, ms = 15_000)
        assertTrue(events.any { it.startsWith("iec_head_rate rate=0.") })
        assertTrue(factory.tooSlowMarked)
    }

    private fun seek(sink: IecPassthroughAudioSink) {
        sink.pause()
        sink.flush()
        ptsBaseUs = 600_000_000L
        au = 0
        sink.play()
    }

    private fun feedOld(sink: IecPassthroughAudioSink, track: OldHeadTrack, ms: Int) {
        repeat(ms) {
            track.run()
            for (i in 0 until 2) {
                if (!sink.isIecActive || !sink.handleBuffer(unit(au), ptsBaseUs + au * AU_US, 1)) break
                au++
            }
            clock[0] += 1_000_000L
        }
    }

    private var au = 0
    private var ptsBaseUs = 0L

    private fun plainSink(track: IecAudioTrack): IecPassthroughAudioSink {
        val sink = sink(Factory(track, plainOnRoute = true))
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        return sink
    }

    /** Two TrueHD units per 1 ms step; a moving head plays at the real rate. */
    private fun feed(sink: IecPassthroughAudioSink, track: PausableTrack, ms: Int, moving: Boolean) {
        repeat(ms) {
            if (moving) track.run()
            for (i in 0 until 2) {
                if (!sink.isIecActive || !sink.handleBuffer(unit(au), ptsBaseUs + au * AU_US, 1)) break
                au++
            }
            clock[0] += 1_000_000L
        }
    }

    /** Two TrueHD units per 1 ms step keep a full-rate track full. */
    private fun play(sink: IecPassthroughAudioSink, tracks: List<NeedyTrack>, seconds: Double) {
        var au = 0
        val end = clock[0] + (seconds * 1_000_000_000L).toLong()
        while (clock[0] < end) {
            tracks.forEach { it.run() }
            for (i in 0 until 2) {
                if (!sink.handleBuffer(unit(au), au * AU_US, 1)) break
                au++
            }
            clock[0] += 1_000_000L
        }
    }

    private fun unit(au: Int): ByteBuffer =
        ByteBuffer.wrap(TrueHdMatPackerTest.trueHdAu(frameTime = (au * 40) and 0xFFFF, major = au % 24 == 0))

    private fun sink(factory: IecAudioTrackFactory) = IecPassthroughAudioSink(
        sink = raw,
        trackFactory = factory,
        nanoTime = { clock[0] },
        onDiagnosticEvent = { events.add(it) },
        keepAliveEnabled = true,
        keepAliveThreadEnabled = false,
        audioOutputReady = { true }
    )

    private fun trueHdFormat(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_TRUEHD)
        .setChannelCount(8)
        .setSampleRate(48_000)
        .build()

    /** Hands out the given tracks in order; no Dolby MAT on this box. */
    private class Factory(vararg tracks: IecAudioTrack, private val plainOnRoute: Boolean = false) :
        IecAudioTrackFactory {
        private val left = ArrayDeque(tracks.toList())
        val sessionIds = mutableListOf<Int>()
        var tooSlowMarked = false
        var plainMarked = false

        override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int): IecAudioTrack? {
            if (bufferSizeBytes == 0) return null
            val track = left.removeFirstOrNull() ?: return null
            sessionIds.add(sessionId)
            return track
        }

        override fun canOpen(sampleRate: Int, channelCount: Int): Boolean = true
        override fun iec61937Ready(): Boolean = !tooSlowMarked
        override fun markIecTooSlow() {
            tooSlowMarked = true
        }
        override fun matAvailableAt(sampleRate: Int, channelCount: Int): Boolean = false
        override fun iecPlainWriterOnRoute(): Boolean = plainOnRoute || plainMarked
        override fun markIecPlainWriter() {
            plainMarked = true
        }
    }

    /** An output that plays at the real rate only while at least [needsMs] is queued, and at 0.6 of it below that. */
    private class NeedyTrack(needsMs: Int = 400) : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 192_000 * 16
        private val needsBytes = needsMs.toLong() * BYTES_PER_MS
        private val filler = Iec61937Packer.packTrueHdInPlace(TrueHdMatPacker.paddingOnlyFrame())
        private var written = 0L
        private var headBytes = 0.0
        var contentBytes = 0L
        var fillerWrites = 0
        var lastVolume = -1f
        val queuedMs: Long get() = (written - headBytes.toLong()) / BYTES_PER_MS

        fun run() {
            if (written == 0L) return
            val queued = written - headBytes
            val step = if (queued >= needsBytes) BYTES_PER_MS.toDouble() else BYTES_PER_MS * 0.6
            headBytes = minOf(written.toDouble(), headBytes + step)
        }

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val room = bufferSizeBytes - (written - headBytes.toLong())
            val count = minOf(size.toLong(), room).toInt().coerceAtLeast(0)
            if (count == 0) return 0
            if (offset == 0 && size == filler.size && data.contentEquals(filler)) {
                fillerWrites++
            } else {
                contentBytes += count
            }
            written += count
            return count
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = headBytes.toLong() / frameSizeBytes
        override fun setVolume(volume: Float) {
            lastVolume = volume
        }
        override fun underrunCount(): Int = 0

        private companion object {
            const val BYTES_PER_MS = 192L * 16L
        }
    }

    /** A one-second track that plays at the real rate when run, with real pause and flush. */
    private class PausableTrack : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 192_000 * 16
        private val filler = Iec61937Packer.packTrueHdInPlace(TrueHdMatPacker.paddingOnlyFrame())
        private var written = 0L
        private var head = 0L
        var pauses = 0
        var plays = 0
        var flushes = 0
        var fillerWrites = 0

        fun run() {
            head = minOf(written / frameSizeBytes, head + FRAMES_PER_MS)
        }

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val room = bufferSizeBytes - (written - head * frameSizeBytes)
            val count = minOf(size.toLong(), room).toInt().coerceAtLeast(0)
            if (count > 0 && offset == 0 && size == filler.size && data.contentEquals(filler)) fillerWrites++
            written += count
            return count
        }

        override fun play() {
            plays++
        }
        override fun pause() {
            pauses++
        }
        override fun flush() {
            flushes++
            written = 0L
            head = 0L
        }
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = head
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0

        private companion object {
            const val FRAMES_PER_MS = 192L
        }
    }

    /**
     * A one-second track whose reported head does not restart on a flush: it stays at the old value until the new
     * stream passes it, or with [countsOn] keeps counting from it.
     */
    private class OldHeadTrack(private val countsOn: Boolean) : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 192_000 * 16
        private var written = 0L
        private var played = 0.0
        var oldHead = 0L
        var rate = 1.0

        fun run() {
            played = minOf((written / frameSizeBytes).toDouble(), played + 192.0 * rate)
        }

        fun reportedHead(): Long = when {
            countsOn -> oldHead + played.toLong()
            else -> maxOf(oldHead, played.toLong())
        }

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val room = bufferSizeBytes - (written - played.toLong() * frameSizeBytes)
            val count = minOf(size.toLong(), room).toInt().coerceAtLeast(0)
            written += count
            return count
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() {
            oldHead = reportedHead()
            written = 0L
            played = 0.0
        }
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = reportedHead()
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0
    }

    /** Takes [acceptMs] of sound and then refuses every write; the head is moved by the test. */
    private class StuckTrack(acceptMs: Int) : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 192_000 * 16
        private val limit = acceptMs.toLong() * 192L * 16L
        var written = 0L
        var head = 0L

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val count = minOf(size.toLong(), limit - written).toInt().coerceAtLeast(0)
            written += count
            return count
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = head
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0
    }

    private class RecordingSink : AudioSink {
        var bytes = 0
        override fun setListener(listener: AudioSink.Listener) = Unit
        override fun supportsFormat(format: Format): Boolean = true
        override fun getFormatSupport(format: Format): Int = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
            AudioOffloadSupport.DEFAULT_UNSUPPORTED
        override fun getCurrentPositionUs(sourceEnded: Boolean): Long = 0L
        override fun getAudioTrackBufferSizeUs(): Long = C.TIME_UNSET
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) = Unit
        override fun play() = Unit
        override fun handleDiscontinuity() = Unit
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            bytes += buffer.remaining()
            buffer.position(buffer.limit())
            return true
        }
        override fun playToEndOfStream() = Unit
        override fun isEnded(): Boolean = true
        override fun hasPendingData(): Boolean = false
        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) = Unit
        override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
        override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) = Unit
        override fun getSkipSilenceEnabled(): Boolean = false
        override fun setAudioAttributes(audioAttributes: androidx.media3.common.AudioAttributes) = Unit
        override fun getAudioAttributes(): androidx.media3.common.AudioAttributes? = null
        override fun setAudioSessionId(audioSessionId: Int) = Unit
        override fun setAuxEffectInfo(auxEffectInfo: androidx.media3.common.AuxEffectInfo) = Unit
        override fun enableTunnelingV21() = Unit
        override fun disableTunneling() = Unit
        override fun setVolume(volume: Float) = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun reset() = Unit
        override fun release() = Unit
    }

    private companion object {
        const val AU_US = 833L
    }
}
