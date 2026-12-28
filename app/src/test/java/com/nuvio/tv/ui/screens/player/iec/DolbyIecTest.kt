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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DolbyIecTest {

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
    fun ac3_oneFramePerBurst_lengthInBits_bsmodInTheType() {
        val frame = ac3Frame(kbpsIndex = 14, bsmod = 2)
        assertEquals(1536, frame.size)
        val bursts = mutableListOf<ByteArray>()
        assertNull(DolbyIecBursts(eac3 = false).feed(frame, 0, frame.size, ::ByteArray) { b, _ -> bursts.add(b) })
        val burst = bursts.single()
        assertEquals(Iec61937Packer.AC3_BURST_BYTES, burst.size)
        val header = ByteBuffer.wrap(burst).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Iec61937Packer.PREAMBLE1, header.getShort(0))
        assertEquals(Iec61937Packer.PREAMBLE2, header.getShort(2))
        assertEquals(0x0201, header.getShort(4).toInt())
        assertEquals((1536 * 8).toShort(), header.getShort(6))
        assertArrayEquals(byteArrayOf(0x77, 0x0B), burst.copyOfRange(8, 10))
        assertEquals(frame[17], burst[8 + 16])
        assertEquals(frame[16], burst[8 + 17])
        assertTrue(burst.copyOfRange(8 + 1536, burst.size).all { it == 0.toByte() })
    }

    @Test
    fun eac3_sixBlockFrames_goOneBurstEach_whenTheNextFrameStarts() {
        val bursts = DolbyIecBursts(eac3 = true)
        val out = mutableListOf<Pair<ByteArray, Boolean>>()
        val first = eac3Frame(blocksCode = 3, size = 1792)
        assertNull(bursts.feed(first, 0, first.size, ::ByteArray) { b, before -> out.add(b to before) })
        assertTrue(out.isEmpty())
        val second = eac3Frame(blocksCode = 3, size = 1792, fill = 0x22)
        assertNull(bursts.feed(second, 0, second.size, ::ByteArray) { b, before -> out.add(b to before) })
        val (burst, before) = out.single()
        assertTrue("cut before the second buffer went in", before)
        assertEquals(Iec61937Packer.EAC3_BURST_BYTES, burst.size)
        val header = ByteBuffer.wrap(burst).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Iec61937Packer.TYPE_EAC3.toShort(), header.getShort(4))
        assertEquals(1792.toShort(), header.getShort(6))
        assertArrayEquals(byteArrayOf(0x77, 0x0B), burst.copyOfRange(8, 10))
        assertEquals(Iec61937Packer.EAC3_BURST_BYTES, bursts.takeGroup(::ByteArray)!!.size)
        assertNull(bursts.takeGroup(::ByteArray))
    }

    @Test
    fun eac3_aDependentSubstreamJoinsItsFrame_evenFromTheNextBuffer() {
        val bursts = DolbyIecBursts(eac3 = true)
        val out = mutableListOf<ByteArray>()
        val independent = eac3Frame(blocksCode = 3, size = 1000)
        val dependent = eac3Frame(blocksCode = 3, size = 600, dependent = true)
        assertNull(bursts.feed(independent, 0, independent.size, ::ByteArray) { b, _ -> out.add(b) })
        assertNull(bursts.feed(dependent, 0, dependent.size, ::ByteArray) { b, _ -> out.add(b) })
        assertTrue(out.isEmpty())
        val next = eac3Frame(blocksCode = 3, size = 1000)
        assertNull(bursts.feed(next, 0, next.size, ::ByteArray) { b, _ -> out.add(b) })
        assertEquals(1600.toShort(), ByteBuffer.wrap(out.single()).order(ByteOrder.LITTLE_ENDIAN).getShort(6))
    }

    @Test
    fun eac3_threeBlockFrames_goInPairs() {
        val bursts = DolbyIecBursts(eac3 = true)
        val out = mutableListOf<Pair<ByteArray, Boolean>>()
        val data = (0 until 4).fold(ByteArray(0)) { acc, _ -> acc + eac3Frame(blocksCode = 2, size = 400) }
        assertNull(bursts.feed(data, 0, data.size, ::ByteArray) { b, before -> out.add(b to before) })
        val (burst, before) = out.single()
        assertFalse(before)
        assertEquals(800.toShort(), ByteBuffer.wrap(burst).order(ByteOrder.LITTLE_ENDIAN).getShort(6))
        val rest = bursts.takeGroup(::ByteArray)!!
        assertEquals(800.toShort(), ByteBuffer.wrap(rest).order(ByteOrder.LITTLE_ENDIAN).getShort(6))
    }

    @Test
    fun eac3_aDependentFrameWithoutItsIndependentFrame_isLeftOut() {
        val bursts = DolbyIecBursts(eac3 = true)
        val dependent = eac3Frame(blocksCode = 3, size = 600, dependent = true)
        assertNull(bursts.feed(dependent, 0, dependent.size, ::ByteArray) { _, _ -> })
        assertNull(bursts.takeGroup(::ByteArray))
    }

    @Test
    fun frames_onlyCountTheFirstIndependentSubstream() {
        assertEquals(6, DolbyIecBursts.countedBlocks(eac3Frame(blocksCode = 3, size = 100), 0))
        assertEquals(1, DolbyIecBursts.countedBlocks(eac3Frame(blocksCode = 0, size = 100), 0))
        assertEquals(0, DolbyIecBursts.countedBlocks(eac3Frame(blocksCode = 3, size = 100, dependent = true), 0))
        assertEquals(0, DolbyIecBursts.countedBlocks(eac3Frame(blocksCode = 3, size = 100, substream = 1), 0))
        assertEquals(6, DolbyIecBursts.countedBlocks(ac3Frame(kbpsIndex = 0, bsmod = 0), 0))
    }

    @Test
    fun frames_otherRatesAndNoSyncAreRefused() {
        val frame = eac3Frame(blocksCode = 3, size = 1792)
        assertEquals(1792, DolbyIecBursts.syncframeSize(frame, 0, frame.size))
        val at44k1 = frame.copyOf().also { it[4] = (it[4].toInt() or 0x40).toByte() }
        assertEquals(0, DolbyIecBursts.syncframeSize(at44k1, 0, at44k1.size))
        assertEquals(0, DolbyIecBursts.syncframeSize(ByteArray(64) { 0x5A }, 0, 64))
        assertEquals(128, DolbyIecBursts.syncframeSize(ac3Frame(kbpsIndex = 0, bsmod = 0), 0, 128))
        assertNotNull(DolbyIecBursts(eac3 = true).feed(at44k1, 0, at44k1.size, ::ByteArray) { _, _ -> })
        assertNotNull(DolbyIecBursts(eac3 = true).feed(frame, 0, frame.size - 1, ::ByteArray) { _, _ -> })
        assertNotNull(DolbyIecBursts(eac3 = false).feed(frame, 0, frame.size, ::ByteArray) { _, _ -> })
    }

    @Test
    fun gate_needsTheSwitchTheProbeAndAndroidsOwnPassthrough() {
        fun goes(
            mime: String? = MimeTypes.AUDIO_E_AC3_JOC,
            rate: Int = 48_000,
            enabled: Boolean = true,
            ready: Boolean = true,
            failed: Boolean = false,
            android: Boolean = true
        ) = dolbyGoesOnOwnIec(mime, rate, enabled, ready, failed) { android }
        assertTrue(goes())
        assertTrue(goes(mime = MimeTypes.AUDIO_E_AC3))
        assertTrue(goes(mime = MimeTypes.AUDIO_AC3))
        assertFalse(goes(mime = MimeTypes.AUDIO_TRUEHD))
        assertFalse(goes(mime = MimeTypes.AUDIO_AC4))
        assertFalse(goes(rate = 44_100))
        assertFalse(goes(enabled = false))
        assertFalse(goes(ready = false))
        assertFalse(goes(failed = true))
        assertFalse(goes(android = false))
    }

    @Test
    fun killSwitch_offProperty_smallBoxesAndTranscoding() {
        assertTrue(dolbyOwnIecEnabled(null, smallBox = false, transcodesToAc3 = false))
        assertTrue(dolbyOwnIecEnabled("", smallBox = false, transcodesToAc3 = false))
        assertFalse(dolbyOwnIecEnabled("off", smallBox = false, transcodesToAc3 = false))
        assertFalse(dolbyOwnIecEnabled(null, smallBox = true, transcodesToAc3 = false))
        assertFalse(dolbyOwnIecEnabled(null, smallBox = false, transcodesToAc3 = true))
    }

    @Test
    fun eac3Atmos_opensTheOwnTrackInStereoAt192k() {
        val factory = Tracks()
        val inner = RecordingSink()
        val events = mutableListOf<String>()
        val sink = sink(factory, inner, events)
        sink.configure(eac3Joc(), 0, null)
        assertTrue(sink.isIecActive)
        assertEquals(listOf(192_000 to 2), factory.opened)
        assertTrue(inner.configured.isEmpty())
        assertTrue(events.any { it.startsWith("iec_dolby_active mime=${MimeTypes.AUDIO_E_AC3_JOC}") })
    }

    @Test
    fun ac3_opensTheOwnTrackAt48k() {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink())
        sink.configure(ac3(), 0, null)
        assertTrue(sink.isIecActive)
        assertEquals(listOf(48_000 to 2), factory.opened)
        sink.play()
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ac3Frame(kbpsIndex = 14, bsmod = 0)), 0L, 1))
        assertEquals(Iec61937Packer.AC3_BURST_BYTES, factory.tracks.single().contentBytes)
    }

    @Test
    fun staysOnAndroidsOutput_switchedOffOrSystemPassthroughOrTunnelledOrBluetooth() {
        assertOnAndroid(sink(Tracks(), RecordingSink(), dolby = false))
        assertOnAndroid(sink(Tracks(), RecordingSink(), hbrIec = false))
        assertOnAndroid(sink(Tracks(), RecordingSink(), route = "type:bluetooth_a2dp|Buds"))
        assertOnAndroid(sink(Tracks(ready = false), RecordingSink()))
        assertOnAndroid(sink(Tracks(), RecordingSink(supported = false)))
        val tunnelled = sink(Tracks(), RecordingSink())
        tunnelled.enableTunnelingV21()
        assertOnAndroid(tunnelled)
        val at44k1 = sink(Tracks(), RecordingSink())
        at44k1.configure(eac3Joc().buildUpon().setSampleRate(44_100).build(), 0, null)
        assertFalse(at44k1.isIecActive)
    }

    @Test
    fun trueHdAndDts_areUnchangedWithTheSwitchOn() {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink())
        sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_TRUEHD).setChannelCount(8).setSampleRate(48_000).build(), 0, null)
        assertTrue(sink.isIecActive)
        sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_DTS).setChannelCount(6).setSampleRate(48_000).build(), 0, null)
        assertTrue(sink.isIecActive)
        assertEquals(listOf(192_000 to 8, 48_000 to 2), factory.opened)
    }

    @Test
    fun whilePaused_pauseBurstsKeepTheReceiverInDolby_andTheTrackNeverStops() {
        val factory = Tracks()
        val events = mutableListOf<String>()
        val sink = sink(factory, RecordingSink(), events)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        feed(sink, 0 until 10, 0L)
        val track = factory.tracks.single()
        assertTrue(sink.isKeepAliveActive)
        assertTrue(events.any { it == "iec_dolby_filler kind=pause burst=${Iec61937Packer.EAC3_BURST_BYTES}" })
        assertEquals(9 * Iec61937Packer.EAC3_BURST_BYTES, track.contentBytes)

        track.playOut()
        sink.pause()
        assertEquals(0, track.pauses)
        repeat(5) { sink.keepAliveTick() }
        val held = track.writes.filter { it.filler }
        assertTrue(held.isNotEmpty())
        val pause = ByteBuffer.wrap(eac3Pause()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Iec61937Packer.TYPE_PAUSE.toShort(), pause.getShort(4))
        assertEquals(1.toShort(), pause.getShort(8))
        assertEquals(Iec61937Packer.TYPE_PAUSE.toShort(), pause.getShort(16 + 4))

        sink.flush()
        assertEquals(0, track.flushes)
        sink.play()
        track.playOut()
        feed(sink, 10 until 13, 5_000_000L)
        assertFalse(track.writes.last().filler)
        assertEquals(0, track.pauses)
    }

    @Test
    fun silence_framesAreWholeSixBlockFramesOfTheirLayout() {
        for (eac3 in listOf(false, true)) {
            for (layout in listOf(DolbyLayout.STEREO, DolbyLayout.SURROUND)) {
                val frame = DolbySilence.frame(eac3, layout)!!
                assertEquals(frame.size, DolbyIecBursts.syncframeSize(frame, 0, frame.size))
                assertEquals(eac3, DolbyIecBursts.isEac3Frame(frame, 0))
                assertEquals(DolbyIecBursts.BLOCKS_PER_BURST, DolbyIecBursts.countedBlocks(frame, 0))
                assertEquals(layout, DolbyLayout.of(frame, 0, frame.size))
                assertEquals(0, crc(frame, 2, frame.size))
                val padded = ByteArray(7) + frame
                assertEquals(layout, DolbyLayout.of(padded, 7, frame.size))
            }
            for (layout in DolbyLayout.entries - DolbyLayout.STEREO - DolbyLayout.SURROUND) {
                assertNull(DolbySilence.burst(eac3, layout))
            }
        }
    }

    @Test
    fun holdSilence_isOffUnlessAsked() {
        assertFalse(dolbyHoldSilenceEnabled(null))
        assertFalse(dolbyHoldSilenceEnabled(""))
        assertFalse(dolbyHoldSilenceEnabled("pause"))
        assertTrue(dolbyHoldSilenceEnabled("silence"))
        assertTrue(dolbyHoldSilenceEnabled("silence_atmos"))
        for (value in listOf(null, "", "pause", "silence")) assertFalse(dolbyHoldAtmosSilenceEnabled(value))
        assertTrue(dolbyHoldAtmosSilenceEnabled("silence_atmos"))
    }

    @Test
    fun holdAtmosSilence_holdsAtmosOnPlainFiveOne_andLeavesTheRestAlone() {
        val plain = filmFrame(DolbySilence.frame(true, DolbyLayout.SURROUND)!!)
        val silence = DolbySilence.burst(true, DolbyLayout.SURROUND)!!
        for ((format, frame) in listOf(eac3Joc() to plain, eac3() to atmosFrame(plain))) {
            val events = mutableListOf<String>()
            val held = heldWrites(format, listOf(frame), holdSilence = true, events = events, holdAtmosSilence = true)
            assertTrue(held.isNotEmpty())
            assertTrue(held.all { it.contentEquals(silence) })
            assertEquals(1, events.count { it == "iec_dolby_hold kind=silence layout=atmos" })
        }
        val sevenOne = listOf(plain, eac3Frame(blocksCode = 3, size = 512, dependent = true))
        val held = heldWrites(eac3(), sevenOne, holdSilence = true, holdAtmosSilence = true)
        assertTrue(held.isNotEmpty())
        assertTrue(held.all { it.contentEquals(eac3Pause()) })
    }

    @Test
    fun holdAtmosSilence_theSoundThatPlayedOutIntoThePauseIsNotHeardAgain() {
        val events = mutableListOf<String>()
        val sink = sink(Tracks(), RecordingSink(), events, holdSilence = true, holdAtmosSilence = true)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        val film = atmosFrame(filmFrame(DolbySilence.frame(true, DolbyLayout.SURROUND)!!))
        repeat(6) { assertTrue(sink.handleBuffer(ByteBuffer.wrap(film), it * FRAME_US, 1)) }
        sink.pause()
        assertTrue(events.single { it.startsWith("iec_keepalive_replay") }.endsWith("silent=true"))
    }

    @Test
    fun holdAtmosSilence_theFilmGoesOnAfterThePause_onTheSameTrackAndClock() {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink(), holdSilence = true, holdAtmosSilence = true)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        val film = atmosFrame(filmFrame(DolbySilence.frame(true, DolbyLayout.SURROUND)!!))
        repeat(10) { assertTrue(sink.handleBuffer(ByteBuffer.wrap(film), it * FRAME_US, 1)) }
        val track = factory.tracks.single()
        track.playOut()
        val atPause = sink.getCurrentPositionUs(false)
        sink.pause()
        repeat(5) {
            sink.keepAliveTick()
            track.playOut()
        }
        sink.play()
        assertEquals(atPause, sink.getCurrentPositionUs(false))
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(film), 10 * FRAME_US, 1))
        assertFalse(track.writes.last().data.contentEquals(DolbySilence.burst(true, DolbyLayout.SURROUND)!!))
        assertEquals(0, track.pauses)
        assertEquals(0, track.flushes)
    }

    @Test
    fun holdSilence_plainDolbyHoldsOnItsOwnLayout_andOffItStaysOnPauseBursts() {
        for (eac3 in listOf(false, true)) {
            for (layout in listOf(DolbyLayout.STEREO, DolbyLayout.SURROUND)) {
                val film = filmFrame(DolbySilence.frame(eac3, layout)!!)
                val silence = DolbySilence.burst(eac3, layout)!!
                val events = mutableListOf<String>()
                val held = heldWrites(if (eac3) eac3() else ac3(), listOf(film), holdSilence = true, events = events)
                assertTrue(held.isNotEmpty())
                assertTrue("eac3=$eac3 $layout", held.all { it.contentEquals(silence) })
                assertEquals(1, events.count { it == "iec_dolby_hold kind=silence layout=${layout.label}" })

                val off = heldWrites(if (eac3) eac3() else ac3(), listOf(film), holdSilence = false)
                val pause = if (eac3) eac3Pause() else ac3Pause()
                assertTrue(off.isNotEmpty())
                assertTrue(off.all { it.contentEquals(pause) })
            }
        }
    }

    @Test
    fun holdSilence_atmosSevenOneAndUnknownStayOnPauseBursts() {
        val plain = filmFrame(DolbySilence.frame(true, DolbyLayout.SURROUND)!!)
        val atmos = atmosFrame(plain)
        assertEquals(DolbyLayout.ATMOS, DolbyLayout.of(atmos, 0, atmos.size))
        val sevenOne = listOf(plain, eac3Frame(blocksCode = 3, size = 512, dependent = true))
        val cases = listOf(
            eac3() to listOf(atmos),
            eac3Joc() to listOf(plain),
            eac3() to sevenOne,
            eac3() to listOf(eac3Frame(blocksCode = 3, size = 1792).also { it[4] = ((3 shl 4) or (1 shl 1)).toByte() })
        )
        cases.forEachIndexed { index, (format, frames) ->
            val held = heldWrites(format, frames, holdSilence = true)
            assertTrue("case $index", held.isNotEmpty())
            assertTrue("case $index", held.all { it.contentEquals(eac3Pause()) })
        }
    }

    @Test
    fun holdSilence_theFilmGoesOnAfterThePause_andTheClockSkipsTheSilence() {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink(), holdSilence = true)
        sink.configure(eac3(), 0, null)
        sink.play()
        val film = filmFrame(DolbySilence.frame(true, DolbyLayout.SURROUND)!!)
        repeat(10) { assertTrue(sink.handleBuffer(ByteBuffer.wrap(film), it * FRAME_US, 1)) }
        val track = factory.tracks.single()
        track.playOut()
        val atPause = sink.getCurrentPositionUs(false)
        sink.pause()
        repeat(5) {
            sink.keepAliveTick()
            track.playOut()
        }
        sink.play()
        assertEquals(atPause, sink.getCurrentPositionUs(false))
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(film), 10 * FRAME_US, 1))
        assertFalse(track.writes.last().data.contentEquals(DolbySilence.burst(true, DolbyLayout.SURROUND)!!))
        assertEquals(0, track.pauses)
        assertEquals(0, track.flushes)
    }

    @Test
    fun holdSilence_beforeTheFilmHoldsOnSilenceToo_butNotForAtmosOrSevenOne() {
        fun writesBefore(format: Format, first: ByteArray, holdSilence: Boolean = true): List<ByteArray> {
            val factory = Tracks()
            val sink = sink(factory, RecordingSink(), prerollMs = 1_000, holdSilence = holdSilence)
            sink.configure(format, 0, null)
            assertTrue(sink.handleBuffer(ByteBuffer.wrap(first), 0L, 1))
            repeat(10) { sink.keepAliveTick() }
            return factory.tracks.single().writes.map { it.data }.also { assertTrue(it.isNotEmpty()) }
        }
        for (eac3 in listOf(false, true)) {
            val film = filmFrame(DolbySilence.frame(eac3, DolbyLayout.SURROUND)!!)
            val silence = DolbySilence.burst(eac3, DolbyLayout.SURROUND)!!
            val pause = if (eac3) eac3Pause() else ac3Pause()
            val format = if (eac3) eac3() else ac3()
            assertTrue("eac3=$eac3", writesBefore(format, film).all { it.contentEquals(silence) })
            assertTrue("eac3=$eac3 off", writesBefore(format, film, holdSilence = false).all { it.contentEquals(pause) })
        }
        val plain = filmFrame(DolbySilence.frame(true, DolbyLayout.SURROUND)!!)
        assertTrue(writesBefore(eac3Joc(), plain).all { it.contentEquals(eac3Pause()) })
        val sevenOne = plain + eac3Frame(blocksCode = 3, size = 512, dependent = true)
        assertTrue(writesBefore(eac3(), sevenOne).all { it.contentEquals(eac3Pause()) })
    }

    @Test
    fun holdSilence_theSoundThatPlayedOutIntoThePauseIsNotHeardAgain() {
        for (holdSilence in listOf(true, false)) {
            val events = mutableListOf<String>()
            val factory = Tracks()
            val sink = sink(factory, RecordingSink(), events, holdSilence = holdSilence)
            sink.configure(ac3(), 0, null)
            sink.play()
            val film = filmFrame(DolbySilence.frame(false, DolbyLayout.SURROUND)!!)
            val silence = DolbySilence.burst(false, DolbyLayout.SURROUND)!!
            repeat(6) { assertTrue(sink.handleBuffer(ByteBuffer.wrap(film), it * FRAME_US, 1)) }
            val track = factory.tracks.single()
            sink.pause()
            val replay = events.single { it.startsWith("iec_keepalive_replay") }
            val frames = replay.substringAfter("frames=").substringBefore(' ').toInt()
            assertTrue(replay, frames > 0)
            assertEquals(holdSilence, replay.endsWith("silent=true"))
            repeat(3) {
                sink.keepAliveTick()
                track.playOut()
            }
            val before = track.writes.size
            sink.play()
            repeat(3) {
                track.playOut()
                sink.keepAliveTick()
                sink.handleBuffer(ByteBuffer.wrap(film), 6 * FRAME_US, 1)
            }
            val after = track.writes.drop(before).map { it.data }
            assertTrue("hold=$holdSilence ${after.size} of $frames", after.size >= frames)
            assertTrue("hold=$holdSilence", after.take(frames).all { it.contentEquals(silence) == holdSilence })
        }
    }

    @Test
    fun holdSilence_twoQuickPauses_everySoundGoesOutExactlyOnce_andTheClockStaysRight() {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink(), holdSilence = true)
        sink.configure(ac3(), 0, null)
        sink.play()
        val silent = DolbySilence.frame(false, DolbyLayout.SURROUND)!!
        val films = List(24) { n -> filmFrame(silent).also { it[101] = (n + 1).toByte() } }
        val bursts = films.map { film ->
            ByteArray(Iec61937Packer.AC3_BURST_BYTES).also {
                assertTrue(Iec61937Packer.packAc3Into(film, 0, film.size, film[5].toInt() and 0x07, it))
            }
        }
        var fed = 0
        fun feed(count: Int) = repeat(count) {
            if (fed < films.size && sink.handleBuffer(ByteBuffer.wrap(films[fed]), fed * FRAME_US, 1)) fed++
        }
        feed(6)
        val track = factory.tracks.single()
        val burstBytes = bursts[0].size
        track.playHead = 2 * burstBytes
        val atPause = sink.getCurrentPositionUs(false)
        sink.pause()
        sink.keepAliveTick()
        sink.play()
        track.playHead += burstBytes
        feed(3)
        sink.pause()
        repeat(3) {
            sink.keepAliveTick()
            track.playOut()
        }
        assertTrue(sink.getCurrentPositionUs(false) >= atPause)
        sink.play()
        repeat(60) {
            feed(2)
            sink.keepAliveTick()
            track.playOut()
        }
        assertEquals(films.size, fed)
        val sent = track.writes.map { write -> bursts.indexOfFirst { it.contentEquals(write.data) } }.filter { it >= 0 }
        assertEquals(films.indices.toList(), sent)
        assertEquals(films.size * FRAME_US, sink.getCurrentPositionUs(false))
    }

    @Test
    fun whilePaused_theDolbyTrackKeepsTwoHundredMillisecondsQueued() {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink())
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        feed(sink, 0 until 10, 0L)
        val track = factory.tracks.single()
        track.playOut()
        sink.pause()
        repeat(20) { sink.keepAliveTick() }
        val queuedMs = (track.written - track.playHead).toLong() / track.frameSizeBytes * 1000L / track.sampleRate
        assertTrue("queued $queuedMs ms", queuedMs >= IecPassthroughAudioSink.KEEP_ALIVE_DOLBY_HELD_MS)
        assertTrue("queued $queuedMs ms", queuedMs < IecPassthroughAudioSink.KEEP_ALIVE_DOLBY_HELD_MS + 40L)
    }

    @Test
    fun beforeTheFilm_onlyThreePauseBurstsGoAhead() {
        for (format in listOf(ac3(), eac3Joc())) {
            val factory = Tracks()
            val sink = sink(factory, RecordingSink(), prerollMs = 1_000)
            sink.configure(format, 0, null)
            val frame = if (format.sampleMimeType == MimeTypes.AUDIO_AC3) {
                ac3Frame(kbpsIndex = 14, bsmod = 0)
            } else {
                eac3Frame(blocksCode = 3, size = 1792)
            }
            assertTrue(sink.handleBuffer(ByteBuffer.wrap(frame), 0L, 1))
            repeat(100) { sink.keepAliveTick() }
            val track = factory.tracks.single()
            assertEquals(format.sampleMimeType, 3, track.writes.size)
            assertTrue(track.writes.all { it.filler })
        }
    }

    @Test
    fun aDeepOutput_underrunsOnceAtMost_andNotOnTheNextFilm() {
        val memory = IecOutputStallWatch.LocalMemory()
        val events = mutableListOf<String>()
        val first = DeepTrack(depthMs = 300)
        playFor(deepSink(first, events, memory), first, 20_000)
        assertEquals(1, first.underruns)
        assertEquals(1, events.count { it.startsWith("iec_play_cap ms=340 ") })

        val second = DeepTrack(depthMs = 300)
        playFor(deepSink(second, events, memory), second, 20_000)
        assertEquals(0, second.underruns)
        assertEquals(1, events.count { it.startsWith("iec_play_cap") })
    }

    @Test
    fun eac3_onAnOutputDeeperThanThePlayCapReaches_movesToAndroidsOutput_alsoForTheNextFilm() {
        val events = mutableListOf<String>()
        val memory = IecOutputStallWatch.LocalMemory()
        val track = DeepTrack(depthMs = 740, sampleRate = 192_000)
        val factory = DeepTracks(track)
        val inner = RecordingSink()
        val sink = sink(factory, inner, events, stallMemory = memory)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        val trippedAtMs = playEac3(sink, track, 30_000)
        assertTrue("tripped at $trippedAtMs ms, underruns ${track.underruns}, $events", trippedAtMs in 8_000..20_000)
        assertTrue(track.underruns > 3)
        assertEquals(1, events.count { it.startsWith("iec_fallback_to_raw reason=head_rate=0.") })
        assertTrue("the film goes on there", inner.buffers > 100)

        val next = sink(factory, RecordingSink(), events, stallMemory = memory)
        next.configure(eac3Joc(), 0, null)
        assertFalse(next.isIecActive)
        val ac3Film = sink(factory, RecordingSink(), events, stallMemory = memory)
        ac3Film.configure(ac3(), 0, null)
        assertTrue("AC-3 keeps its own track", ac3Film.isIecActive)
    }

    @Test
    fun eac3_onABoxThatCountsItFourTimesTooFast_movesToAndroidsOutput_alsoForTheNextFilm() {
        val events = mutableListOf<String>()
        val track = DeepTrack(depthMs = 50, sampleRate = 192_000).apply { countedTimes = 4 }
        val factory = DeepTracks(track)
        val inner = RecordingSink()
        val sink = sink(factory, inner, events)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        val movedAtMs = playEac3(sink, track, 10_000)
        assertTrue("moved at $movedAtMs ms, $events", movedAtMs in 500..3_000)
        assertEquals(1, events.count { it.startsWith("iec_fallback_to_raw reason=head_rate=over") })
        assertTrue("the film goes on there", inner.buffers > 100)

        val next = sink(factory, RecordingSink(), events)
        next.configure(eac3Joc(), 0, null)
        assertFalse(next.isIecActive)
    }

    @Test
    fun eac3_aCountLessThanASecondAhead_staysOnTheOwnTrack() {
        val events = mutableListOf<String>()
        val track = DeepTrack(depthMs = 50, sampleRate = 192_000).apply { countedAheadMs = 900 }
        val sink = sink(DeepTracks(track), RecordingSink(), events)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        assertEquals(-1, playEac3(sink, track, 20_000))
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
    }

    @Test
    fun eac3_onADeepOutputThePlayCapCanFeed_staysOnTheOwnTrack() {
        val events = mutableListOf<String>()
        val track = DeepTrack(depthMs = 300, sampleRate = 192_000)
        val sink = sink(DeepTracks(track), RecordingSink(), events)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        assertEquals(-1, playEac3(sink, track, 60_000))
        assertTrue("underruns ${track.underruns}", track.underruns in 1..2)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
    }

    @Test
    fun eac3_aPlayerThreadThatKeepsStalling_doesNotCondemnAHealthyDeepOutput() {
        val events = mutableListOf<String>()
        val memory = IecOutputStallWatch.LocalMemory().apply {
            playCapMs = IecOutputStallWatch.PLAY_CAP_MAX_MS
            playCapRate = 192_000
        }
        val track = DeepTrack(depthMs = 300, sampleRate = 192_000)
        val sink = sink(DeepTracks(track), RecordingSink(), events, stallMemory = memory)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        assertEquals(-1, playEac3(sink, track, 60_000, stallEveryMs = 2_000, stallMs = 700))
        assertTrue("underruns ${track.underruns}", track.underruns > 10)
        val slow = events.filter { it.startsWith("iec_head_rate") }
        assertTrue("slow windows were seen: $events", slow.size > IecHeadRateCheck.WINDOWS_NEEDED)
        assertTrue("none of them judged: $slow", slow.all { " full=false off=0 " in it })
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
    }

    /**
     * Plays for [ms] and returns when the sink left its own track, or -1. The player thread stands still for [stallMs]
     * once every [stallEveryMs]; the output and the keep-alive go on.
     */
    private fun playEac3(
        sink: IecPassthroughAudioSink,
        track: DeepTrack,
        ms: Int,
        stallEveryMs: Int = 0,
        stallMs: Int = 0
    ): Int {
        val frame = eac3Frame(blocksCode = 3, size = 1792)
        var unit = 0
        var left = -1
        repeat(ms / 10) { step ->
            var taken = 0
            val stalled = stallEveryMs > 0 && step * 10 >= stallEveryMs && (step * 10) % stallEveryMs < stallMs
            while (!stalled && taken < 200 && sink.handleBuffer(ByteBuffer.wrap(frame), unit * FRAME_US, 1)) {
                unit++
                taken++
            }
            if (left < 0 && !sink.isIecActive) left = step * 10
            clock[0] += 10_000_000L
            track.advance(10)
            sink.keepAliveTick()
        }
        return left
    }

    @Test
    fun ac3Pause_onAnOutputAlreadyKnownAsDeep_neverStops() {
        val events = mutableListOf<String>()
        val track = DeepTrack(depthMs = 300)
        val sink = deepSink(track, events)
        val next = playFor(sink, track, 5_000)
        assertEquals(1, track.underruns)
        holdFor(sink, track, 60_000)
        assertTrue("still for ${track.longestStillMs} ms", track.longestStillMs <= 10)
        assertTrue(events.none { it.startsWith("iec_hold_refill") })
        resumesCleanly(sink, track, next)
    }

    @Test
    fun ac3Pause_onAnOutputNotYetKnownAsDeep_startsAgainAndKeepsGoing() {
        val events = mutableListOf<String>()
        val track = DeepTrack(depthMs = 100)
        val sink = deepSink(track, events)
        val next = playFor(sink, track, 5_000)
        track.depthMs = 300
        track.countsUnderruns = false
        holdFor(sink, track, 1_000)
        assertTrue("still for ${track.longestStillMs} ms", track.longestStillMs in 300..400)
        assertEquals(1, events.count { it.startsWith("iec_hold_refill capMs=340 ") })
        holdFor(sink, track, 59_000)
        assertTrue("still for ${track.longestStillMs} ms", track.longestStillMs <= 10)
        assertEquals(1, events.count { it.startsWith("iec_hold_refill") })
        resumesCleanly(sink, track, next)
    }

    @Test
    fun ac3Pause_withinTheHeldLevel_needsNoRefill() {
        val events = mutableListOf<String>()
        val track = DeepTrack(depthMs = 180)
        val sink = deepSink(track, events)
        val next = playFor(sink, track, 5_000)
        holdFor(sink, track, 60_000)
        assertTrue("still for ${track.longestStillMs} ms", track.longestStillMs <= 10)
        assertTrue(events.none { it.startsWith("iec_hold_refill") || it.startsWith("iec_play_cap") })
        resumesCleanly(sink, track, next)
    }

    @Test
    fun aShallowOutput_keepsThePlayCap() {
        val events = mutableListOf<String>()
        val track = DeepTrack(depthMs = 100)
        playFor(deepSink(track, events), track, 10_000)
        assertEquals(0, track.underruns)
        assertTrue("queued ${track.queuedMs()} ms", track.queuedMs() in 200L..272L)
        assertTrue(events.none { it.startsWith("iec_play_cap") })
    }

    @Test
    fun anUnderrunWhileTheFilmSendsNoSound_doesNotRaiseThePlayCap() {
        val events = mutableListOf<String>()
        val track = DeepTrack(depthMs = 100)
        val sink = deepSink(track, events)
        val next = playFor(sink, track, 5_000)
        repeat(60) {
            clock[0] += 10_000_000L
            track.advance(10)
            sink.keepAliveTick()
        }
        assertTrue(track.underruns > 0)
        playFor(sink, track, 5_000, next)
        assertTrue(events.none { it.startsWith("iec_play_cap") })
    }

    @Test
    fun clock_skipsThePauseBursts() {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink())
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        feed(sink, 0 until 10, 0L)
        val track = factory.tracks.single()
        track.playOut()
        val paused = sink.getCurrentPositionUs(false)
        assertEquals(9 * FRAME_US, paused)
        sink.pause()
        repeat(20) { sink.keepAliveTick() }
        track.playOut()
        assertEquals(paused, sink.getCurrentPositionUs(false))
    }

    @Test
    fun aFrameTheOwnTrackCannotCarry_movesThatStreamToAndroidsOutput_andTrueHdKeepsIec() {
        val factory = Tracks()
        val inner = RecordingSink()
        val sink = sink(factory, inner)
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        feed(sink, 0 until 2, 0L)
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ByteArray(100) { 0x5A }), 2 * FRAME_US, 1))
        assertFalse(sink.isIecActive)
        assertEquals("the unit still collecting and the bad one go to Android's output", 2, inner.buffers)
        assertTrue(factory.ready)

        sink.configure(eac3Joc(), 0, null)
        assertFalse(sink.isIecActive)
        sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_TRUEHD).setChannelCount(8).setSampleRate(48_000).build(), 0, null)
        assertTrue(sink.isIecActive)
    }

    @Test
    fun endOfStream_sendsTheLastGroup() {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink())
        sink.configure(eac3Joc(), 0, null)
        sink.play()
        feed(sink, 0 until 1, 0L)
        assertEquals(0, factory.tracks.single().contentBytes)
        sink.playToEndOfStream()
        assertEquals(Iec61937Packer.EAC3_BURST_BYTES, factory.tracks.single().contentBytes)
    }

    @Test
    fun theLastSoundPlaysOut_onAnOutputThatStopsWithSomeLeft() {
        for (depthMs in listOf(160, 300)) {
            val track = DeepTrack(depthMs)
            val sink = deepSink(track, mutableListOf())
            playFor(sink, track, 3_000)
            sink.playToEndOfStream()
            val underruns = track.underruns
            val endedMs = msUntilEnded(sink, track)
            assertTrue("depth=$depthMs ended after $endedMs ms", endedMs in 200..600)
            assertEquals("depth=$depthMs", underruns, track.underruns)
        }
    }

    @Test
    fun anOutputThatStopsForGoodAtTheEnd_doesNotHoldTheFilm() {
        val track = DeepTrack(160)
        val events = mutableListOf<String>()
        val sink = deepSink(track, events)
        playFor(sink, track, 3_000)
        sink.playToEndOfStream()
        track.depthMs = 5_000
        val endedMs = msUntilEnded(sink, track)
        assertTrue("ended after $endedMs ms", endedMs in 1_000..1_400)
        assertEquals(1, events.count { it.startsWith("iec_end_still ") })
    }

    @Test
    fun pausedAtTheEnd_theFilmWaits() {
        val track = DeepTrack(160)
        val sink = deepSink(track, mutableListOf())
        playFor(sink, track, 3_000)
        sink.playToEndOfStream()
        sink.pause()
        assertEquals(-1, msUntilEnded(sink, track))
        sink.play()
        assertTrue(msUntilEnded(sink, track) >= 0)
    }

    /** As the player asks at the end, every 10 ms; -1 when it has not ended after 3 s. */
    private fun msUntilEnded(sink: IecPassthroughAudioSink, track: DeepTrack): Int {
        repeat(300) { n ->
            if (sink.isEnded()) return n * 10
            clock[0] += 10_000_000L
            track.advance(10)
            sink.keepAliveTick()
        }
        return -1
    }

    private fun deepSink(
        track: DeepTrack,
        events: MutableList<String>,
        memory: IecOutputStallWatch.Memory = IecOutputStallWatch.LocalMemory()
    ): IecPassthroughAudioSink {
        val sink = sink(DeepTracks(track), RecordingSink(), events, stallMemory = memory)
        sink.configure(ac3(), 0, null)
        sink.play()
        return sink
    }

    /** Plays AC-3 as the renderer does, offering the next frame every 10 ms until the sink refuses it. */
    private fun playFor(sink: IecPassthroughAudioSink, track: DeepTrack, ms: Int, firstUnit: Int = 0): Int {
        val frame = ac3Frame(kbpsIndex = 14, bsmod = 0)
        var unit = firstUnit
        repeat(ms / 10) {
            while (sink.handleBuffer(ByteBuffer.wrap(frame), unit * FRAME_US, 1)) unit++
            assertTrue(sink.isIecActive)
            clock[0] += 10_000_000L
            track.advance(10)
            sink.keepAliveTick()
        }
        return unit
    }

    private fun holdFor(sink: IecPassthroughAudioSink, track: DeepTrack, ms: Int) {
        sink.pause()
        track.stillMs = 0
        track.longestStillMs = 0
        repeat(ms / 10) {
            clock[0] += 10_000_000L
            track.advance(10)
            sink.keepAliveTick()
        }
    }

    private fun resumesCleanly(sink: IecPassthroughAudioSink, track: DeepTrack, nextUnit: Int) {
        val underruns = track.underruns
        track.countsUnderruns = true
        track.longestStillMs = 0
        sink.play()
        val end = playFor(sink, track, 5_000, nextUnit)
        assertTrue("still for ${track.longestStillMs} ms", track.longestStillMs <= 10)
        assertEquals(underruns, track.underruns)
        assertTrue("sent ${end - nextUnit} frames", end - nextUnit > 100)
    }

    private fun assertOnAndroid(sink: IecPassthroughAudioSink) {
        sink.configure(eac3Joc(), 0, null)
        assertFalse(sink.isIecActive)
    }

    private fun feed(sink: IecPassthroughAudioSink, units: IntRange, ptsStartUs: Long) {
        var pts = ptsStartUs
        for (i in units) {
            assertTrue("unit $i", sink.handleBuffer(ByteBuffer.wrap(eac3Frame(blocksCode = 3, size = 1792, fill = i)), pts, 1))
            pts += FRAME_US
        }
    }

    private fun heldWrites(
        format: Format,
        unit: List<ByteArray>,
        holdSilence: Boolean,
        events: MutableList<String> = mutableListOf(),
        holdAtmosSilence: Boolean = false
    ): List<ByteArray> {
        val factory = Tracks()
        val sink = sink(factory, RecordingSink(), events, holdSilence = holdSilence, holdAtmosSilence = holdAtmosSilence)
        sink.configure(format, 0, null)
        sink.play()
        repeat(10) { n ->
            for (frame in unit) assertTrue(sink.handleBuffer(ByteBuffer.wrap(frame), n * FRAME_US, 1))
        }
        val track = factory.tracks.single()
        track.playOut()
        sink.pause()
        val before = track.writes.size
        repeat(5) { sink.keepAliveTick() }
        return track.writes.drop(before).map { it.data }
    }

    private fun sink(
        factory: IecAudioTrackFactory,
        inner: RecordingSink,
        events: MutableList<String> = mutableListOf(),
        dolby: Boolean = true,
        hbrIec: Boolean = true,
        route: String? = null,
        prerollMs: Int = 0,
        holdSilence: Boolean = false,
        holdAtmosSilence: Boolean = false,
        stallMemory: IecOutputStallWatch.Memory = IecOutputStallWatch.LocalMemory()
    ): IecPassthroughAudioSink = IecPassthroughAudioSink(
        sink = inner,
        trackFactory = factory,
        hbrIecEnabled = hbrIec,
        nanoTime = { clock[0] },
        onDiagnosticEvent = { events.add(it) },
        keepAliveThreadEnabled = false,
        outputRouteKey = route?.let { key -> { key } },
        dolbyIecEnabled = dolby,
        dolbyHoldSilence = holdSilence,
        dolbyHoldAtmosSilence = holdAtmosSilence,
        prerollMs = prerollMs,
        stallMemory = stallMemory
    )

    private fun eac3Joc(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_E_AC3_JOC)
        .setChannelCount(6)
        .setSampleRate(48_000)
        .build()

    private fun eac3(): Format = eac3Joc().buildUpon().setSampleMimeType(MimeTypes.AUDIO_E_AC3).build()

    private fun ac3(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_AC3)
        .setChannelCount(6)
        .setSampleRate(48_000)
        .build()

    private class Write(val bytes: Int, val filler: Boolean, val data: ByteArray)

    private class Tracks(var ready: Boolean = true) : IecAudioTrackFactory {
        val opened = mutableListOf<Pair<Int, Int>>()
        val tracks = mutableListOf<HeadTrack>()

        override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int): IecAudioTrack {
            opened.add(sampleRate to channelCount)
            return HeadTrack(sampleRate, channelCount).also { tracks.add(it) }
        }

        override fun iec61937Ready(): Boolean = ready

        override fun markIecUnusable() {
            ready = false
        }
    }

    /** A track whose playback head only moves when the test says so; a write equal to a pause frame counts as filler. */
    private class HeadTrack(override val sampleRate: Int, channels: Int) : IecAudioTrack {
        override val frameSizeBytes: Int = channels * 2
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = sampleRate * frameSizeBytes
        private val fillers = setOf(eac3Pause().toList(), ac3Pause().toList())
        var written: Int = 0
        var contentBytes: Int = 0
        var playHead: Int = 0
        var pauses = 0
        var flushes = 0
        val writes = mutableListOf<Write>()

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val filler = offset == 0 && size == data.size && data.toList() in fillers
            writes.add(Write(size, filler, data.copyOfRange(offset, offset + size)))
            if (!filler) contentBytes += size
            written += size
            return size
        }

        fun playOut() {
            playHead = written
        }

        override fun play() = Unit
        override fun pause() {
            pauses++
        }
        override fun flush() {
            flushes++
        }
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = (playHead / frameSizeBytes).toLong()
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0
    }

    private class DeepTracks(private val track: DeepTrack) : IecAudioTrackFactory {
        override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int): IecAudioTrack = track
        override fun iec61937Ready(): Boolean = true
        private var eac3TooSlow = false
        override fun eac3TooSlowOnRoute(): Boolean = eac3TooSlow
        override fun markEac3TooSlow() {
            eac3TooSlow = true
        }
    }

    /**
     * An output that takes [depthMs] of what is queued into itself. As on Android it starts once its buffer is
     * full, and stops until the buffer is full again when nothing is left to take.
     */
    private class DeepTrack(var depthMs: Int, override val sampleRate: Int = 48_000) : IecAudioTrack {
        override val frameSizeBytes: Int = 4
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = sampleRate * frameSizeBytes
        var underruns = 0
        /** What the box reports instead of the frames it played. */
        var countedTimes = 1
        var countedAheadMs = 0
        private var written = 0L
        private var head = 0L
        private var takenFrames = 0L
        private var running = false
        var countsUnderruns = true
        var stillMs = 0
        var longestStillMs = 0

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val room = bufferSizeBytes - (written - takenFrames * frameSizeBytes)
            val taken = minOf(size.toLong(), room).toInt()
            written += taken
            return taken
        }

        fun queuedMs(): Long = (written / frameSizeBytes - head) * 1000L / sampleRate

        fun advance(ms: Int) {
            stillMs += ms
            longestStillMs = maxOf(longestStillMs, stillMs)
            if (!running) {
                running = written - takenFrames * frameSizeBytes >= bufferSizeBytes
                return
            }
            if (queuedMs() < depthMs) {
                takenFrames = written / frameSizeBytes
                if (countsUnderruns) underruns++
                running = false
                return
            }
            head += ms * sampleRate / 1000L
            takenFrames = maxOf(takenFrames, minOf(written / frameSizeBytes, head + depthMs * sampleRate / 1000L))
            stillMs = 0
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() = Unit
        override fun playbackHeadFrames(): Long =
            if (head == 0L) 0L else head * countedTimes + countedAheadMs * sampleRate / 1000L
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = underruns
    }

    private class RecordingSink(private val supported: Boolean = true) : AudioSink {
        val configured = mutableListOf<Format>()
        var buffers = 0

        override fun setListener(listener: AudioSink.Listener) = Unit
        override fun supportsFormat(format: Format): Boolean = supported
        override fun getFormatSupport(format: Format): Int =
            if (supported) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else AudioSink.SINK_FORMAT_UNSUPPORTED
        override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
            AudioOffloadSupport.DEFAULT_UNSUPPORTED
        override fun getCurrentPositionUs(sourceEnded: Boolean): Long = 0L
        override fun getAudioTrackBufferSizeUs(): Long = C.TIME_UNSET
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            configured.add(inputFormat)
        }
        override fun play() = Unit
        override fun handleDiscontinuity() = Unit
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            buffers++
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

    companion object {
        const val FRAME_US = 32_000L

        fun eac3Pause(): ByteArray = Iec61937Packer.packPauseFrame(
            Iec61937Packer.EAC3_BURST_BYTES, 4, Iec61937Packer.EAC3_PAUSE_REP_PERIOD, 192_000, 48_000
        )

        fun ac3Pause(): ByteArray = Iec61937Packer.packPauseFrame(
            Iec61937Packer.AC3_BURST_BYTES, 4, Iec61937Packer.AC3_PAUSE_REP_PERIOD, 48_000, 48_000
        )

        /** A 48 kHz E-AC-3 syncframe of [size] bytes; [blocksCode] 3 is six audio blocks. */
        fun eac3Frame(
            blocksCode: Int,
            size: Int,
            dependent: Boolean = false,
            substream: Int = 0,
            fill: Int = 0x11
        ): ByteArray {
            val frame = ByteArray(size) { (fill + it).toByte() }
            val frmsiz = size / 2 - 1
            frame[0] = 0x0B
            frame[1] = 0x77
            frame[2] = (((if (dependent) 1 else 0) shl 6) or (substream shl 3) or ((frmsiz shr 8) and 0x07)).toByte()
            frame[3] = (frmsiz and 0xFF).toByte()
            frame[4] = ((blocksCode shl 4) or (7 shl 1) or 1).toByte()
            frame[5] = (16 shl 3).toByte()
            return frame
        }

        /** The frame with other sound data behind the same header. */
        fun filmFrame(silent: ByteArray): ByteArray = silent.copyOf().also { it[100] = 0x5A }

        /** A plain E-AC-3 frame with the Atmos mark in its additional stream information. */
        fun atmosFrame(plain: ByteArray): ByteArray = plain.copyOf().also {
            it[6] = (it[6].toInt() or 0x04).toByte()
            it[7] = 0x10
            it[8] = 0x10
        }

        fun crc(data: ByteArray, from: Int, to: Int): Int {
            var crc = 0
            for (i in from until to) {
                crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
                repeat(8) { crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF }
            }
            return crc
        }

        /** A 48 kHz AC-3 syncframe at the bitrate of [kbpsIndex] (14 is 384 kb/s). */
        fun ac3Frame(kbpsIndex: Int, bsmod: Int): ByteArray {
            val kbps = intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 448, 512, 576, 640)
            val frame = ByteArray(kbps[kbpsIndex] * 4) { (it * 7).toByte() }
            frame[0] = 0x0B
            frame[1] = 0x77
            frame[4] = (kbpsIndex * 2).toByte()
            frame[5] = ((8 shl 3) or bsmod).toByte()
            return frame
        }
    }
}
