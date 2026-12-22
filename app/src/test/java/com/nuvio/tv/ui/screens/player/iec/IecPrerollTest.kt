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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer

class IecPrerollTest {

    private val clock = longArrayOf(0L)

    @Before
    fun setUp() {
        LiveDirectAudioPlayback.resetForTest()
    }

    @After
    fun tearDown() {
        LiveDirectAudioPlayback.resetForTest()
    }

    @Test
    fun property_offNumberOrDefault() {
        assertEquals(IEC_PREROLL_DEFAULT_MS, iecPrerollMs(null))
        assertEquals(IEC_PREROLL_DEFAULT_MS, iecPrerollMs(""))
        assertEquals(0, iecPrerollMs("off"))
        assertEquals(0, iecPrerollMs("0"))
        assertEquals(500, iecPrerollMs(" 500 "))
        assertEquals(IEC_PREROLL_MAX_MS, iecPrerollMs("9999"))
        assertEquals(IEC_PREROLL_DEFAULT_MS, iecPrerollMs("soon"))
    }

    @Test
    fun beforeTheFirstPlay_pauseBurstsGoOutAndTheFilmWaitsForThePreroll() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(eac3(), 0, null)
        assertTrue(sink.handleBuffer(frame(0), 0L, 1))
        assertEquals(1, track.plays)
        assertTrue(events.any { it.startsWith("iec_preroll_start mode=DOLBY ms=1000") })
        sink.keepAliveTick()
        assertTrue(track.writes.isNotEmpty())
        assertTrue("only pause bursts before the film", track.writes.all { it.filler })
        assertFalse("the film's sound waits", sink.handleBuffer(frame(1), FRAME_US, 1))

        clock[0] = 300_000_000L
        sink.play()
        assertFalse(sink.handleBuffer(frame(1), FRAME_US, 1))
        assertEquals(0, track.contentBytes)
        assertEquals(AudioSink.CURRENT_POSITION_NOT_SET, sink.getCurrentPositionUs(false))

        clock[0] = 1_000_000_000L
        assertTrue(sink.handleBuffer(frame(1), FRAME_US, 1))
        assertTrue(events.any { it == "iec_preroll_done heldMs=1000" })
        assertEquals(Iec61937Packer.EAC3_BURST_BYTES, track.contentBytes)
    }

    @Test
    fun aLongerBuffering_startsAtOnce() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(eac3(), 0, null)
        assertTrue(sink.handleBuffer(frame(0), 0L, 1))
        clock[0] = 1_500_000_000L
        sink.play()
        assertTrue(sink.handleBuffer(frame(1), FRAME_US, 1))
        assertEquals(Iec61937Packer.EAC3_BURST_BYTES, track.contentBytes)
        assertTrue(events.none { it.startsWith("iec_preroll_done") })
    }

    @Test
    fun clock_startsWithTheFilmNotThePreroll() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(eac3(), 0, null)
        assertTrue(sink.handleBuffer(frame(0), 0L, 1))
        repeat(10) { sink.keepAliveTick() }
        clock[0] = 1_000_000_000L
        sink.play()
        for (i in 1 until 6) assertTrue(sink.handleBuffer(frame(i), i * FRAME_US, 1))
        track.playOut()
        assertEquals(5 * FRAME_US, sink.getCurrentPositionUs(false))
    }

    @Test
    fun clockSource_isLoggedOncePerPlayStretch() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(eac3(), 0, null)
        assertTrue(sink.handleBuffer(frame(0), 0L, 1))
        clock[0] = 1_000_000_000L
        sink.play()
        for (i in 1 until 4) assertTrue(sink.handleBuffer(frame(i), i * FRAME_US, 1))
        track.playOut()
        repeat(3) { sink.getCurrentPositionUs(false) }
        val first = events.filter { it.startsWith("iec_clock") }
        assertEquals(1, first.size)
        assertTrue(first.single() != "iec_clock source=none")

        sink.pause()
        sink.getCurrentPositionUs(false)
        sink.play()
        sink.getCurrentPositionUs(false)
        assertEquals(2, events.count { it.startsWith("iec_clock") })
    }

    @Test
    fun resumeAndSeek_doNotWaitAgain() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(eac3(), 0, null)
        assertTrue(sink.handleBuffer(frame(0), 0L, 1))
        clock[0] = 1_000_000_000L
        sink.play()
        for (i in 1 until 4) assertTrue(sink.handleBuffer(frame(i), i * FRAME_US, 1))
        track.playOut()
        sink.pause()
        sink.flush()
        clock[0] += 10_000_000L
        sink.play()
        assertTrue(sink.handleBuffer(frame(10), 10 * FRAME_US, 1))
        val before = track.contentBytes
        assertTrue(sink.handleBuffer(frame(11), 11 * FRAME_US, 1))
        assertTrue(track.contentBytes > before)
        assertEquals(1, events.count { it.startsWith("iec_preroll_start") })
    }

    @Test
    fun anAudioTrackChange_prerollsTheNewTrackBeforeItsSound() {
        val first = HeadTrack()
        val second = HeadTrack()
        var current = first
        val events = mutableListOf<String>()
        val sink = sink(first, events, open = { current })
        sink.configure(eac3(), 0, null)
        assertTrue(sink.handleBuffer(frame(0), 0L, 1))
        clock[0] = 1_000_000_000L
        sink.play()
        for (i in 1 until 4) assertTrue(sink.handleBuffer(frame(i), i * FRAME_US, 1))

        // Media3's order on a track change: stop, reset, start, then the new format and its first sound.
        sink.pause()
        sink.reset()
        current = second
        sink.play()
        sink.configure(eac3(), 0, null)
        assertTrue(sink.handleBuffer(frame(20), 20 * FRAME_US, 1))
        assertTrue(events.any { it.startsWith("iec_preroll_switch mode=DOLBY") })
        assertEquals(2, events.count { it.startsWith("iec_preroll_start") })
        assertEquals(1, second.plays)
        assertEquals(0, second.contentBytes)
        assertFalse(sink.handleBuffer(frame(21), 21 * FRAME_US, 1))

        clock[0] += 1_000_000_000L
        assertTrue(sink.handleBuffer(frame(21), 21 * FRAME_US, 1))
        assertTrue(events.any { it.startsWith("iec_preroll_done") })
        assertTrue(second.contentBytes > 0)
    }

    @Test
    fun switchedOff_keepsTheOldStart() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events, prerollMs = 0)
        sink.configure(ac3(), 0, null)
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(DolbyIecTest.ac3Frame(kbpsIndex = 14, bsmod = 0)), 0L, 1))
        assertEquals(0, track.plays)
        assertEquals(Iec61937Packer.AC3_BURST_BYTES, track.contentBytes)
        assertTrue(events.none { it.startsWith("iec_preroll") })
    }

    @Test
    fun withoutTheKeepAlive_keepsTheOldStart() {
        val track = HeadTrack()
        val sink = sink(track, keepAlive = false)
        sink.configure(eac3(), 0, null)
        assertTrue(sink.handleBuffer(frame(0), 0L, 1))
        assertEquals(0, track.plays)
        sink.play()
        assertEquals(1, track.plays)
    }

    @Test
    fun trueHd_prerollsToo() {
        val track = HeadTrack(sampleRate = 192_000, channels = 8)
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_TRUEHD).setChannelCount(8).setSampleRate(48_000).build(),
            0,
            null
        )
        val au = TrueHdMatPackerTest.trueHdAu(frameTime = 0, major = true)
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(au), 0L, 1))
        assertTrue(events.any { it.startsWith("iec_preroll_start mode=TRUEHD") })
        assertEquals(1, track.plays)
    }

    private fun sink(
        track: HeadTrack,
        events: MutableList<String> = mutableListOf(),
        prerollMs: Int = 1_000,
        keepAlive: Boolean = true,
        open: () -> HeadTrack = { track }
    ): IecPassthroughAudioSink = IecPassthroughAudioSink(
        sink = RecordingSink(),
        trackFactory = object : IecAudioTrackFactory {
            override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int) = open()
            override fun iec61937Ready(): Boolean = true
        },
        nanoTime = { clock[0] },
        onDiagnosticEvent = { events.add(it) },
        keepAliveEnabled = keepAlive,
        keepAliveThreadEnabled = false,
        dolbyIecEnabled = true,
        prerollMs = prerollMs
    )

    private fun frame(i: Int): ByteBuffer =
        ByteBuffer.wrap(DolbyIecTest.eac3Frame(blocksCode = 3, size = 1792, fill = i))

    private fun eac3(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_E_AC3_JOC)
        .setChannelCount(6)
        .setSampleRate(48_000)
        .build()

    private fun ac3(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_AC3)
        .setChannelCount(6)
        .setSampleRate(48_000)
        .build()

    private class Write(val filler: Boolean)

    /** A track whose head only moves when the test says so; a write equal to a pause frame counts as filler. */
    private class HeadTrack(override val sampleRate: Int = 192_000, channels: Int = 2) : IecAudioTrack {
        override val frameSizeBytes: Int = channels * 2
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = sampleRate * frameSizeBytes
        private val fillers = setOf(DolbyIecTest.eac3Pause().toList(), DolbyIecTest.ac3Pause().toList())
        var written: Int = 0
        var contentBytes: Int = 0
        var playHead: Int = 0
        var plays = 0
        val writes = mutableListOf<Write>()

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val filler = offset == 0 && size == data.size && data.toList() in fillers
            writes.add(Write(filler))
            if (!filler) contentBytes += size
            written += size
            return size
        }

        fun playOut() {
            playHead = written
        }

        override fun play() {
            plays++
        }
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = (playHead / frameSizeBytes).toLong()
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0
    }

    private class RecordingSink : AudioSink {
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
            buffer.position(buffer.limit())
            return true
        }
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
        const val FRAME_US = 32_000L
    }
}
