package com.nuvio.tv.ui.screens.player.iec

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TrueHdKeepAliveFillerTest {

    @Before
    fun setUp() {
        LiveDirectAudioPlayback.resetForTest()
    }

    @After
    fun tearDown() {
        LiveDirectAudioPlayback.resetForTest()
    }

    @Test
    fun packer_readsTheLayoutAndAtmosFromTheMajorSync() {
        val packer = TrueHdMatPacker()
        packer.packAccessUnit(silenceUnit(0, atmos = false))
        assertEquals(3, packer.numSubstreams())
        assertFalse(packer.isAtmos())
        assertEquals(1, packer.majorSyncs)

        packer.reset()
        assertEquals(0, packer.numSubstreams())
        packer.packAccessUnit(silenceUnit(0, atmos = true))
        assertTrue(packer.isAtmos())
    }

    @Test
    fun filler_choosesWhatTheReceiverCanFollow() {
        assertEquals(TrueHdKeepAliveFiller.Kind.SILENCE, kindFor(ratebits = 0, substreams = 3))
        assertEquals(TrueHdKeepAliveFiller.Kind.SILENCE, kindFor(ratebits = 1, substreams = 2))
        assertEquals(
            "Atmos on IEC bursts holds on 7.1 silence, which receivers keep decoding",
            TrueHdKeepAliveFiller.Kind.SILENCE,
            kindFor(ratebits = 0, substreams = 4, atmos = true)
        )
        assertEquals(
            TrueHdKeepAliveFiller.Kind.PAUSE,
            kindFor(ratebits = 0, substreams = 4, atmos = true, atmosPauseBursts = true)
        )
        assertEquals(
            "Atmos on Dolby MAT keeps the empty frames instead of dropping to 7.1",
            TrueHdKeepAliveFiller.Kind.EMPTY,
            kindFor(ratebits = 0, substreams = 4, atmos = true, iecBursts = false)
        )
        assertEquals(TrueHdKeepAliveFiller.Kind.EMPTY, kindFor(ratebits = 9, substreams = 3))
        assertEquals(TrueHdKeepAliveFiller.Kind.SILENCE, kindFor(ratebits = 8, substreams = 3, carrier = 176_400))
        assertEquals(TrueHdKeepAliveFiller.Kind.EMPTY, kindFor(ratebits = 0, substreams = 0))
    }

    @Test
    fun silence_startsWithTheGuardAndAMajorSync_andMovesOnFrameByFrame() {
        val filler = TrueHdKeepAliveFiller(iecBursts = false, carrierSampleRate = 192_000, carrierFrameBytes = 16)
        filler.match(ratebits = 0, substreams = 3, atmos = false)
        val first = filler.nextFrame().copyOf()
        assertTrue(TrueHdMatPacker.isMajorSync(first, TrueHdSilenceFeeder.FIRST_MAJOR_SYNC_OFFSET))
        val second = filler.nextFrame().copyOf()
        assertFalse(first.contentEquals(second))

        filler.startHold()
        val afterHold = filler.nextFrame()
        assertTrue(TrueHdMatPacker.isMajorSync(afterHold, TrueHdSilenceFeeder.FIRST_MAJOR_SYNC_OFFSET))
    }

    @Test
    fun silence_onIecBurstsCarriesTheTrueHdBurstHeader() {
        val filler = TrueHdKeepAliveFiller(iecBursts = true, carrierSampleRate = 192_000, carrierFrameBytes = 16)
        filler.match(ratebits = 0, substreams = 3, atmos = false)
        val frame = filler.nextFrame()
        val header = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Iec61937Packer.TYPE_TRUEHD, header.getShort(4).toInt())
        assertFalse(frame.contentEquals(Iec61937Packer.packTrueHdInPlace(TrueHdMatPacker.paddingOnlyFrame())))
    }

    @Test
    fun atmosPauseFrame_isPauseBurstsEveryFourCarrierFrames_eachForItsOwnGap() {
        val frame = Iec61937Packer.packTrueHdPauseFrame(carrierFrameBytes = 16, carrierSampleRate = 192_000, encodedSampleRate = 48_000)
        assertEquals(Iec61937Packer.TRUEHD_IEC_SIZE, frame.size)
        val words = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)
        for (base in 0 until frame.size step 64) {
            assertEquals(Iec61937Packer.PREAMBLE1, words.getShort(base))
            assertEquals(Iec61937Packer.PREAMBLE2, words.getShort(base + 2))
            assertEquals(Iec61937Packer.TYPE_PAUSE, words.getShort(base + 4).toInt())
            assertEquals(1, words.getShort(base + Iec61937Packer.DATA_OFFSET).toInt())
        }
    }

    @Test
    fun leadIn_startsWithItsOwnGuardAndMajorSync_andLeavesTheHoldsSilenceAlone() {
        val withLeadIn = TrueHdKeepAliveFiller(iecBursts = false, carrierSampleRate = 192_000, carrierFrameBytes = 16)
        val plain = TrueHdKeepAliveFiller(iecBursts = false, carrierSampleRate = 192_000, carrierFrameBytes = 16)
        withLeadIn.match(ratebits = 0, substreams = 3, atmos = false)
        plain.match(ratebits = 0, substreams = 3, atmos = false)
        val writing = withLeadIn.nextFrame()
        val snapshot = writing.copyOf()
        plain.nextFrame()

        val lead = withLeadIn.leadInFrames(3)
        assertEquals(3, lead.size)
        assertTrue(TrueHdMatPacker.isMajorSync(lead[0], TrueHdSilenceFeeder.FIRST_MAJOR_SYNC_OFFSET))
        assertArrayEquals("the frame being written is untouched", snapshot, writing)
        assertArrayEquals("the hold's silence carries on as if no lead-in was taken", plain.nextFrame(), withLeadIn.nextFrame())
    }

    @Test
    fun leadIn_withoutSilenceIsCopiesOfTheStaticFrame() {
        val filler = TrueHdKeepAliveFiller(iecBursts = true, carrierSampleRate = 192_000, carrierFrameBytes = 16)
        filler.match(ratebits = 0, substreams = 0, atmos = false)
        val lead = filler.leadInFrames(2)
        assertTrue(lead.all { it.contentEquals(EMPTY_IEC) })
        assertFalse(lead[0] === lead[1])
    }

    @Test
    fun sink_pausedTrueHdWritesSilence_andTheEmptyFramesWhenSwitchedOff() {
        val on = RecordingTrack()
        val onEvents = mutableListOf<String>()
        holdAfterContent(sink(on, onEvents, silence = true), on)
        val onFiller = on.writes.drop(on.contentWrites)
        assertTrue(onFiller.isNotEmpty())
        assertTrue(onFiller.none { it.contentEquals(EMPTY_IEC) })
        assertTrue(onFiller.all { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).getShort(4).toInt() == Iec61937Packer.TYPE_TRUEHD })
        assertTrue(onEvents.any { it.startsWith("iec_truehd_filler kind=silence") })

        val off = RecordingTrack()
        holdAfterContent(sink(off, silence = false), off)
        val offFiller = off.writes.drop(off.contentWrites)
        assertTrue(offFiller.isNotEmpty())
        assertTrue(offFiller.all { it.contentEquals(EMPTY_IEC) })
    }

    @Test
    fun sink_atmosContentHoldsOnTrueHdSilence_orPauseBurstsWhenSwitchedBack() {
        assertEquals(Iec61937Packer.TYPE_TRUEHD, atmosHoldBurstType(atmosPauseBursts = false, "iec_truehd_filler kind=silence"))
        assertEquals(Iec61937Packer.TYPE_PAUSE, atmosHoldBurstType(atmosPauseBursts = true, "iec_truehd_filler kind=atmos_pause"))
    }

    private fun atmosHoldBurstType(atmosPauseBursts: Boolean, expectedLabel: String): Int {
        val track = RecordingTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events, silence = true, atmosPauseBursts = atmosPauseBursts)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        var pts = 0L
        for (au in 0 until 48) {
            assertTrue(sink.handleBuffer(ByteBuffer.wrap(silenceUnit(au, atmos = true)), pts, 1))
            pts += AU_US
        }
        track.contentWrites = track.writes.size
        sink.pause()
        track.playOut()
        sink.keepAliveTick()
        val filler = track.writes.drop(track.contentWrites)
        assertTrue(filler.isNotEmpty())
        assertTrue(events.any { it.startsWith(expectedLabel) })
        val types = filler.map { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).getShort(4).toInt() }.toSet()
        assertEquals(1, types.size)
        return types.single()
    }

    @Test
    fun sink_beforeTheFirstMajorSync_holdsOnTheEmptyFrames() {
        val track = RecordingTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events, silence = true)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        sink.pause()
        sink.keepAliveTick()
        assertTrue(track.writes.isNotEmpty())
        assertTrue("an Atmos film on MAT must not start on 7.1 silence", track.writes.all { it.contentEquals(EMPTY_IEC) })
        assertTrue(events.any { it.startsWith("iec_truehd_filler kind=empty_mat") })
    }

    @Test
    fun sink_aGapWhileThePlayingFilmRuns_getsTheEmptyFrameAndBlanksNothing() {
        val track = RecordingTrack()
        val sink = sink(track, silence = true)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feedReal(sink, 0 until 48)
        val contentEnd = track.writes.size
        track.playOut()
        sink.keepAliveTick()
        val gap = track.writes.drop(contentEnd)
        assertTrue(gap.isNotEmpty())
        assertTrue(gap.all { it.contentEquals(EMPTY_IEC) })

        val gapEnd = track.writes.size
        feedReal(sink, 48 until 120)
        val next = track.writes.drop(gapEnd).first()
        val dataStart = TrueHdMatPacker.BURST_HEADER_SIZE + TrueHdMatPacker.MAT_START_CODE.size
        assertTrue("the film's next frame goes out whole", next.copyOfRange(dataStart, dataStart + 25_000).any { it != 0.toByte() })
    }

    @Test
    fun sink_resumeAfterSilence_replaysFramesWithoutAMajorSyncAsTheHoldsSilence() {
        val track = RecordingTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events, silence = true)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        var pts = 0L
        for (au in 0 until 96) {
            val index = if (au >= 24 && au % 16 == 0) au + 1 else au
            assertTrue(sink.handleBuffer(ByteBuffer.wrap(silenceUnit(index, atmos = false)), pts, 1))
            pts += AU_US
        }
        val queuedAtPause = track.writes.takeLast(2).map { it.copyOf() }
        assertTrue(queuedAtPause.all { it.size == TrueHdMatPacker.MAT_BUFFER_SIZE })
        track.playOutAllBut(2 * TrueHdMatPacker.MAT_BUFFER_SIZE)
        sink.pause()
        assertTrue(events.any { it.startsWith("iec_keepalive_replay frames=2") })
        track.playOut()
        sink.keepAliveTick()
        assertTrue(events.any { it.startsWith("iec_truehd_filler kind=silence") })

        val resumeStart = track.writes.size
        sink.play()
        val resumed = track.writes.drop(resumeStart)
        assertTrue(resumed.size >= 2)
        val dataStart = TrueHdMatPacker.BURST_HEADER_SIZE + TrueHdMatPacker.MAT_START_CODE.size
        for (i in 0 until 2) {
            val blanked = ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE)
            assertFalse(TrueHdMatPacker.blankUntilMajorSync(queuedAtPause[i], blanked, iecSwapped = true))
            assertFalse("frame $i is not padding", resumed[i].contentEquals(blanked))
            assertFalse("frame $i is not the film", resumed[i].contentEquals(queuedAtPause[i]))
            assertEquals(Iec61937Packer.TYPE_TRUEHD, ByteBuffer.wrap(resumed[i]).order(ByteOrder.LITTLE_ENDIAN).getShort(4).toInt())
            assertTrue("frame $i carries silence units", resumed[i].copyOfRange(dataStart, dataStart + 64).any { it != 0.toByte() })
        }
        for (au in 96 until 144) {
            assertTrue(sink.handleBuffer(ByteBuffer.wrap(silenceUnit(au, atmos = false)), pts, 1))
            pts += AU_US
        }
        // The two replayed frames, then the one still being packed at the pause.
        val resumes = events.filter { it.startsWith("iec_truehd_resume ") }
        assertEquals("$resumes", 1, resumes.size)
        assertTrue("$resumes", resumes.single().startsWith("iec_truehd_resume framesToSync=3 fill=silence "))
    }

    @Test
    fun sink_aSeekWhilePlaying_holdsOnSilence() {
        val track = RecordingTrack()
        val sink = sink(track, silence = true)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feedReal(sink, 0 until 48)
        val contentEnd = track.writes.size
        sink.flush()
        track.playOut()
        sink.keepAliveTick()
        val hold = track.writes.drop(contentEnd)
        assertTrue(hold.isNotEmpty())
        assertTrue(hold.none { it.contentEquals(EMPTY_IEC) })
        assertTrue(hold.all { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).getShort(4).toInt() == Iec61937Packer.TYPE_TRUEHD })
    }

    @Test
    fun sink_pausedDtsHdHoldsOnPauseBursts_theSizeOfASilentBurst() {
        val on = RecordingTrack()
        val events = mutableListOf<String>()
        val bursts = dtsHoldWrites(sink(on, events, silence = true), on)
        assertTrue(bursts.isNotEmpty())
        assertTrue(bursts.all { it.size == DTS_SILENT_BURST.size })
        val period = Iec61937Packer.DTS_PAUSE_REP_PERIOD * 16
        for (burst in bursts) {
            val words = ByteBuffer.wrap(burst).order(ByteOrder.LITTLE_ENDIAN)
            for (base in 0..burst.size - period step period) {
                assertEquals("pause bursts fill the whole gap", Iec61937Packer.TYPE_PAUSE, words.getShort(base + 4).toInt())
            }
        }
        assertTrue(events.any { it.startsWith("iec_dts_filler kind=pause") })

        val off = RecordingTrack()
        val silent = dtsHoldWrites(sink(off, silence = false), off)
        assertTrue(silent.isNotEmpty())
        assertTrue(silent.all { it.contentEquals(DTS_SILENT_BURST) })
    }

    @Test
    fun sink_aDtsHdGapWhilePlaying_keepsTheCoreSilence() {
        val track = RecordingTrack()
        val sink = sink(track, silence = true)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink)
        val contentEnd = track.writes.size
        track.playOut()
        sink.keepAliveTick()
        val gap = track.writes.drop(contentEnd)
        assertTrue(gap.isNotEmpty())
        assertTrue(gap.all { it.contentEquals(DTS_SILENT_BURST) })
    }

    @Test
    fun sink_firstStartLeadIn_isTrueHdSilence_madeOnceForTheWholePlay() {
        val track = RecordingTrack()
        val events = mutableListOf<String>()
        val writes = firstStartWrites(sink(track, events, silence = true), track, atmos = false)
        assertTrue(events.any { it.contains("leadInFrames=1") })
        val lead = writes.first()
        assertFalse(lead.contentEquals(EMPTY_IEC))
        assertEquals(Iec61937Packer.TYPE_TRUEHD, ByteBuffer.wrap(lead).order(ByteOrder.LITTLE_ENDIAN).getShort(4).toInt())
        assertEquals("one filler for the lead-in and the keep-alive", 1, events.count { it.startsWith("iec_truehd_filler") })
        assertTrue(events.any { it.startsWith("iec_truehd_filler kind=silence") })
    }

    @Test
    fun sink_firstStartLeadIn_forAtmosOnIecBursts_isTrueHdSilence() {
        val track = RecordingTrack()
        val events = mutableListOf<String>()
        val writes = firstStartWrites(sink(track, events, silence = true), track, atmos = true)
        assertTrue(events.any { it.contains("leadInFrames=1") })
        assertEquals(Iec61937Packer.TYPE_TRUEHD, ByteBuffer.wrap(writes.first()).order(ByteOrder.LITTLE_ENDIAN).getShort(4).toInt())
    }

    // Starts one unit past a major sync, so 15 units (12.5 ms) wait for the next one: a lead-in of one 20 ms frame.
    private fun firstStartWrites(sink: IecPassthroughAudioSink, track: RecordingTrack, atmos: Boolean): List<ByteArray> {
        sink.flush()
        sink.onPositionReset(AU_US)
        sink.configure(trueHdFormat(), 0, null)
        var pts = AU_US
        for (i in 1 until 48) {
            assertTrue("unit $i", sink.handleBuffer(ByteBuffer.wrap(silenceUnit(i, atmos)), pts, 1))
            pts += AU_US
        }
        sink.play()
        return track.writes
    }

    private fun feedDts(sink: IecPassthroughAudioSink) {
        var pts = 0L
        for (i in 0 until 24) {
            val unit = DTS_CORE_SILENCE + ByteArray(64) { (i and 0x7F).toByte() }
            assertTrue("unit $i", sink.handleBuffer(ByteBuffer.wrap(unit), pts, 1))
            pts += DTS_AU_US
        }
    }

    private fun dtsHoldWrites(sink: IecPassthroughAudioSink, track: RecordingTrack): List<ByteArray> {
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink)
        track.contentWrites = track.writes.size
        sink.pause()
        track.playOut()
        sink.keepAliveTick()
        return track.writes.drop(track.contentWrites)
    }

    private fun holdAfterContent(sink: IecPassthroughAudioSink, track: RecordingTrack) {
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feedReal(sink, 0 until 48)
        track.contentWrites = track.writes.size
        sink.pause()
        track.playOut()
        sink.keepAliveTick()
    }

    // Real TrueHD units, a major sync every 16, so the sink learns the film's layout.
    private fun feedReal(sink: IecPassthroughAudioSink, units: IntRange) {
        var pts = units.first * AU_US
        for (i in units) {
            assertTrue("unit $i", sink.handleBuffer(ByteBuffer.wrap(silenceUnit(i, atmos = false)), pts, 1))
            pts += AU_US
        }
    }

    private fun silenceUnit(index: Int, atmos: Boolean): ByteArray {
        val profile = TrueHdSilence.profileFor(sampleRate = 48_000, channelCount = 8)
        val au = TrueHdSilence.patchAccessUnit(profile, index.toLong(), profile.majorTemplate.copyOf(), profile.minorTemplate.copyOf()).copyOf()
        if (atmos && TrueHdMatPacker.isMajorSync(au)) au[21] = (au[21].toInt() or 0x80).toByte()
        return au
    }

    private fun kindFor(
        ratebits: Int,
        substreams: Int,
        atmos: Boolean = false,
        iecBursts: Boolean = true,
        carrier: Int = 192_000,
        atmosPauseBursts: Boolean = false
    ): TrueHdKeepAliveFiller.Kind {
        val filler = TrueHdKeepAliveFiller(
            iecBursts = iecBursts,
            carrierSampleRate = carrier,
            carrierFrameBytes = 16,
            atmosPauseBursts = atmosPauseBursts
        )
        filler.match(ratebits, substreams, atmos)
        return filler.kind
    }

    private fun sink(
        track: RecordingTrack,
        events: MutableList<String> = mutableListOf(),
        silence: Boolean,
        atmosPauseBursts: Boolean = false
    ): IecPassthroughAudioSink = IecPassthroughAudioSink(
        sink = UnusedSink(),
        trackFactory = object : IecAudioTrackFactory {
            override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int) = track
            override fun iec61937Ready(): Boolean = true
        },
        nanoTime = { 0L },
        onDiagnosticEvent = { events.add(it) },
        keepAliveThreadEnabled = false,
        trueHdAtmosPauseBursts = atmosPauseBursts,
        trueHdResumeBlankEnabled = true,
        trueHdSilenceEnabled = silence,
        dtsHdHoldPauseEnabled = silence
    )

    private fun dtsHdFormat(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_DTS_HD)
        .setChannelCount(8)
        .setSampleRate(48_000)
        .build()

    private fun trueHdFormat(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_TRUEHD)
        .setChannelCount(8)
        .setSampleRate(48_000)
        .build()

    private class RecordingTrack : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 4 * 1024 * 1024
        val writes = mutableListOf<ByteArray>()
        var contentWrites = 0
        private var written = 0
        private var playHead = 0

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            writes.add(data.copyOfRange(offset, offset + size))
            written += size
            return size
        }

        fun playOut() {
            playHead = written
        }

        fun playOutAllBut(bytes: Int) {
            playHead = written - bytes
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = (playHead / frameSizeBytes).toLong()
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0
    }

    private class UnusedSink : AudioSink {
        override fun setListener(listener: AudioSink.Listener) = Unit
        override fun supportsFormat(format: Format): Boolean = true
        override fun getFormatSupport(format: Format): Int = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport = AudioOffloadSupport.DEFAULT_UNSUPPORTED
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
        const val AU_US = 833L
        const val DTS_AU_US = 10_667L
        val DTS_CORE_SILENCE: ByteArray =
            DtsSilence.frameFor(DtsSilence.CoreHeader(sampleCount = 512, amode = 9, sampleRate = 48_000, lfe = true))!!
        val DTS_SILENT_BURST: ByteArray =
            Iec61937Packer.packDtsHd(DTS_CORE_SILENCE, Iec61937Packer.dtsHdIecPeriod(8, DtsSilence.SAMPLE_COUNT))
        val EMPTY_IEC: ByteArray = Iec61937Packer.packTrueHdInPlace(TrueHdMatPacker.paddingOnlyFrame())
    }
}
