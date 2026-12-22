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

class IecKeepAliveTest {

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
    fun paddingOnlyFrame_carriesTheMatCodesAndNothingElse() {
        val frame = TrueHdMatPacker.paddingOnlyFrame()
        assertEquals(TrueHdMatPacker.MAT_BUFFER_SIZE, frame.size)
        assertRange(frame, 8, TrueHdMatPacker.MAT_START_CODE)
        assertRange(frame, 30716, TrueHdMatPacker.MAT_MIDDLE_CODE)
        assertRange(frame, TrueHdMatPacker.MAT_BUFFER_SIZE - 24, TrueHdMatPacker.MAT_END_CODE)
        val codes = (8 until 28) + (30716 until 30728) + ((TrueHdMatPacker.MAT_BUFFER_SIZE - 24) until TrueHdMatPacker.MAT_BUFFER_SIZE)
        for (i in frame.indices) {
            if (i !in codes) assertEquals("byte $i", 0, frame[i].toInt())
        }
        val wrapped = Iec61937Packer.packTrueHdInPlace(TrueHdMatPacker.paddingOnlyFrame())
        val header = ByteBuffer.wrap(wrapped).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Iec61937Packer.PREAMBLE1, header.getShort(0))
        assertEquals(Iec61937Packer.PREAMBLE2, header.getShort(2))
        assertEquals(Iec61937Packer.TYPE_TRUEHD, header.getShort(4).toInt())
    }

    @Test
    fun ledger_skipsFillerRunsAndMergesNeighbours() {
        val ledger = IecKeepAliveLedger()
        ledger.add(100, 140)
        ledger.add(140, 180)
        ledger.add(300, 320)
        assertEquals(100L, ledger.fillerFrames)
        assertEquals(50L, ledger.contentFrames(50))
        assertEquals(100L, ledger.contentFrames(100))
        assertEquals(100L, ledger.contentFrames(120))
        assertEquals(100L, ledger.contentFrames(180))
        assertEquals(200L, ledger.contentFrames(280))
        assertEquals(220L, ledger.contentFrames(310))
        assertEquals(300L, ledger.contentFrames(400))
        ledger.clear()
        assertEquals(400L, ledger.contentFrames(400))
    }

    @Test
    fun pauseAndSeek_neverPauseOrFlushTheTrack() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        assertTrue(sink.isKeepAliveActive)
        sink.pause()
        sink.flush()
        sink.play()
        assertEquals(0, track.pauses)
        assertEquals(0, track.flushes)
        assertTrue(track.plays >= 1)
    }

    @Test
    fun whilePaused_contentIsHeldAndFillerKeepsTheOutputAlive() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        val writtenBefore = track.written
        assertEquals(0, writtenBefore % FRAME)

        sink.pause()
        track.playOut()
        sink.keepAliveTick()
        assertEquals("one tick fills to the low-water mark", writtenBefore + 4 * FRAME, track.written)
        sink.keepAliveTick()
        assertEquals("queue sits at the low-water mark", writtenBefore + 4 * FRAME, track.written)
        assertTrue(track.writes.takeLast(4).all { it.filler })

        feed(sink, 48 until 72, ptsStartUs = 48 * AU_US, expectAccepted = false)
        assertEquals("content waits while paused", writtenBefore + 4 * FRAME, track.written)
        assertTrue("unplayed audio waits to be replayed", sink.hasPendingData())
        assertTrue(events.any { it.startsWith("iec_keepalive_hold reason=pause") })

        sink.play()
        feed(sink, 48 until 72, ptsStartUs = 48 * AU_US)
        assertTrue("content follows the filler", track.written > writtenBefore + 4 * FRAME)
        assertFalse(track.writes.last().filler)
    }

    @Test
    fun anOutputThatUnderrunsWhileHeld_isHeldAtTheDolbyLevelFromThen() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        sink.pause()
        track.playOut()
        sink.keepAliveTick()
        val atLowWater = track.written
        track.playOut()
        sink.keepAliveTick()
        assertEquals("no underrun: held at the low-water mark", atLowWater + 4 * FRAME, track.written)

        track.underruns = 1
        track.playOut()
        val before = track.written
        sink.keepAliveTick()
        val heldBytes = IecPassthroughAudioSink.KEEP_ALIVE_DOLBY_HELD_MS * 192_000L / 1000L * 16L
        assertTrue("held at 200 ms after an underrun", track.written - before >= heldBytes)
        assertTrue(events.any { it.startsWith("iec_truehd_held_raised") })
    }

    @Test
    fun resumingAfterAPause_keepsTheClockInStepWithTheContent() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        track.playOut()
        val paused = sink.getCurrentPositionUs(false)
        assertEquals(track.written / 16L * 1_000_000L / 192_000L, paused)

        sink.pause()
        repeat(10) { sink.keepAliveTick() }
        val fillerBytes = track.writes.filter { it.filler }.sumOf { it.bytes }
        assertTrue(fillerBytes >= 4 * FRAME)
        track.playOut()
        assertEquals("clock holds while filler plays", paused, sink.getCurrentPositionUs(false))

        sink.play()
        feed(sink, 48 until 96, ptsStartUs = 48 * AU_US)
        track.playOut()
        val contentBytes = track.writes.filter { !it.filler }.sumOf { it.bytes }
        assertEquals(contentBytes / 16L * 1_000_000L / 192_000L, sink.getCurrentPositionUs(false))
    }

    @Test
    fun pause_replaysTheUnplayedContentSoTheClockResumesAtThePausedFrame() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 96, ptsStartUs = 0L)
        val contentBefore = track.contents.size
        assertTrue(contentBefore >= 3)
        track.playHead = track.written - 2 * FRAME
        val atPause = sink.getCurrentPositionUs(false)
        assertEquals((track.written - 2L * FRAME) / 16L * 1_000_000L / 192_000L, atPause)

        sink.pause()
        assertTrue(events.any { it.startsWith("iec_keepalive_replay frames=2") })
        track.playOut()
        repeat(6) { sink.keepAliveTick() }
        track.playOut()
        assertEquals("clock holds at the paused frame", atPause, sink.getCurrentPositionUs(false))

        sink.play()
        feed(sink, 96 until 120, ptsStartUs = 96 * AU_US)
        val replayed = track.contents.drop(contentBefore).take(2)
        val queuedAtPause = track.contents.subList(contentBefore - 2, contentBefore)
        assertEquals(2, replayed.size)
        for (i in 0 until 2) assertTrue("frame $i", replayed[i].contentEquals(queuedAtPause[i]))
        var seen = 0
        var replayEnd = 0
        for (write in track.writes) {
            replayEnd += write.bytes
            if (!write.filler && ++seen == contentBefore + 2) break
        }
        track.playHead = replayEnd
        assertEquals(
            "replayed audio continues from the paused frame",
            atPause + 2L * FRAME / 16L * 1_000_000L / 192_000L,
            sink.getCurrentPositionUs(false)
        )
    }

    @Test
    fun resumeBlank_replayedFramesGoOutBlankedUpToAMajorSync_andTheQueueKeepsTheOriginals() {
        val track = HeadTrack(fillerSignature = ByteArray(1))
        val events = mutableListOf<String>()
        val sink = sink(track, events, resumeBlank = true)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 96, ptsStartUs = 0L)
        val contentBefore = track.contents.size
        val queuedAtPause = track.contents.subList(contentBefore - 2, contentBefore).map { it.copyOf() }
        track.playHead = track.written - 2 * FRAME

        sink.pause()
        assertTrue(events.any { it.startsWith("iec_keepalive_replay frames=2") })
        sink.play()
        feed(sink, 96 until 120, ptsStartUs = 96 * AU_US)

        val resumed = track.contents.drop(contentBefore)
        assertTrue(resumed.size >= 2)
        for (i in 0 until 2) {
            val expected = ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE)
            assertFalse("frame $i has no major sync", TrueHdMatPacker.blankUntilMajorSync(queuedAtPause[i], expected, true))
            assertArrayEquals("frame $i", expected, resumed[i])
            assertFalse("frame $i was changed", resumed[i].contentEquals(queuedAtPause[i]))
        }
        assertArrayEquals(
            "a blanked frame keeps the burst header",
            queuedAtPause[0].copyOfRange(0, 8),
            resumed[0].copyOfRange(0, 8)
        )
    }

    @Test
    fun resumeBlank_withAMajorSyncEveryFrame_onlyTheBytesBeforeItAreBlanked() {
        val track = HeadTrack(fillerSignature = ByteArray(1))
        val events = mutableListOf<String>()
        val sink = sink(track, events, resumeBlank = true)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        for (au in 0 until 96) assertTrue(offer(sink, au))
        val contentBefore = track.contents.size
        val queuedAtPause = track.contents[contentBefore - 1].copyOf()
        val probe = ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE)
        assertTrue(TrueHdMatPacker.blankUntilMajorSync(queuedAtPause, probe, true))
        track.playHead = track.written - FRAME

        sink.pause()
        sink.play()
        for (au in 96 until 120) offer(sink, au)

        assertArrayEquals(probe, track.contents[contentBefore])
    }

    @Test
    fun aLatePause_replaysFromThePositionThePlayerLastSaw() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 192, ptsStartUs = 0L)
        assertTrue(track.contents.size >= 5)
        track.playHead = track.written - 3 * FRAME
        val seenByThePlayer = sink.getCurrentPositionUs(false)
        assertEquals((track.written - 3L * FRAME) / 16L * 1_000_000L / 192_000L, seenByThePlayer)
        track.playOut()

        sink.pause()
        assertTrue(events.any { it.startsWith("iec_keepalive_replay frames=3") })
        repeat(6) { sink.keepAliveTick() }
        track.playOut()
        assertEquals(seenByThePlayer, sink.getCurrentPositionUs(false))
    }

    @Test
    fun aPauseMidFrame_letsTheTickFinishTheFrame_thenFillerAndAnAlignedReplay() {
        val track = GateTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        track.allowBytes = 2 * FRAME + FRAME / 2
        feed(sink, 0 until 120, ptsStartUs = 0L, expectAccepted = null)
        assertEquals(2 * FRAME + FRAME / 2, track.written)
        track.playHead = FRAME
        sink.getCurrentPositionUs(false)

        sink.pause()
        assertTrue(events.any { it.startsWith("iec_keepalive_hold reason=pause partial=${FRAME / 2} ") })
        assertTrue(events.none { it.startsWith("iec_keepalive_replay") })
        sink.keepAliveTick()
        assertEquals(2 * FRAME + FRAME / 2, track.written)

        track.allowBytes = Int.MAX_VALUE
        sink.keepAliveTick()
        val atResume = track.bytes()
        assertTrue(atResume.size > 3 * FRAME)
        assertBurstsAligned(atResume)
        assertTrue(events.any { it.startsWith("iec_keepalive_replay frames=2") })
        assertTrue(fillerAt(atResume, 3 * FRAME))

        sink.play()
        val after = track.bytes()
        assertBurstsAligned(after)
        val resumed = atResume.size
        assertArrayEquals(atResume.copyOfRange(FRAME, 3 * FRAME), after.copyOfRange(resumed, resumed + 2 * FRAME))
    }

    @Test
    fun aPauseMidFrame_resumedBeforeATick_stillReplaysAfterTheFinishedFrame() {
        val track = GateTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        track.allowBytes = 2 * FRAME + FRAME / 2
        feed(sink, 0 until 120, ptsStartUs = 0L, expectAccepted = null)
        track.playHead = FRAME
        sink.getCurrentPositionUs(false)
        sink.pause()

        track.allowBytes = Int.MAX_VALUE
        sink.play()
        val after = track.bytes()
        assertBurstsAligned(after)
        assertTrue(events.any { it.startsWith("iec_keepalive_replay frames=2") })
        assertArrayEquals(after.copyOfRange(FRAME, 3 * FRAME), after.copyOfRange(3 * FRAME, 5 * FRAME))
    }

    @Test
    fun aPauseMidFrame_resumedWhileTheTrackIsStillFull_replaysOnceTheFrameIsFinished() {
        val track = GateTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        track.allowBytes = 2 * FRAME + FRAME / 2
        feed(sink, 0 until 120, ptsStartUs = 0L, expectAccepted = null)
        track.playHead = FRAME
        sink.getCurrentPositionUs(false)
        sink.pause()

        sink.play()
        assertEquals(2 * FRAME + FRAME / 2, track.written)
        assertTrue(events.none { it.startsWith("iec_keepalive_replay") })

        track.allowBytes = Int.MAX_VALUE
        feed(sink, 120 until 121, ptsStartUs = 120 * AU_US, expectAccepted = null)
        val after = track.bytes()
        assertTrue(events.any { it.startsWith("iec_keepalive_replay frames=2") })
        assertTrue(after.size >= 5 * FRAME)
        assertBurstsAligned(after)
        assertArrayEquals(after.copyOfRange(FRAME, 3 * FRAME), after.copyOfRange(3 * FRAME, 5 * FRAME))
    }

    @Test
    fun aDiscontinuityWithTheKeepAlive_startsTheNewTimelineAfterWhatWasWritten() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 96, ptsStartUs = 0L)
        val before = track.written
        assertTrue(before >= 3 * FRAME)
        track.playHead = FRAME

        sink.handleDiscontinuity()
        feed(sink, 0 until 48, ptsStartUs = 10_000_000L)
        assertEquals(10_000_000L, sink.getCurrentPositionUs(false))

        track.playHead = before
        assertEquals(10_000_000L, sink.getCurrentPositionUs(false))
        clock[0] += 20_000_000L
        track.playHead = before + FRAME
        assertEquals(10_020_000L, sink.getCurrentPositionUs(false))
    }

    @Test
    fun pauseAfterEverythingPlayed_replaysNothing() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        track.playOut()
        sink.getCurrentPositionUs(false)
        sink.pause()
        assertTrue(events.none { it.startsWith("iec_keepalive_replay") })
    }

    @Test
    fun keepAliveOff_pauseReplaysNothing() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events, keepAlive = false)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 96, ptsStartUs = 0L)
        track.playHead = track.written - 2 * FRAME
        sink.getCurrentPositionUs(false)
        sink.pause()
        assertEquals(1, track.pauses)
        assertTrue(events.none { it.startsWith("iec_keepalive_replay") })
    }

    @Test
    fun ledger_markFillerMergesWithExistingRuns() {
        val ledger = IecKeepAliveLedger()
        ledger.add(100, 140)
        ledger.add(300, 320)
        ledger.markFiller(130, 200)
        ledger.markFiller(250, 310)
        assertEquals(100L, ledger.fillerBefore(250))
        assertEquals(170L, ledger.fillerFrames)
        assertEquals(100L, ledger.contentFrames(100))
        assertEquals(100L, ledger.contentFrames(200))
        assertEquals(150L, ledger.contentFrames(250))
        assertEquals(150L, ledger.contentFrames(320))
    }

    @Test
    fun seekWhilePaused_newContentStartsAfterTheFillerWithItsOwnClock() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        track.playHead = track.written - 2 * FRAME
        sink.pause()
        sink.flush()
        assertEquals(AudioSink.CURRENT_POSITION_NOT_SET.toLong(), sink.getCurrentPositionUs(false))
        repeat(6) { sink.keepAliveTick() }
        sink.play()

        val seekPts = 5_000_000L
        feed(sink, 0 until 72, ptsStartUs = seekPts)
        assertTrue(events.any { it.startsWith("iec_keepalive_hold reason=flush") })
        val newContentStart = track.writes.indexOfLast { it.filler }.let { last ->
            track.writes.take(last + 1).sumOf { it.bytes }
        }
        track.playHead = newContentStart - FRAME
        assertEquals("old tail and filler still playing", seekPts, sink.getCurrentPositionUs(false))
        track.playHead = newContentStart + 2 * FRAME
        assertEquals(seekPts + 2L * FRAME / 16L * 1_000_000L / 192_000L, sink.getCurrentPositionUs(false))
    }

    @Test
    fun seekLandingBeforeTheFirstMajorSync_clockStartsAtTheSeekPositionAndContentPlaysOnTime() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = seekedSink(track, events, seekPts = SEEK_PTS)
        val writesBeforeSeek = track.writes.size

        feedFromSeek(sink, skippedUnits = 72)
        val contentStartUs = SEEK_PTS + 72 * AU_US
        assertTrue(events.any { it.contains("anchorPts=$contentStartUs") && it.contains("leadInFrames=3") })

        val firstContent = (writesBeforeSeek until track.writes.size).first { !track.writes[it].filler }
        val contentByte = track.writes.take(firstContent).sumOf { it.bytes }
        assertTrue(
            "three lead-in frames right before the content",
            (firstContent - 3 until firstContent).all { track.writes[it].filler && track.writes[it].bytes == FRAME }
        )
        val clockStartUs = contentStartUs - 3 * 20_000L
        track.playHead = contentByte - 3 * FRAME
        clock[0] += 40_000_000L
        assertEquals("lead-in starts at the seek position", clockStartUs, sink.getCurrentPositionUs(false))
        assertTrue(kotlin.math.abs(clockStartUs - SEEK_PTS) < 10_000L)
        track.playHead = contentByte
        clock[0] += 60_000_000L
        assertEquals("content plays at its own time", contentStartUs, sink.getCurrentPositionUs(false))
    }

    @Test
    fun aDiscontinuityAfterTheReset_keepsTheSeekPositionForTheLeadIn() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = seekedSink(track, events, seekPts = SEEK_PTS, discontinuity = true)
        feedFromSeek(sink, skippedUnits = 72)
        assertTrue(events.any { it.contains("anchorPts=${SEEK_PTS + 72 * AU_US}") && it.contains("leadInFrames=3") })
    }

    @Test
    fun seekWithoutAKnownResetPosition_keepsTheOldStart() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = seekedSink(track, events, seekPts = null)
        feedFromSeek(sink, skippedUnits = 72)
        assertTrue(events.any { it.contains("leadInFrames=0 clockStartPts=${SEEK_PTS + 72 * AU_US}") })
    }

    @Test
    fun aMajorSyncTooFarPastTheSeek_getsNoLeadIn() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = seekedSink(track, events, seekPts = SEEK_PTS)
        feedFromSeek(sink, skippedUnits = 320)
        assertTrue(events.any { it.contains("leadInFrames=0 clockStartPts=${SEEK_PTS + 320 * AU_US}") })
    }

    @Test
    fun aPauseDuringTheLeadIn_resumesAtTheSamePosition() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = seekedSink(track, events, seekPts = SEEK_PTS)
        val writesBeforeSeek = track.writes.size
        feedFromSeek(sink, skippedUnits = 72)
        val firstContent = (writesBeforeSeek until track.writes.size).first { !track.writes[it].filler }
        val contentByte = track.writes.take(firstContent).sumOf { it.bytes }

        track.playHead = contentByte - 2 * FRAME
        clock[0] += 40_000_000L
        val seen = sink.getCurrentPositionUs(false)
        assertEquals(SEEK_PTS + 72 * AU_US - 2 * 20_000L, seen)
        sink.pause()
        assertTrue(events.any { it.startsWith("iec_keepalive_replay") })
        repeat(6) { sink.keepAliveTick() }
        track.playOut()
        assertEquals("the replay is filler for the clock", seen, sink.getCurrentPositionUs(false))
    }

    @Test
    fun firstStartLandingBeforeTheFirstMajorSync_clockStartsAtTheStartPosition() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        // Media3's order on a first start or a resume from a saved position: flush, position reset, then configure.
        sink.flush()
        sink.onPositionReset(SEEK_PTS)
        sink.configure(trueHdFormat(), 0, null)
        feedFromSeek(sink, skippedUnits = 72)
        val contentStartUs = SEEK_PTS + 72 * AU_US
        assertTrue(events.any { it.contains("anchorPts=$contentStartUs") && it.contains("leadInFrames=3") })

        sink.play()
        val firstContent = track.writes.indexOfFirst { !it.filler }
        assertEquals("the lead-in goes out first", 3, firstContent)
        assertTrue(track.writes.take(3).all { it.bytes == FRAME })
        val contentByte = track.writes.take(firstContent).sumOf { it.bytes }
        val clockStartUs = contentStartUs - 3 * 20_000L
        track.playHead = 0
        assertEquals("the clock starts at the start position", clockStartUs, sink.getCurrentPositionUs(false))
        assertTrue(kotlin.math.abs(clockStartUs - SEEK_PTS) < 10_000L)
        track.playHead = contentByte
        clock[0] += 60_000_000L
        assertEquals("content plays at its own time", contentStartUs, sink.getCurrentPositionUs(false))
    }

    @Test
    fun firstStartWithTheKeepAliveOff_keepsTheOldStart() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events, keepAlive = false)
        sink.flush()
        sink.onPositionReset(SEEK_PTS)
        sink.configure(trueHdFormat(), 0, null)
        feedFromSeek(sink, skippedUnits = 72)
        assertTrue(events.any { it.contains("leadInFrames=0 clockStartPts=${SEEK_PTS + 72 * AU_US}") })
    }

    @Test
    fun firstStartOnASmallBoxDeepQueue_keepsTheOldStart_likeItsSeeks() {
        val events = mutableListOf<String>()
        val sink = deepSink(mutableListOf(), events = events) { FillTrack(capacityBytes = DEEP_BYTES) }
        sink.flush()
        sink.onPositionReset(SEEK_PTS)
        sink.configure(trueHdFormat(), 0, null)
        feedFromSeek(sink, skippedUnits = 72)
        assertTrue(events.any { it.contains("leadInFrames=0 clockStartPts=${SEEK_PTS + 72 * AU_US}") })
    }

    @Test
    fun aStartPositionFromAnEarlierPlay_isGoneAfterAReset() {
        val track = HeadTrack()
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.onPositionReset(SEEK_PTS)
        sink.reset()
        sink.configure(trueHdFormat(), 0, null)
        feedFromSeek(sink, skippedUnits = 72)
        assertTrue(events.any { it.contains("leadInFrames=0 clockStartPts=${SEEK_PTS + 72 * AU_US}") })
    }

    private fun seekedSink(
        track: HeadTrack,
        events: MutableList<String>,
        seekPts: Long?,
        discontinuity: Boolean = false
    ): IecPassthroughAudioSink {
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        track.playOut()
        sink.getCurrentPositionUs(false)
        sink.pause()
        sink.flush()
        if (seekPts != null) sink.onPositionReset(seekPts)
        if (discontinuity) sink.handleDiscontinuity()
        sink.play()
        track.playOut()
        return sink
    }

    private fun feedFromSeek(sink: IecPassthroughAudioSink, skippedUnits: Int) {
        var pts = SEEK_PTS
        for (i in 0 until skippedUnits + 48) {
            val unit = TrueHdMatPackerTest.trueHdAu(frameTime = (i * 40) and 0xFFFF, major = i == skippedUnits)
            assertTrue("unit $i", sink.handleBuffer(ByteBuffer.wrap(unit), pts, 1))
            pts += AU_US
        }
    }

    @Test
    fun whilePlaying_contentStopsAtTheCapAndALowReadingWithContentWaitingAddsNoFiller() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        val capBytes = IecPassthroughAudioSink.KEEP_ALIVE_CAP_MS * 192_000L / 1000L * 16L
        var pts = 0L
        var au = 0
        var refused = false
        while (au < 400 && !refused) {
            track.playHead = au * 16
            refused = !sink.handleBuffer(ByteBuffer.wrap(TrueHdMatPackerTest.trueHdAu(au * 40, au == 0)), pts, 1)
            pts += AU_US
            au++
        }
        assertTrue("sink refuses once the queue is full", refused)
        val queued = track.written - track.playHead
        assertTrue(queued <= capBytes + 2 * FRAME)
        assertTrue(queued >= capBytes - FRAME)

        sink.keepAliveTick()
        assertFalse("enough queued, no filler", track.writes.last().filler)
        track.playHead = track.written - FRAME
        val writtenBefore = track.written
        repeat(5) { sink.keepAliveTick() }
        assertEquals("the head jumped but content is waiting", writtenBefore, track.written)
        assertEquals(0L, sink.iecFillerWhilePlaying())

        assertTrue(sink.handleBuffer(ByteBuffer.wrap(TrueHdMatPackerTest.trueHdAu((au - 1) * 40, false)), pts - AU_US, 1))
        assertTrue("the waiting content goes in", track.written > writtenBefore)
        assertTrue(track.writes.none { it.filler })
    }

    @Test
    fun whilePlaying_fillerOnlyOnceTheContentHasRunOut_andIsCounted() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        assertEquals(0L, sink.iecFillerWhilePlaying())

        track.playHead = track.written - FRAME
        val writesBefore = track.writes.size
        sink.keepAliveTick()
        assertTrue("the content ran out, filler covers the gap", track.writes.last().filler)
        assertTrue("the tick tops up with more than one MAT frame", track.writes.drop(writesBefore).count { it.filler } > 1)
        assertEquals("one tick tops up to the low-water mark and counts once", 1L, sink.iecFillerWhilePlaying())
        sink.keepAliveTick()
        assertEquals("still at the low-water mark, nothing to add", 1L, sink.iecFillerWhilePlaying())
        track.playHead = track.written - FRAME
        sink.keepAliveTick()
        assertEquals(2L, sink.iecFillerWhilePlaying())
    }

    @Test
    fun fillerAtPausesAndSeeks_isNotCountedAsPlaying() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)

        sink.pause()
        track.playOut()
        repeat(4) { sink.keepAliveTick() }
        assertTrue(track.writes.takeLast(4).all { it.filler })
        sink.play()
        repeat(2) { sink.keepAliveTick() }

        track.playOut()
        sink.flush()
        repeat(4) { sink.keepAliveTick() }
        assertTrue("seek filler still goes in while playing", track.writes.last().filler)
        assertEquals(0L, sink.iecFillerWhilePlaying())

        feed(sink, 0 until 48, ptsStartUs = 5_000_000L)
        assertFalse(track.writes.last().filler)
        assertEquals(0L, sink.iecFillerWhilePlaying())
    }

    @Test
    fun fillerWhilePlaying_isOnlyReportedWhileTheKeepAliveRuns() {
        val track = HeadTrack()
        val sink = sink(track, keepAlive = false)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        assertEquals(null, sink.iecFillerWhilePlaying())
    }

    @Test
    fun resumeWithMoreThanTheCapQueued_fillsTheTrackSoItStarts() {
        val track = FillTrack(capacityBytes = 50 * FRAME)
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        var au = 0
        while (au < 45 * 24) if (offer(sink, au)) au++
        val preRoll = track.written
        assertTrue(preRoll > 40 * FRAME && preRoll < 50 * FRAME)

        sink.play()
        repeat(20) {
            repeat(24) { if (offer(sink, au)) au++ }
            clock[0] += 50_000_000L
            track.advance(FRAME)
        }
        assertTrue("track started", track.running)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
        assertTrue(sink.isIecActive)
        repeat(60) {
            repeat(24) { if (offer(sink, au)) au++ }
            clock[0] += 20_000_000L
            track.advance(FRAME)
        }
        assertTrue(sink.isIecActive)
        assertTrue("queue back at the cap", track.written - track.head <= CAP_BYTES + FRAME)
    }

    @Test
    fun openedWhilePlaying_fillsPastTheCapSoTheTrackStarts() {
        val track = FillTrack(capacityBytes = 50 * FRAME)
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.play()
        sink.configure(trueHdFormat(), 0, null)
        var au = 0
        while (au < 60 * 24 && !track.running) {
            if (offer(sink, au)) au++
            clock[0] += 100_000L
        }
        assertTrue("track started", track.running)
        assertTrue(sink.isIecActive)
        assertTrue(events.none { it.startsWith("iec_fallback_to_raw") })
    }

    @Test
    fun aTrackThatNeverStarts_stillFallsBackAfterTheStallBudget() {
        val track = FillTrack(capacityBytes = 50 * FRAME, startsWhenFull = false)
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(trueHdFormat(), 0, null)
        var au = 0
        while (au < 45 * 24) if (offer(sink, au)) au++
        sink.play()
        var refusedAt = -1L
        while (sink.isIecActive && clock[0] < 4 * IecPassthroughAudioSink.WRITE_STALL_BUDGET_NANOS) {
            if (offer(sink, au)) au++ else if (refusedAt < 0) refusedAt = clock[0]
            clock[0] += 10_000_000L
        }
        assertEquals("buffer filled", 50 * FRAME, track.written)
        assertFalse(sink.isIecActive)
        assertTrue(refusedAt >= 0)
        assertTrue(clock[0] - refusedAt <= IecPassthroughAudioSink.WRITE_STALL_BUDGET_NANOS + 20_000_000L)
        assertTrue(events.any { it.startsWith("iec_fallback_to_raw reason=write_stall_ms=") })
    }

    @Test
    fun aHeadThatStopsMidPlay_liftsTheCapAfterTheIdleTime() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        var au = 0
        while (au < 2_000) {
            track.playHead = au * 16
            if (!offer(sink, au)) break
            au++
        }
        assertTrue("capped", au < 2_000)
        val held = track.written
        assertTrue(held - track.playHead <= CAP_BYTES + 2 * FRAME)
        clock[0] += IecPassthroughAudioSink.KEEP_ALIVE_HEAD_IDLE_NANOS - 1L
        assertFalse(offer(sink, au))
        assertEquals("still capped inside the idle time", held, track.written)
        clock[0] += 1L
        offer(sink, au)
        assertTrue("cap lifted once the head stood still", track.written > held)
    }

    @Test
    fun aVeryLongPause_resumeFillsPastTheCapAgain() {
        val track = FillTrack(capacityBytes = 50 * FRAME)
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        var au = 0
        while (au < 49 * 24) if (offer(sink, au)) au++
        sink.play()
        while (!track.running) if (offer(sink, au)) au++
        repeat(60) {
            track.advance(FRAME)
            repeat(24) { if (offer(sink, au)) au++ }
        }
        sink.pause()
        clock[0] += IecPassthroughAudioSink.KEEP_ALIVE_MAX_HOLD_NANOS
        sink.keepAliveTick()
        assertFalse("output released", track.running)
        val queuedAtRelease = track.written - track.head
        assertTrue(queuedAtRelease < 50 * FRAME)
        sink.play()
        var tries = 0
        while (!track.running && tries < 5_000) {
            if (offer(sink, au)) au++
            tries++
        }
        assertTrue("output restarted", track.running)
    }

    @Test
    fun keepAliveOff_pausesAndFlushesTheTrackAsBefore() {
        val track = HeadTrack()
        val sink = sink(track, keepAlive = false)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        assertFalse(sink.isKeepAliveActive)
        sink.pause()
        assertEquals(1, track.pauses)
        sink.flush()
        assertEquals(1, track.flushes)
        sink.keepAliveTick()
        assertTrue(track.writes.none { it.filler })
    }

    @Test
    fun dtsHd_keepsTheOldPauseAndFlush() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(dtsHdFormat(), 0, null)
        assertTrue(sink.isIecActive)
        sink.play()
        assertFalse(sink.isKeepAliveActive)
        sink.pause()
        assertEquals(1, track.pauses)
        sink.flush()
        assertEquals(1, track.flushes)
    }

    @Test
    fun silentDtsCore_framesDescribeThemselves() {
        for (core in listOf(CORE_5_1, CORE_2_0)) {
            val frame = DtsSilence.frameFor(core)!!
            assertEquals(DtsSilence.FRAME_BYTES, frame.size)
            assertEquals(core, DtsSilence.parseCore(frame))
            assertEquals(core, DtsSilence.parseCore(swapped(frame)))
        }
        assertEquals(null, DtsSilence.parseCore(ByteArray(16) { 0x5A }))
    }

    @Test
    fun silentDtsCore_onlyMatchesA48kCoreWithTheSameLayout() {
        assertEquals(null, DtsSilence.frameFor(CORE_5_1.copy(sampleRate = 44_100)))
        assertEquals(null, DtsSilence.frameFor(CORE_5_1.copy(lfe = false)))
        assertEquals(null, DtsSilence.frameFor(CORE_5_1.copy(amode = 6)))
        assertEquals(null, DtsSilence.frameFor(CORE_2_0.copy(lfe = true)))
        assertEquals(null, DtsSilence.frameFor(CORE_5_1.copy(sampleCount = 1024)))
    }

    @Test
    fun dtsHd_a44k1Core_keepsTheOldPauseAndFlush() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val sink = sink(track)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L, core = withSampleRateCode(silence51(), 8))
        assertFalse(sink.isKeepAliveActive)
        sink.pause()
        assertEquals(1, track.pauses)
    }

    @Test
    fun dtsHd_aCoreWithoutLfe_keepsTheOldPauseAndFlush() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val sink = sink(track)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L, core = withoutLfe(silence51()))
        assertFalse(sink.isKeepAliveActive)
        sink.pause()
        assertEquals(1, track.pauses)
    }

    @Test
    fun plainDts_whilePaused_silentCoreBurstsKeepTheOutputAlive() {
        val filler = ByteArray(Iec61937Packer.dtsCoreBurstBytes(DtsSilence.SAMPLE_COUNT))
        assertTrue(Iec61937Packer.packDtsCoreInto(ByteBuffer.wrap(silence51()), DtsSilence.SAMPLE_COUNT, false, filler))
        val track = HeadTrack(fillerSignature = filler)
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(plainDtsFormat(), 0, null)
        assertTrue(sink.isIecActive)
        sink.play()
        var pts = 0L
        for (i in 0 until 24) {
            val unit = silence51()
            unit[unit.size - 1] = (i + 1).toByte()
            assertTrue(sink.handleBuffer(ByteBuffer.wrap(unit), pts, 1))
            pts += DTS_AU_US
        }
        assertTrue(sink.isKeepAliveActive)
        assertTrue(events.any { it.startsWith("iec_keepalive_armed mode=DTS ") })
        sink.pause()
        assertEquals(0, track.pauses)
        track.playOut()
        sink.keepAliveTick()
        assertTrue(track.writes.last().filler)
    }

    @Test
    fun dtsHd_whilePaused_silentCoreBurstsKeepTheOutputAlive() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L)
        assertTrue(sink.isKeepAliveActive)
        assertTrue(events.any { it.startsWith("iec_keepalive_armed mode=DTS_HD") })
        val writtenBefore = track.written

        sink.pause()
        assertEquals(0, track.pauses)
        track.playOut()
        repeat(20) { sink.keepAliveTick() }
        assertTrue(track.written > writtenBefore)
        assertTrue(track.writes.drop(24).isNotEmpty())
        assertTrue(track.writes.drop(24).all { it.filler })

        sink.flush()
        assertEquals(0, track.flushes)
        sink.play()
        track.playOut()
        feedDts(sink, 24 until 30, ptsStartUs = 5_000_000L)
        assertFalse(track.writes.last().filler)
    }

    @Test
    fun dtsHd_oneTickFillsTheQueueToTheLowWaterMark() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val sink = sink(track)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L)
        sink.pause()
        track.playOut()
        sink.keepAliveTick()
        val lowWaterBytes = IecPassthroughAudioSink.KEEP_ALIVE_LOW_WATER_MS * 192_000L / 1000L * 16L
        assertTrue(track.written - track.playHead >= lowWaterBytes)
        assertTrue(track.written - track.playHead < lowWaterBytes + dtsFiller().size)
        val before = track.written
        sink.keepAliveTick()
        assertEquals(before, track.written)
    }

    @Test
    fun dtsHd_anUnderrunWhilePlaying_isCoveredBySilenceAndCountedOncePerTick() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val sink = sink(track)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L)
        assertEquals(0L, sink.iecFillerWhilePlaying())

        track.playOut()
        val writesBefore = track.writes.size
        sink.keepAliveTick()
        assertTrue(track.writes.drop(writesBefore).count { it.filler } > 1)
        assertEquals(1L, sink.iecFillerWhilePlaying())
        assertEquals(0, track.pauses)

        feedDts(sink, 24 until 30, ptsStartUs = 24 * DTS_AU_US)
        assertFalse("content follows the silence", track.writes.last().filler)
        assertEquals(1L, sink.iecFillerWhilePlaying())
    }

    @Test
    fun dtsHd_clockSkipsTheSilentCore() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val sink = sink(track)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L)
        track.playOut()
        val paused = sink.getCurrentPositionUs(false)
        sink.pause()
        repeat(20) { sink.keepAliveTick() }
        track.playOut()
        assertEquals(paused, sink.getCurrentPositionUs(false))
    }

    @Test
    fun dtsHd_withoutACoreHeader_keepsTheOldPauseAndFlush() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        var pts = 0L
        repeat(24) {
            sink.handleBuffer(ByteBuffer.wrap(ByteArray(1500) { 0x5A }), pts, 1)
            pts += DTS_AU_US
        }
        assertFalse(sink.isKeepAliveActive)
        sink.pause()
        assertEquals(1, track.pauses)
    }

    @Test
    fun dtsHd_keepAliveSwitchedOff_keepsTheOldPauseAndFlush() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val sink = sink(track, dtsKeepAlive = false)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L)
        assertFalse(sink.isKeepAliveActive)
        sink.pause()
        assertEquals(1, track.pauses)
        sink.keepAliveTick()
        assertTrue(track.writes.none { it.filler })
    }

    @Test
    fun dtsHd_onASmallBox_keepsTheOldPauseAndTheFullQueue() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val sink = deepSink(mutableListOf(), dtsKeepAlive = false) { track }
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L)
        assertFalse(sink.isKeepAliveActive)
        sink.pause()
        assertEquals(1, track.pauses)
        sink.keepAliveTick()
        assertTrue(track.writes.none { it.filler })
    }

    @Test
    fun dtsHd_pause_replaysTheUnplayedBursts() {
        val track = HeadTrack(fillerSignature = dtsFiller())
        val events = mutableListOf<String>()
        val sink = sink(track, events)
        sink.configure(dtsHdFormat(), 0, null)
        sink.play()
        feedDts(sink, 0 until 24, ptsStartUs = 0L)
        val burst = dtsFiller().size
        track.playHead = track.written - 3 * burst
        val atPause = sink.getCurrentPositionUs(false)
        sink.pause()
        assertTrue(events.any { it.startsWith("iec_keepalive_replay frames=3") })
        repeat(20) { sink.keepAliveTick() }
        track.playOut()
        assertEquals(atPause, sink.getCurrentPositionUs(false))
    }

    @Test
    fun aVeryLongPause_releasesTheOutputOnceAndResumePlaysAgain() {
        val track = HeadTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        sink.pause()
        clock[0] += IecPassthroughAudioSink.KEEP_ALIVE_MAX_HOLD_NANOS - 1L
        sink.keepAliveTick()
        assertEquals(0, track.pauses)
        clock[0] += 1L
        sink.keepAliveTick()
        assertEquals(1, track.pauses)
        val writtenAtRelease = track.written
        sink.keepAliveTick()
        assertEquals("no filler after the release", writtenAtRelease, track.written)
        val playsBefore = track.plays
        sink.play()
        assertTrue(track.plays > playsBefore)
        sink.pause()
        sink.keepAliveTick()
        assertTrue("a new pause keeps the output alive again", track.written > writtenAtRelease)
    }

    @Test
    fun aDeepQueueThatOpens_runsWithoutTheKeepAlive() {
        val asked = mutableListOf<Int>()
        val sink = deepSink(asked) { FillTrack(capacityBytes = DEEP_BYTES) }
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        assertEquals(listOf(DEEP_BYTES), asked)
        assertFalse(sink.isKeepAliveActive)
    }

    @Test
    fun aRefusedDeepQueue_reopensAtTheUsualSizeWithTheKeepAlive() {
        val asked = mutableListOf<Int>()
        val sink = deepSink(asked) { size -> if (size == DEEP_BYTES) FillTrack(capacityBytes = 61_440) else HeadTrack() }
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        assertEquals(listOf(DEEP_BYTES, 3_072_000), asked)
        assertTrue(sink.isKeepAliveActive)
    }

    @Test
    fun theDeepQueueAsksForItsFullSizeOnly_andTheStandardTrackMayStepDown() {
        val calls = mutableListOf<String>()
        val sink = IecPassthroughAudioSink(
            sink = RecordingSink(),
            trackFactory = object : IecAudioTrackFactory {
                override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int) =
                    HeadTrack()

                override fun openHbr(
                    sampleRate: Int,
                    channelCount: Int,
                    bufferSizeBytes: Int,
                    sessionId: Int,
                    trueHd: Boolean
                ): IecAudioTrack {
                    calls.add("stepped $bufferSizeBytes")
                    return HeadTrack()
                }

                override fun openHbrFullSize(
                    sampleRate: Int,
                    channelCount: Int,
                    bufferSizeBytes: Int,
                    sessionId: Int,
                    trueHd: Boolean
                ): IecAudioTrack {
                    calls.add("full $bufferSizeBytes")
                    return FillTrack(capacityBytes = 61_440)
                }

                override fun iec61937Ready(): Boolean = true
            },
            nanoTime = { clock[0] },
            keepAliveThreadEnabled = false,
            trueHdBufferTargetMs = IecStallMargin.SMALL_BOX_TRUEHD_BUFFER_MS
        )
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        assertEquals(listOf("full $DEEP_BYTES", "stepped 3072000"), calls)
        assertTrue(sink.isKeepAliveActive)
    }

    @Test
    fun aPartFullTrackAtTheEnd_isFinishedAndEndsByTime() {
        val track = FillTrack(capacityBytes = DEEP_BYTES)
        val sink = deepSink(mutableListOf()) { track }
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        feed(sink, 0 until 48, ptsStartUs = 0L)
        assertTrue(track.written in 1 until DEEP_BYTES)
        sink.playToEndOfStream()
        assertFalse(sink.isEnded)
        assertEquals(1, track.finishes)
        assertTrue(sink.hasPendingData())
        clock[0] += 2_000_000_000L
        assertFalse(sink.hasPendingData())
        assertTrue(sink.isEnded)
        assertEquals(1, track.finishes)
    }

    @Test
    fun aBoxThatStopsWith190MsQueued_runsThroughPausesOnceTheFloorIsKnown() {
        val memory = IecOutputStallWatch.LocalMemory()
        val track = NeedyTrack(needsMs = 190)
        val events = mutableListOf<String>()
        val sink = sink(track, events, stallMemory = memory)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        var au = playFor(sink, track, 0, 1_000)
        assertEquals("untouched play teaches nothing", 0L, memory.floorMs)
        val stoppedWhilePlaying = track.stoppedMs

        sink.pause()
        holdFor(sink, track, 2_000)
        assertTrue("floor ${memory.floorMs}", memory.floorMs in 200L..260L)
        assertTrue(events.any { it.startsWith("iec_output_floor ms=${memory.floorMs} playing=false") })
        assertTrue("three short stops while learning", track.stoppedMs - stoppedWhilePlaying in 600L..1_500L)

        val stopped = track.stoppedMs
        holdFor(sink, track, 20_000)
        assertEquals("the rest of the pause runs", stopped, track.stoppedMs)
        sink.play()
        au = playFor(sink, track, au, 2_000)
        sink.pause()
        holdFor(sink, track, 5_000)
        assertEquals("resume and the next pause too", stopped, track.stoppedMs)
        assertTrue(au > 0)
    }

    @Test
    fun aBoxThatNeedsMoreThanTheCap_learnsOnlyWhilePaused() {
        val memory = IecOutputStallWatch.LocalMemory()
        val track = NeedyTrack(needsMs = 290)
        val events = mutableListOf<String>()
        val sink = sink(track, events, stallMemory = memory)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        var au = playFor(sink, track, 0, 5_000)
        assertEquals("stops while playing teach nothing", 0L, memory.floorMs)
        assertTrue(events.none { it.startsWith("iec_output_floor") })

        sink.pause()
        holdFor(sink, track, 3_000)
        assertTrue("floor ${memory.floorMs}", memory.floorMs in 300L..440L)
        assertTrue(events.any { it.startsWith("iec_output_floor ms=${memory.floorMs} playing=false") })

        sink.play()
        au = playFor(sink, track, au, 2_000)
        val stopped = track.stoppedMs
        au = playFor(sink, track, au, 10_000)
        sink.pause()
        holdFor(sink, track, 5_000)
        sink.play()
        playFor(sink, track, au, 2_000)
        assertEquals("no stop after the floor", stopped, track.stoppedMs)
    }

    @Test
    fun am9_headStopsWhilePlaying_neverSetAFloor() {
        // An HDMI hand-shake or a CEC input switch: three 400 ms head stops within 4 s, mid-film.
        val memory = IecOutputStallWatch.LocalMemory()
        val track = NeedyTrack(needsMs = 0)
        val events = mutableListOf<String>()
        val sink = sink(track, events, stallMemory = memory)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        var au = playFor(sink, track, 0, 3_000)
        repeat(4) {
            track.frozen = true
            au = playFor(sink, track, au, 400)
            track.frozen = false
            au = playFor(sink, track, au, 600)
        }
        au = playFor(sink, track, au, 2_000)
        assertEquals(0L, memory.floorMs)
        assertTrue(events.none { it.startsWith("iec_output_floor") })
        sink.pause()
        var highest = 0L
        repeat(1_000) {
            clock[0] += 10_000_000L
            track.run(10)
            sink.keepAliveTick()
            if (it > 50) highest = maxOf(highest, track.queuedBytes)
        }
        assertTrue("held at the 80 ms mark, $highest", highest <= LOW_WATER_BYTES + FRAME)
        sink.play()
        playFor(sink, track, au, 3_000)
        assertTrue(track.queuedBytes <= CAP_BYTES + 2 * FRAME)
        assertEquals(0L, memory.floorMs)
    }

    @Test
    fun aFloorStaysWithItsOutput() {
        val memory = IecOutputStallWatch.LocalMemory().apply {
            floorMs = 229L
            routeKey = "type:hdmi|name:receiver"
        }
        val watch = IecOutputStallWatch(memory)
        watch.useRoute("type:hdmi|name:receiver")
        assertEquals(229L, watch.floorMs)
        watch.useRoute("type:hdmi|name:soundbar")
        assertEquals(0L, watch.floorMs)
        memory.floorMs = 229L
        watch.forget()
        assertEquals(0L, watch.floorMs)
    }

    @Test
    fun aBoxWhoseHeadKeepsMoving_keepsTodaysLevels() {
        val memory = IecOutputStallWatch.LocalMemory()
        val track = NeedyTrack(needsMs = 0)
        val events = mutableListOf<String>()
        val sink = sink(track, events, stallMemory = memory)
        sink.configure(trueHdFormat(), 0, null)
        sink.play()
        val au = playFor(sink, track, 0, 3_000)
        assertTrue("capped at 240 ms", track.queuedBytes <= CAP_BYTES + 2 * FRAME)
        sink.pause()
        var highest = 0L
        repeat(2_000) {
            clock[0] += 10_000_000L
            track.run(10)
            sink.keepAliveTick()
            if (it > 50) highest = maxOf(highest, track.queuedBytes)
        }
        assertTrue("held at the 80 ms mark, $highest", highest <= LOW_WATER_BYTES + FRAME)
        sink.play()
        playFor(sink, track, au, 3_000)
        assertTrue(track.queuedBytes <= CAP_BYTES + 2 * FRAME)
        assertEquals(0L, memory.floorMs)
        assertEquals(0L, track.stoppedMs)
        assertTrue(events.none { it.startsWith("iec_output_floor") })
        assertTrue(events.none { it.contains("floorMs=") })
    }

    private fun playFor(sink: IecPassthroughAudioSink, track: NeedyTrack, fromAu: Int, ms: Int): Int {
        var au = fromAu
        repeat(ms / 10) {
            var offered = 0
            while (offered < 400 && offer(sink, au)) {
                au++
                offered++
            }
            clock[0] += 10_000_000L
            track.run(10)
        }
        return au
    }

    private fun holdFor(sink: IecPassthroughAudioSink, track: NeedyTrack, ms: Int) {
        repeat(ms / 10) {
            clock[0] += 10_000_000L
            track.run(10)
            sink.keepAliveTick()
        }
    }

    /** An output that only takes data while at least [needsMs] of it is queued. */
    private class NeedyTrack(needsMs: Int) : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 192_000 * 16
        private val needsBytes = needsMs.toLong() * BYTES_PER_MS
        private var written = 0L
        private var head = 0L
        var stoppedMs = 0L
        var frozen = false
        val queuedBytes: Long get() = written - head

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val count = minOf(size.toLong(), bufferSizeBytes - queuedBytes).toInt()
            written += count
            return count
        }

        fun run(ms: Int) {
            repeat(ms) {
                if (!frozen && queuedBytes > 0L && queuedBytes >= needsBytes) {
                    head += minOf(BYTES_PER_MS, queuedBytes)
                } else {
                    stoppedMs++
                }
            }
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = head / frameSizeBytes
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0

        private companion object {
            const val BYTES_PER_MS = 192L * 16L
        }
    }

    private fun deepSink(
        asked: MutableList<Int>,
        dtsKeepAlive: Boolean = true,
        events: MutableList<String> = mutableListOf(),
        tracks: (Int) -> IecAudioTrack
    ): IecPassthroughAudioSink =
        IecPassthroughAudioSink(
            sink = RecordingSink(),
            onDiagnosticEvent = { events.add(it) },
            trackFactory = object : IecAudioTrackFactory {
                override fun open(
                    sampleRate: Int,
                    channelCount: Int,
                    bufferSizeBytes: Int,
                    sessionId: Int
                ): IecAudioTrack {
                    if (bufferSizeBytes > 0) asked.add(bufferSizeBytes)
                    return tracks(bufferSizeBytes)
                }
                override fun iec61937Ready(): Boolean = true
            },
            nanoTime = { clock[0] },
            keepAliveThreadEnabled = false,
            trueHdBufferTargetMs = IecStallMargin.SMALL_BOX_TRUEHD_BUFFER_MS,
            dtsKeepAliveEnabled = dtsKeepAlive
        )

    private fun sink(
        track: IecAudioTrack,
        events: MutableList<String> = mutableListOf(),
        keepAlive: Boolean = true,
        dtsKeepAlive: Boolean = true,
        stallMemory: IecOutputStallWatch.Memory = IecOutputStallWatch.LocalMemory(),
        resumeBlank: Boolean = false
    ): IecPassthroughAudioSink = IecPassthroughAudioSink(
        sink = RecordingSink(),
        trackFactory = object : IecAudioTrackFactory {
            override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int) = track
            override fun iec61937Ready(): Boolean = true
        },
        nanoTime = { clock[0] },
        onDiagnosticEvent = { events.add(it) },
        keepAliveEnabled = keepAlive,
        keepAliveThreadEnabled = false,
        dtsKeepAliveEnabled = dtsKeepAlive,
        stallMemory = stallMemory,
        trueHdResumeBlankEnabled = resumeBlank
    )

    private fun feedDts(
        sink: IecPassthroughAudioSink,
        units: IntRange,
        ptsStartUs: Long,
        core: ByteArray = silence51()
    ) {
        var pts = ptsStartUs
        for (i in units) {
            val au = core + ByteArray(64) { (i and 0x7F).toByte() }
            assertTrue("unit $i", sink.handleBuffer(ByteBuffer.wrap(au), pts, 1))
            pts += DTS_AU_US
        }
    }

    private fun dtsFiller(): ByteArray = Iec61937Packer.packDtsHd(
        silence51(),
        Iec61937Packer.dtsHdIecPeriod(8, DtsSilence.SAMPLE_COUNT)
    )

    private fun silence51(): ByteArray = DtsSilence.frameFor(CORE_5_1)!!

    private fun withSampleRateCode(frame: ByteArray, code: Int): ByteArray {
        val out = frame.copyOf()
        out[8] = ((out[8].toInt() and 0xC3) or (code shl 2)).toByte()
        return out
    }

    private fun withoutLfe(frame: ByteArray): ByteArray {
        val out = frame.copyOf()
        out[10] = (out[10].toInt() and 0xF9).toByte()
        return out
    }

    private fun swapped(frame: ByteArray): ByteArray {
        val out = frame.copyOf()
        for (i in 0 until out.size - 1 step 2) {
            val b = out[i]
            out[i] = out[i + 1]
            out[i + 1] = b
        }
        return out
    }

    private fun plainDtsFormat(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_DTS)
        .setChannelCount(6)
        .setSampleRate(48_000)
        .build()

    private fun feed(
        sink: IecPassthroughAudioSink,
        units: IntRange,
        ptsStartUs: Long,
        expectAccepted: Boolean? = true
    ) {
        var pts = ptsStartUs
        for (i in units) {
            val au = TrueHdMatPackerTest.trueHdAu(frameTime = (i * 40) and 0xFFFF, major = i == units.first)
            val accepted = sink.handleBuffer(ByteBuffer.wrap(au), pts, 1)
            if (expectAccepted != null) assertEquals("unit $i", expectAccepted, accepted)
            pts += AU_US
        }
    }

    /** One access unit, offered the way the player does it: a refused unit is offered again later. */
    private fun offer(sink: IecPassthroughAudioSink, au: Int): Boolean {
        val unit = TrueHdMatPackerTest.trueHdAu(frameTime = (au * 40) and 0xFFFF, major = au % 24 == 0)
        return sink.handleBuffer(ByteBuffer.wrap(unit), au * AU_US, 1)
    }

    private fun assertRange(data: ByteArray, offset: Int, expected: ByteArray) {
        for (i in expected.indices) assertEquals("offset ${offset + i}", expected[i], data[offset + i])
    }

    private fun trueHdFormat(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_TRUEHD)
        .setChannelCount(8)
        .setSampleRate(48_000)
        .build()

    private fun dtsHdFormat(): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_DTS_HD)
        .setChannelCount(8)
        .setSampleRate(48_000)
        .build()

    private class Write(val bytes: Int, val filler: Boolean)

    /** A track whose playback head only moves when the test says so. */
    private class HeadTrack(
        private val fillerSignature: ByteArray = Iec61937Packer.packTrueHdInPlace(TrueHdMatPacker.paddingOnlyFrame())
    ) : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 4 * 1024 * 1024
        var written: Int = 0
        var playHead: Int = 0
        var plays = 0
        var pauses = 0
        var flushes = 0
        val writes = mutableListOf<Write>()
        val contents = mutableListOf<ByteArray>()

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val filler = size == fillerSignature.size && data.contentEquals(fillerSignature)
            writes.add(Write(size, filler))
            if (!filler) contents.add(data.copyOfRange(offset, offset + size))
            written += size
            return size
        }

        fun playOut() {
            playHead = written
        }

        override fun play() {
            plays++
        }

        override fun pause() {
            pauses++
        }

        override fun flush() {
            flushes++
        }

        override fun release() = Unit
        override fun playbackHeadFrames(): Long = (playHead / frameSizeBytes).toLong()
        override fun setVolume(volume: Float) = Unit
        var underruns = 0
        override fun underrunCount(): Int = underruns
    }

    /** Takes only [allowBytes] more, then refuses; keeps every byte in order. */
    private class GateTrack : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 4 * 1024 * 1024
        var allowBytes: Int = Int.MAX_VALUE
        var playHead: Int = 0
        private val stream = java.io.ByteArrayOutputStream()
        val written: Int get() = stream.size()

        fun bytes(): ByteArray = stream.toByteArray()

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val take = minOf(size, allowBytes)
            if (take <= 0) return 0
            stream.write(data, offset, take)
            if (allowBytes != Int.MAX_VALUE) allowBytes -= take
            return take
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = (playHead / frameSizeBytes).toLong()
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0
    }

    @Test
    fun keepAliveThreadAndPlaybackThreadTogether_neverSplitABurstOrBreakTheQueues() {
        val track = ConsumingTrack()
        val sink = sink(track)
        sink.configure(trueHdFormat(), 0, null)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val ticker = Thread {
            try {
                while (!stop.get()) {
                    sink.keepAliveTick()
                    Thread.sleep(0, 200_000)
                }
            } catch (t: Throwable) {
                failure.set(t)
            }
        }
        ticker.start()
        try {
            var au = 0
            repeat(300) { round ->
                sink.play()
                repeat(48) { offer(sink, au++) }
                when (round % 3) {
                    0 -> sink.pause()
                    1 -> {
                        sink.pause()
                        sink.flush()
                        sink.onPositionReset(au * AU_US)
                    }
                    else -> sink.handleDiscontinuity()
                }
                repeat(24) { offer(sink, au++) }
            }
        } finally {
            stop.set(true)
            ticker.join(10_000L)
        }
        failure.get()?.let { throw AssertionError("keep-alive thread failed", it) }
        sink.pause()
        repeat(4) { sink.keepAliveTick() }
        assertEquals("every burst starts whole", null, track.misaligned)
        assertTrue(track.bursts > 300)
    }

    /**
     * Takes every write and plays it at once, always keeping the keep-alive's low-water amount queued; writes may come
     * from two threads. Checks each burst starts with its preamble instead of keeping the bytes.
     */
    private class ConsumingTrack : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = 4 * 1024 * 1024
        private var written = 0L
        var bursts = 0
            private set
        var misaligned: String? = null
            private set

        @Synchronized
        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            var at = 0
            while (at < size) {
                if ((written + at) % FRAME == 0L) {
                    bursts++
                    val start = offset + at
                    val ok = size - at >= 4 && data[start] == 0x72.toByte() && data[start + 1] == 0xF8.toByte() &&
                        data[start + 2] == 0x1F.toByte() && data[start + 3] == 0x4E.toByte()
                    if (!ok && misaligned == null) misaligned = "burst at byte ${written + at}"
                }
                at += minOf(size - at, (FRAME - ((written + at) % FRAME)).toInt())
            }
            written += size
            return size
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() = Unit

        @Synchronized
        override fun playbackHeadFrames(): Long =
            (written / frameSizeBytes - IecPassthroughAudioSink.KEEP_ALIVE_LOW_WATER_MS * sampleRate / 1000L).coerceAtLeast(0L)
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount(): Int = 0
    }

    private fun assertBurstsAligned(bytes: ByteArray) {
        assertEquals("ends on a burst boundary", 0, bytes.size % FRAME)
        for (base in 0 until bytes.size step FRAME) {
            assertEquals("burst at $base", 0x72.toByte(), bytes[base])
            assertEquals("burst at $base", 0xF8.toByte(), bytes[base + 1])
            assertEquals("burst at $base", 0x1F.toByte(), bytes[base + 2])
            assertEquals("burst at $base", 0x4E.toByte(), bytes[base + 3])
        }
    }

    private fun fillerAt(bytes: ByteArray, base: Int): Boolean =
        bytes.copyOfRange(base, base + FRAME)
            .contentEquals(Iec61937Packer.packTrueHdInPlace(TrueHdMatPacker.paddingOnlyFrame()))

    /** Like a platform AudioTrack: a fixed buffer, and once play() is called it only starts when that buffer is full. */
    private class FillTrack(
        private val capacityBytes: Int,
        private val startsWhenFull: Boolean = true
    ) : IecAudioTrack {
        override val sampleRate: Int = 192_000
        override val frameSizeBytes: Int = 16
        override val payload: HbrPayload = HbrPayload.IEC_BURST
        override val bufferSizeBytes: Int = capacityBytes
        var written: Int = 0
        var head: Int = 0
        var running = false
        private var playCalled = false

        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            val count = minOf(size, capacityBytes - (written - head))
            written += count
            maybeStart()
            return count
        }

        fun advance(bytes: Int) {
            if (running) head = minOf(written, head + bytes)
        }

        private fun maybeStart() {
            if (playCalled && startsWhenFull && written - head >= capacityBytes) running = true
        }

        override fun play() {
            playCalled = true
            maybeStart()
        }

        override fun pause() {
            playCalled = false
            running = false
        }

        var finishes = 0

        override fun flush() = Unit
        override fun finishStream() {
            finishes++
        }
        override fun release() = Unit
        override fun playbackHeadFrames(): Long = (head / frameSizeBytes).toLong()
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
        const val FRAME = Iec61937Packer.TRUEHD_IEC_SIZE
        const val AU_US = 833L
        const val DTS_AU_US = 10_667L
        const val SEEK_PTS = 5_000_000L
        val CORE_5_1 = DtsSilence.CoreHeader(sampleCount = 512, amode = 9, sampleRate = 48_000, lfe = true)
        val CORE_2_0 = DtsSilence.CoreHeader(sampleCount = 512, amode = 2, sampleRate = 48_000, lfe = false)
        const val DEEP_BYTES = IecStallMargin.SMALL_BOX_TRUEHD_BUFFER_MS * 192 * 16
        const val CAP_BYTES = IecPassthroughAudioSink.KEEP_ALIVE_CAP_MS * 192_000L / 1000L * 16L
        const val LOW_WATER_BYTES = IecPassthroughAudioSink.KEEP_ALIVE_LOW_WATER_MS * 192_000L / 1000L * 16L
    }
}
