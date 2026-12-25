package com.nuvio.tv.ui.screens.player.iec

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.nuvio.tv.ui.screens.player.PassthroughWaterLevelPacer
import com.nuvio.tv.ui.screens.player.PlaybackSpeedAwareAudioSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.abs

/** Sound missing from the stream on Arc's own IEC track, played against an output that runs in real time. */
class StreamGapTest {

    private var nowMs = 0L

    @Before
    fun setUp() {
        LiveDirectAudioPlayback.resetForTest()
    }

    @After
    fun tearDown() {
        LiveDirectAudioPlayback.resetForTest()
    }

    @Test
    fun withoutANewTimeline_theFilmStandsStillAndTheSoundRunsAheadByTheGap() {
        for (kind in listOf(Kind.EAC3, Kind.AC3, Kind.DTS_HD)) {
            val film = Film(kind, restarts = false)
            film.playFor(3_000)
            film.gapUs = 5_000_000L
            film.playFor(12_000)
            assertTrue("$kind silent for ${film.silentMs} ms", film.silentMs in 3_500..4_500)
            assertTrue("$kind sound ahead by ${film.soundAheadMs()} ms", abs(film.soundAheadMs() - 5_000L) <= TOLERANCE_MS)
        }
    }

    @Test
    fun aGap_isPlayedPastAtOnceAndStaysInTime() {
        for (kind in Kind.entries) for (gapMs in listOf(250L, 864L, 5_000L, 9_312L)) {
            val film = Film(kind)
            film.playFor(3_000)
            film.gapUs = gapMs * 1_000L
            film.playFor(6_000)
            val label = "$kind gap $gapMs"
            assertEquals(label, 1, film.jumps())
            assertTrue("$label silent for ${film.silentMs} ms", film.silentMs <= 60)
            assertTrue("$label ahead by ${film.soundAheadMs()} ms", abs(film.soundAheadMs()) <= TOLERANCE_MS)
            assertTrue("$label off for ${film.offMs} ms", film.offMs <= 400)
        }
    }

    @Test
    fun aGap_leavesTheOutputRunning() {
        for (kind in Kind.entries) {
            val film = Film(kind)
            film.playFor(3_000)
            film.gapUs = 5_000_000L
            film.playFor(6_000)
            val output = film.output
            assertEquals("$kind ran dry", 0, output.dryMs)
            assertEquals("$kind paused, flushed or closed", 0, output.stops)
            assertEquals("$kind broken bursts", 0, output.broken)
        }
    }

    @Test
    fun severalGaps_doNotAddUp() {
        val film = Film(Kind.EAC3)
        repeat(4) {
            film.playFor(2_000)
            film.gapUs += 1_600_000L
        }
        film.playFor(4_000)
        assertEquals(4, film.jumps())
        assertTrue("ahead by ${film.soundAheadMs()} ms", abs(film.soundAheadMs()) <= TOLERANCE_MS)
    }

    @Test
    fun aPauseAroundTheGap_staysInTime() {
        for (kind in listOf(Kind.EAC3, Kind.TRUEHD)) for (pauseAfterMs in 0..1_500 step 100) {
            val film = Film(kind)
            film.playFor(3_000)
            film.gapUs = 5_000_000L
            film.playFor(pauseAfterMs)
            film.pauseFor(2_000)
            film.playFor(5_000)
            val label = "$kind paused $pauseAfterMs ms after"
            assertEquals(label, 1, film.jumps())
            assertTrue("$label ahead by ${film.soundAheadMs()} ms", abs(film.soundAheadMs()) <= TOLERANCE_MS)
        }
    }

    @Test
    fun wholeMillisecondTimes_neverStartANewTimeline() {
        for (kind in Kind.entries) {
            val film = Film(kind, wholeMs = true)
            film.playFor(10_000)
            assertEquals("$kind", 0, film.jumps())
            assertTrue("$kind ahead by ${film.soundAheadMs()} ms", abs(film.soundAheadMs()) <= TOLERANCE_MS)
        }
    }

    @Test
    fun skipPauseSpeedAndTrackChange_neverStartANewTimeline() {
        for (kind in Kind.entries) {
            val film = Film(kind)
            film.playFor(2_000)
            film.pauseFor(4_000)
            film.playFor(2_000)
            film.sink.flush()
            film.gapUs += 60_000_000L
            film.playFor(2_000)
            assertTrue("$kind ahead by ${film.soundAheadMs()} ms", abs(film.soundAheadMs()) <= TOLERANCE_MS)
            film.sink.setPlaybackParameters(PlaybackParameters(1.5f))
            film.playFor(1_000)
            film.sink.setPlaybackParameters(PlaybackParameters(1f))
            film.gapUs += 3_000_000L
            film.sink.configure(kind.format, 0, null)
            film.playFor(2_000)
            assertEquals("$kind", 0, film.jumps())
        }
    }

    @Test
    fun unevenStepsLongPiecesAndTimeGoingBack_areNoJump() {
        val ms = 1_000L
        val streams = mapOf(
            "TrueHD chunks" to List(60) { if (it % 3 == 0) 40 * ms else if (it % 3 == 1) 1 * ms else 13_333L },
            "TrueHD after lost chunks" to List(60) { if (it == 30) 180 * ms else 13_333L },
            "long pieces" to List(20) { 600 * ms },
            "pieces of different lengths" to List(20) { if (it % 2 == 0) 256 * ms else 768 * ms },
            "small step back" to List(60) { if (it == 30) -40 * ms else 32 * ms },
            "large step back" to List(60) { if (it == 30) -5_000 * ms else 32 * ms },
            "the same time again" to List(60) { if (it % 4 == 0) 128 * ms else 0L }
        )
        for ((name, steps) in streams) {
            val pacer = pacer()
            var ptsUs = 10_000_000L
            for (step in steps) {
                assertTrue("$name at $ptsUs", !pacer.jumpsAt(ptsUs))
                pacer.onBufferAccepted(ptsUs)
                ptsUs += step
            }
        }
    }

    @Test
    fun oneWrongTimeAhead_isTakenBack() {
        val film = Film(Kind.EAC3)
        film.playFor(3_000)
        film.gapUs = 5_000_000L
        val wrong = film.nextUnit
        while (film.nextUnit == wrong) film.playFor(10)
        film.gapUs = 0L
        film.playFor(6_000)
        assertTrue("ahead by ${film.soundAheadMs()} ms", abs(film.soundAheadMs()) <= TOLERANCE_MS)
    }

    private fun pacer(): PassthroughWaterLevelPacer = PassthroughWaterLevelPacer().apply {
        onFormat(Kind.TRUEHD.format)
        setIecPacked(true)
        onPlay(0L)
    }

    private enum class Kind(mimeType: String, channels: Int, val units: Long, val perUs: Long) {
        EAC3(MimeTypes.AUDIO_E_AC3_JOC, 6, 1L, 32_000L),
        AC3(MimeTypes.AUDIO_AC3, 6, 1L, 32_000L),
        TRUEHD(MimeTypes.AUDIO_TRUEHD, 8, 6L, 5_000L),
        DTS_HD(MimeTypes.AUDIO_DTS_HD, 8, 3L, 32_000L),
        DTS(MimeTypes.AUDIO_DTS, 6, 3L, 32_000L);

        val format: Format = Format.Builder()
            .setSampleMimeType(mimeType)
            .setChannelCount(channels)
            .setSampleRate(48_000)
            .build()

        fun timeUs(unit: Int): Long = unit * perUs / units

        /** One unit of sound that carries its own number, so the output can tell what it is playing. */
        fun unit(number: Int): ByteArray = when (this) {
            EAC3 -> tagged(DolbyIecTest.eac3Frame(blocksCode = 3, size = 1792), 100, number)
            AC3 -> tagged(DolbyIecTest.ac3Frame(kbpsIndex = 14, bsmod = 0), 100, number)
            TRUEHD -> tagged(
                TrueHdMatPackerTest.trueHdAu(frameTime = (number * 40) and 0xFFFF, major = number % 24 == 0),
                10,
                number
            )
            DTS_HD, DTS -> DtsSilence.frameFor(DtsSilence.CoreHeader(sampleCount = 512, amode = 9, sampleRate = 48_000, lfe = true))!!.let { core ->
                tagged(core.copyOf(), (core.size - TAG_BYTES) and 1.inv(), number)
            }
        }

        private fun tagged(data: ByteArray, at: Int, number: Int): ByteArray {
            data.fill(TAG, at, at + TAG_RUN)
            for (digit in 0 until TAG_DIGITS) {
                val value = ((number shr (4 * digit)) and 0xF).toByte()
                data[at + TAG_RUN + 2 * digit] = value
                data[at + TAG_RUN + 2 * digit + 1] = value
            }
            return data
        }
    }

    private inner class Film(
        private val kind: Kind,
        restarts: Boolean = true,
        private val wholeMs: Boolean = false
    ) {
        private val events = mutableListOf<String>()
        private val times = HashMap<Int, Long>()
        lateinit var output: Output
            private set
        private val iecSink = IecPassthroughAudioSink(
            sink = PassingSink(),
            trackFactory = object : IecAudioTrackFactory {
                override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int): IecAudioTrack =
                    Output(sampleRate, channelCount * 2, bufferSizeBytes).also { if (bufferSizeBytes > 0) output = it }
                override fun iec61937Ready(): Boolean = true
            },
            nanoTime = { nowMs * 1_000_000L },
            onDiagnosticEvent = { events.add(it) },
            keepAliveThreadEnabled = false,
            trueHdResumeBlankEnabled = true,
            trueHdSilenceEnabled = true,
            dolbyIecEnabled = true
        )
        val sink: AudioSink = if (restarts) {
            PlaybackSpeedAwareAudioSink(sink = iecSink, onDiagnosticEvent = { events.add(it) }, nowMs = { nowMs })
        } else {
            PacedOnly(iecSink)
        }

        /** How far the next units' times lie past the ones before; changing it leaves a gap in the stream. */
        var gapUs = 0L
        var nextUnit = 0
            private set
        var silentMs = 0
            private set
        var offMs = 0
            private set
        private var positionUs = 0L
        private var heard = false

        init {
            sink.configure(kind.format, 0, null)
            assertTrue("$kind on the own track", iecSink.isIecActive)
            sink.play()
        }

        fun jumps(): Int = events.count { it.startsWith("iec_time_jump ") }

        fun playFor(ms: Int) = repeat(ms / STEP_MS) {
            step()
            val audible = audibleUs()
            if (audible != null) heard = true
            if (heard && audible == null) silentMs += STEP_MS
            if (audible != null && abs(audible - positionUs) > TOLERANCE_MS * 1_000L) offMs += STEP_MS
        }

        fun pauseFor(ms: Int) {
            sink.pause()
            repeat(ms / STEP_MS) { step() }
            sink.play()
        }

        fun soundAheadMs(): Long {
            var tries = 0
            while (audibleUs() == null && tries++ < 100) step()
            return (audibleUs()!! - positionUs) / 1_000L
        }

        private fun step() {
            while (true) {
                var timeUs = kind.timeUs(nextUnit) + gapUs
                if (wholeMs) timeUs = timeUs / 1_000L * 1_000L
                if (!sink.handleBuffer(ByteBuffer.wrap(kind.unit(nextUnit)), timeUs, 1)) break
                times[nextUnit] = timeUs
                nextUnit++
            }
            nowMs += STEP_MS
            output.advance(STEP_MS)
            iecSink.keepAliveTick()
            val reported = sink.getCurrentPositionUs(false)
            if (reported != AudioSink.CURRENT_POSITION_NOT_SET) positionUs = reported
        }

        private fun audibleUs(): Long? = output.playing()?.let { (unit, sinceUs) -> times[unit]?.plus(sinceUs) }
    }

    /** The pacer in front of the own track with nothing that follows a jump. */
    private inner class PacedOnly(
        private val iecSink: IecPassthroughAudioSink
    ) : ForwardingAudioSink(iecSink) {
        private val pacer = PassthroughWaterLevelPacer()

        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            pacer.onFormat(inputFormat, nowMs)
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
            pacer.setIecPacked(iecSink.isIecActive)
        }

        override fun play() {
            pacer.onPlay(nowMs)
            super.play()
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            if (!pacer.shouldAcceptBuffer(presentationTimeUs, nowMs, 1f)) return false
            val handled = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            if (handled) pacer.onBufferAccepted(presentationTimeUs)
            return handled
        }

        override fun getCurrentPositionUs(sourceEnded: Boolean): Long =
            pacer.clampPositionUs(super.getCurrentPositionUs(sourceEnded), nowMs, 1f)
    }

    /** Plays what is queued in real time and knows which unit is at the playback head. */
    private class Output(
        override val sampleRate: Int,
        override val frameSizeBytes: Int,
        override val bufferSizeBytes: Int
    ) : IecAudioTrack {
        private class Burst(val startByte: Long, val unit: Int?)

        override val payload: HbrPayload = HbrPayload.IEC_BURST
        private val bursts = ArrayList<Burst>()
        private var written = 0L
        private var head = 0L
        private var running = false
        var dryMs = 0
            private set
        var stops = 0
            private set
        var broken = 0
            private set

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val taken = minOf(size.toLong(), bufferSizeBytes - (written - head * frameSizeBytes)).toInt()
            if (taken <= 0) return 0
            if (offset == 0) {
                if (!startsBurst(data)) broken++
                bursts.add(Burst(written, tagIn(data)))
            }
            written += taken
            return taken
        }

        fun advance(ms: Int) {
            if (!running) return
            val queued = written / frameSizeBytes - head
            val wanted = ms * sampleRate / 1_000L
            if (queued < wanted && head > 0L) dryMs += ms
            head += minOf(queued, wanted)
        }

        fun playing(): Pair<Int, Long>? {
            val at = head * frameSizeBytes
            val burst = bursts.lastOrNull { it.startByte <= at } ?: return null
            if (at >= written || burst.unit == null) return null
            return burst.unit to (at - burst.startByte) / frameSizeBytes * 1_000_000L / sampleRate
        }

        private fun startsBurst(data: ByteArray): Boolean =
            data[0] == 0x72.toByte() && data[1] == 0xF8.toByte() && data[2] == 0x1F.toByte() && data[3] == 0x4E.toByte()

        private fun tagIn(data: ByteArray): Int? {
            var run = 0
            for (i in data.indices) {
                if (data[i] == TAG) {
                    run++
                    continue
                }
                if (run >= TAG_RUN && i + 2 * TAG_DIGITS <= data.size) {
                    return (0 until TAG_DIGITS).sumOf { data[i + 2 * it].toInt() shl (4 * it) }
                }
                run = 0
            }
            return null
        }

        override fun play() {
            running = true
        }

        override fun pause() {
            stops++
            running = false
        }

        override fun flush() {
            stops++
        }

        override fun release() {
            stops++
        }

        override fun playbackHeadFrames(): Long = head
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0
    }

    private class PassingSink : AudioSink {
        override fun setListener(listener: AudioSink.Listener) = Unit
        override fun supportsFormat(format: Format): Boolean = true
        override fun getFormatSupport(format: Format): Int = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport = AudioOffloadSupport.DEFAULT_UNSUPPORTED
        override fun getCurrentPositionUs(sourceEnded: Boolean): Long = 0L
        override fun getAudioTrackBufferSizeUs(): Long = C.TIME_UNSET
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) = Unit
        override fun play() = Unit
        override fun handleDiscontinuity() = Unit
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean =
            error("the film left the own track")
        override fun playToEndOfStream() = Unit
        override fun isEnded(): Boolean = false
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
        const val STEP_MS = 10
        const val TOLERANCE_MS = 45L
        const val TAG: Byte = 0x5A
        const val TAG_RUN = 20
        const val TAG_DIGITS = 4
        const val TAG_BYTES = TAG_RUN + 2 * TAG_DIGITS
    }
}
