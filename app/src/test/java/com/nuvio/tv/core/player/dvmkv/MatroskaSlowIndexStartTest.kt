package com.nuvio.tv.core.player.dvmkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.util.function.LongSupplier

class MatroskaSlowIndexStartTest {

    @Test
    fun `only a jump that came back elsewhere after a long wait counts as timed out`() {
        assertTrue(MatroskaExtractor.indexJumpFailedSlowly(5_000L, 200L, 15_750L))
        assertFalse(MatroskaExtractor.indexJumpFailedSlowly(5_000L, 5_000L, 40_000L))
        assertFalse(MatroskaExtractor.indexJumpFailedSlowly(5_000L, 200L, 1_200L))
        assertFalse(MatroskaExtractor.indexJumpFailedSlowly(5_000L, 200L, 6_200L))
        // A refusal after the longest retry wait and a slow head reopen.
        assertFalse(MatroskaExtractor.indexJumpFailedSlowly(5_000L, 200L, 11_000L))
    }

    @Test
    fun `a jump given up early by the data source counts only when reading came back elsewhere`() {
        assertTrue(MatroskaExtractor.indexJumpFailed(5_000L, 200L, 5_200L, true))
        assertFalse(MatroskaExtractor.indexJumpFailed(5_000L, 5_000L, 5_200L, true))
        assertFalse(MatroskaExtractor.indexJumpFailed(5_000L, 200L, 5_200L, false))
        assertTrue(MatroskaExtractor.indexJumpFailed(5_000L, 200L, 15_750L, false))
    }

    @Test
    fun `the index jump is marked for the data source of the same thread`() {
        val file = mkv()
        val cuesAt = lastIndexOf(file, byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)).toLong()
        IndexJumpWatch.takeExpected(UNSET)
        val extractor = MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, 0, null)
        extractor.init(RecordingOutput())
        val holder = PositionHolder()
        val input = Input(file, true, 0)
        var result = Extractor.RESULT_CONTINUE
        var rounds = 0
        while (result != Extractor.RESULT_SEEK && rounds++ < 1_000) result = extractor.read(input, holder)
        assertEquals(cuesAt, holder.position)
        assertTrue(IndexJumpWatch.takeExpected(cuesAt))
        assertFalse(IndexJumpWatch.takeExpected(cuesAt))
        // An open somewhere else clears the mark without taking it.
        IndexJumpWatch.expect(cuesAt)
        assertFalse(IndexJumpWatch.takeExpected(cuesAt + 1))
        assertFalse(IndexJumpWatch.takeExpected(cuesAt))
    }

    @Test
    fun `an index jump given up early starts the film without waiting for the timeout`() {
        val run = extract(mkv(), slowJumpMs = 5_000L, jumpFails = true, cutShort = true)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertTrue(run.summary, run.tracksEnded)
        assertEquals(run.summary, 4, run.samples)
        assertEquals(run.summary, 1, run.seeks)
        assertNull(run.error)
    }

    @Test
    fun `a far end that refuses at once and is marked by the data source starts by estimate`() {
        val run = extract(mkv(), slowJumpMs = 300L, jumpFails = true, cutShort = true)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertTrue(run.summary, run.tracksEnded)
        assertEquals(run.summary, 4, run.samples)
        assertNull(run.error)
    }

    @Test
    fun `a five second failure that was not given up early is retried as before`() {
        val run = extract(mkv(), slowJumpMs = 5_000L, jumpFails = true)
        assertTrue(run.summary, run.readIndex)
    }

    @Test
    fun `an early give-up after Chapters at the end goes back to the first cluster`() {
        val run = extract(mkv(chaptersAtEnd = true), slowJumpMs = 5_000L, jumpFails = true, cutShort = true)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertEquals(run.summary, 3, run.seeks)
        assertEquals(run.summary, 4, run.samples)
        assertNull(run.error)
    }

    @Test
    fun `estimated positions spread the bytes evenly over the film`() {
        // 1,000 bytes of film per second from byte 1,000 on; nothing lands in the last ten seconds.
        assertEquals(1_000L, MatroskaExtractor.estimatedPosition(0L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(301_000L, MatroskaExtractor.estimatedPosition(300_000_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(591_000L, MatroskaExtractor.estimatedPosition(595_000_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(591_000L, MatroskaExtractor.estimatedPosition(600_000_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(591_000L, MatroskaExtractor.estimatedPosition(900_000_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(591_000L, MatroskaExtractor.lastLanding(600_000_000L, 1_000L, 601_000L))
        assertEquals(1_000L, MatroskaExtractor.lastLanding(600_000_000L, 1_000L, 1_000L))
    }

    @Test
    fun `the film's data ends at the nearest known point past the first cluster`() {
        assertEquals(9_000L, MatroskaExtractor.estimatedDataEnd(100L, 9_500L, 9_000L, 9_900L, 10_000L))
        assertEquals(9_500L, MatroskaExtractor.estimatedDataEnd(100L, 9_500L, UNSET, UNSET, 10_000L))
        assertEquals(10_000L, MatroskaExtractor.estimatedDataEnd(100L, 50L, UNSET, UNSET, 10_000L))
        assertEquals(UNSET, MatroskaExtractor.estimatedDataEnd(100L, 50L, UNSET, UNSET, UNSET))
        assertEquals(UNSET, MatroskaExtractor.estimatedDataEnd(UNSET, 9_500L, 9_000L, 9_900L, 10_000L))
    }

    @Test
    fun `a normal server reads the index as before`() {
        val run = extract(mkv())
        assertTrue(run.summary, run.readIndex)
        assertTrue(run.summary, run.tracksEnded)
        assertEquals(run.summary, 4, run.samples)
        assertNull(run.error)
    }

    @Test
    fun `an index jump that arrives late but arrives still reads the index`() {
        val file = mkv()
        val run = extract(file, slowJumpMs = 40_000L, jumpFails = false)
        assertTrue(run.summary, run.readIndex)
        assertNull(run.error)
    }

    @Test
    fun `a quick failure of the index jump is retried as before`() {
        val run = extract(mkv(), slowJumpMs = 1_000L, jumpFails = true)
        assertTrue(run.summary, run.readIndex)
    }

    @Test
    fun `a timed out index jump starts the film from where reading stopped`() {
        val run = extract(mkv(), slowJumpMs = 15_750L, jumpFails = true)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertTrue(run.seekMap!!.isSeekable)
        assertEquals(DURATION_US, run.seekMap!!.durationUs)
        assertTrue(run.summary, run.tracksEnded)
        assertTrue(run.summary, run.formats >= 2)
        // Both clusters once each: no jump back to the first one.
        assertEquals(run.summary, 4, run.samples)
        assertEquals(run.summary, 1, run.seeks)
        assertNull(run.error)
    }

    @Test
    fun `after a timed out index jump a seek lands on the next cluster`() {
        val file = mkv()
        val run = extract(file, slowJumpMs = 15_750L, jumpFails = true, seekToUs = DURATION_US / 4)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        // The estimate lands inside the first cluster, so only the second cluster's two blocks follow.
        // That cluster is 150 s past the target: one more jump, worked out from its timecode, lands on it again.
        assertEquals(run.summary, 2, run.samplesAfterSeek)
        assertEquals(run.summary, 2, run.seeks)
        assertNull(run.error)
    }

    @Test
    fun `after a timed out index jump a seek to the start lands on the first cluster`() {
        val run = extract(mkv(), slowJumpMs = 15_750L, jumpFails = true, seekToUs = 0L)
        assertEquals(run.summary, 4, run.samplesAfterSeek)
        assertEquals(run.summary, 1, run.seeks)
        assertNull(run.error)
    }

    @Test
    fun `an index jump that times out after Chapters at the end goes back to the first cluster`() {
        val run = extract(mkv(chaptersAtEnd = true), slowJumpMs = 15_750L, jumpFails = true)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertTrue(run.summary, run.tracksEnded)
        // Chapters, then the failed Cues jump, then back to the first cluster.
        assertEquals(run.summary, 3, run.seeks)
        assertEquals(run.summary, 4, run.samples)
        assertNull(run.error)
    }

    @Test
    fun `the same file with Chapters at the end reads its index on a normal server`() {
        val run = extract(mkv(chaptersAtEnd = true))
        assertTrue(run.summary, run.readIndex)
        assertEquals(run.summary, 4, run.samples)
        assertNull(run.error)
    }

    @Test
    fun `a landing far from the target is put right once from the cluster timecode`() {
        // 1,000 bytes of film per second from byte 1,000 on.
        assertEquals(UNSET, MatroskaExtractor.correctedEstimatePosition(100_000_000L, 90_000_000L, 91_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(UNSET, MatroskaExtractor.correctedEstimatePosition(100_000_000L, 150_000_000L, 151_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(101_000L, MatroskaExtractor.correctedEstimatePosition(100_000_000L, 50_000_000L, 51_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(101_000L, MatroskaExtractor.correctedEstimatePosition(100_000_000L, 300_000_000L, 301_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(1_000L, MatroskaExtractor.correctedEstimatePosition(0L, 300_000_000L, 301_000L, 600_000_000L, 1_000L, 601_000L))
        assertEquals(UNSET, MatroskaExtractor.correctedEstimatePosition(C.TIME_UNSET, 300_000_000L, 301_000L, 600_000_000L, 1_000L, 601_000L))
    }

    @Test
    fun `a seek to the very end lands before the last cluster instead of past it`() {
        // A cluster every 5 s: the landing is held about ten seconds of bytes before the end.
        val file = mkv(clusterCount = 120)
        val run = extract(file, slowJumpMs = 15_750L, jumpFails = true, seekToUs = DURATION_US)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertTrue(run.summary, run.samplesAfterSeek >= 2)
        assertNull(run.error)
    }

    @Test
    fun `a seek into the last seconds plays the last cluster`() {
        val file = mkv(clusterCount = 120)
        val run = extract(file, slowJumpMs = 15_750L, jumpFails = true, seekToUs = DURATION_US - 2_000_000L)
        assertTrue(run.summary, run.samplesAfterSeek >= 2)
        // Landing a few seconds early needs no second jump.
        assertEquals(run.summary, 1, run.seeks)
        assertNull(run.error)
    }

    private fun cutInsideCues(file: ByteArray): ByteArray =
        file.copyOf(lastIndexOf(file, byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)) + 8)

    @Test
    fun `an index cut off by the end of the file starts by estimate from the first cluster`() {
        val run = extract(cutInsideCues(mkv()))
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertTrue(run.summary, run.seekMap!!.isSeekable)
        assertTrue(run.summary, run.tracksEnded)
        assertEquals(run.summary, 4, run.samples)
        assertNull(run.error)
    }

    @Test
    fun `after a cut off index a seek lands on the next cluster`() {
        val run = extract(cutInsideCues(mkv()), seekToUs = DURATION_US / 4)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertEquals(run.summary, 2, run.samplesAfterSeek)
        assertNull(run.error)
    }

    @Test
    fun `after a cut off index a seek to the very end still plays the end of the film`() {
        val run = extract(cutInsideCues(mkv(clusterCount = 120)), seekToUs = DURATION_US)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertTrue(run.summary, run.samplesAfterSeek >= 2)
        assertNull(run.error)
    }

    @Test
    fun `an index cut inside its last cue point keeps the cue points before the cut`() {
        val file = mkv(clusterCount = 120)
        val run = extract(file.copyOf(file.size - 3))
        assertTrue(run.summary, run.readIndex)
        assertTrue(run.summary, run.tracksEnded)
        assertNull(run.error)
    }

    @Test
    fun `after an index cut inside its last cue point a seek lands on the cue point`() {
        val file = mkv(clusterCount = 120)
        val run = extract(file.copyOf(file.size - 3), seekToUs = DURATION_US / 2)
        assertTrue(run.summary, run.readIndex)
        // From the cue point at the half: the last 60 clusters of two blocks each.
        assertEquals(run.summary, 120, run.samplesAfterSeek)
        assertNull(run.error)
    }

    @Test
    fun `a seek whose first open failed still reads from the place of the seek`() {
        val file = mkv(clusterCount = 120)
        val run = extract(file, seekToUs = DURATION_US / 2, failedSeekOpens = 1)
        assertTrue(run.summary, run.readIndex)
        assertEquals(run.summary, 120, run.samplesAfterSeek)
        assertNull(run.error)
    }

    @Test
    fun `a seek whose opens fail three times still reads from the place of the seek`() {
        val file = mkv(clusterCount = 120)
        val run = extract(file, seekToUs = DURATION_US / 2, failedSeekOpens = 3)
        assertEquals(run.summary, 120, run.samplesAfterSeek)
        assertNull(run.error)
    }

    @Test
    fun `a seek by estimate whose first open failed goes to the estimated place`() {
        val file = cutInsideCues(mkv())
        val run = extract(file, seekToUs = DURATION_US / 4, failedSeekOpens = 1)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertEquals(run.summary, 2, run.samplesAfterSeek)
        assertNull(run.error)
    }

    @Test
    fun `the way back from the index is kept when its first open fails`() {
        val file = mkv()
        val normal = extract(file)
        val run = extract(file, failedReturnOpens = 1)
        assertTrue(run.summary, run.readIndex)
        assertEquals(run.summary, normal.samples, run.samples)
        assertEquals(run.summary, normal.seeks + 1, run.seeks)
        assertNull(run.error)
    }

    @Test
    fun `the way back from the index is kept when its open fails three times`() {
        val file = mkv(clusterCount = 120)
        val run = extract(file, failedReturnOpens = 3)
        assertEquals(run.summary, extract(file).samples, run.samples)
        assertNull(run.error)
    }

    @Test
    fun `the way back from a cut off index is kept when its first open fails`() {
        val file = cutInsideCues(mkv())
        val normal = extract(file)
        val run = extract(file, failedReturnOpens = 1)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertEquals(run.summary, normal.samples, run.samples)
        assertNull(run.error)
    }

    @Test
    fun `a seek right after a failed way back goes to the place of the seek`() {
        val file = mkv(clusterCount = 120)
        val run = extract(file, seekToUs = DURATION_US / 2, failedSeekOpens = 1, failedReturnOpens = 1)
        assertEquals(run.summary, 120, run.samplesAfterSeek)
        assertNull(run.error)
    }

    @Test
    fun `a loader already standing at the seek's place is not moved`() {
        val map = MatroskaExtractor.EstimatedSeekMap(600_000_000L, 1_000L, 601_000L)
        val point = map.getSeekPoints(300_000_000L).first.position
        assertEquals(UNSET, MatroskaExtractor.jumpTarget(map, point, 300_000_000L))
        assertEquals(point, MatroskaExtractor.jumpTarget(map, 200L, 300_000_000L))
        assertEquals(UNSET, MatroskaExtractor.jumpTarget(SeekMap.Unseekable(600_000_000L), 200L, 300_000_000L))
        assertEquals(UNSET, MatroskaExtractor.jumpTarget(null, 0L, 0L))
    }

    @Test
    fun `a map that answers differently the second time costs one move and no more`() {
        var asked = 0
        val learning = object : SeekMap {
            override fun isSeekable() = true
            override fun getDurationUs() = 600_000_000L
            override fun getSeekPoints(timeUs: Long) =
                SeekMap.SeekPoints(androidx.media3.extractor.SeekPoint(timeUs, 1_000L * ++asked))
        }
        val given = learning.getSeekPoints(300_000_000L).first.position
        val target = MatroskaExtractor.jumpTarget(learning, given, 300_000_000L)
        assertEquals(2_000L, target)
        // Asked once per seek: the place found then stays, so the loader is not sent on a second time.
        assertEquals(2, asked)
    }

    @Test
    fun `a seek whose first open failed is moved exactly once`() {
        val file = mkv(clusterCount = 120)
        val normal = extract(file, seekToUs = DURATION_US / 2)
        val moved = extract(file, seekToUs = DURATION_US / 2, failedSeekOpens = 1)
        assertEquals(moved.summary, normal.samplesAfterSeek, moved.samplesAfterSeek)
        assertEquals(moved.summary, normal.seeks + 1, moved.seeks)
    }

    @Test
    fun `cut-off cues are peeked only when what is there could reach nearly to the end`() {
        val tenMinutes = 600_000_000L
        assertTrue(MatroskaExtractor.cutCuesMayReachTheEnd(tenMinutes, 1_000, 900))
        assertTrue(MatroskaExtractor.cutCuesMayReachTheEnd(tenMinutes, 1_000, 800))
        assertFalse(MatroskaExtractor.cutCuesMayReachTheEnd(tenMinutes, 1_000, 700))
        assertFalse(MatroskaExtractor.cutCuesMayReachTheEnd(tenMinutes, 1_000, 8))
        assertFalse(MatroskaExtractor.cutCuesMayReachTheEnd(C.TIME_UNSET, 1_000, 999))
    }

    @Test
    fun `cut-off cues larger than the in-memory cap are read element by element as before`() {
        val file = mkv(clusterCount = 120)
        val run = extract(file.copyOf(file.size - 3), maxWholeCuesBytes = 64)
        assertTrue(run.summary, run.readIndex)
        assertNull(run.error)
    }

    @Test
    fun `with the input length unknown a cut-off index is met element by element as before`() {
        val run = extract(cutInsideCues(mkv()), lengthKnown = false)
        assertTrue(run.summary, run.seekMap is MatroskaExtractor.EstimatedSeekMap || run.seekMap?.isSeekable == false)
        assertTrue(run.summary, run.tracksEnded)
        assertNull(run.error)
    }

    // --- Extraction ------------------------------------------------------------------------------

    private class Run(
        val seekMap: SeekMap?,
        val tracksEnded: Boolean,
        val formats: Int,
        val samples: Int,
        val samplesAfterSeek: Int,
        val seeks: Int,
        val error: String?,
    ) {
        val readIndex get() = seekMap?.isSeekable == true && seekMap !is MatroskaExtractor.EstimatedSeekMap
        val summary get() = "map=${seekMap?.javaClass?.simpleName} ended=$tracksEnded formats=$formats " +
            "samples=$samples afterSeek=$samplesAfterSeek seeks=$seeks error=$error"
    }

    /**
     * Drives the extractor as the player does. When [jumpFails], opening the index position fails once
     * and the loader starts again from where the last input stopped, [slowJumpMs] later. The first
     * [failedSeekOpens] opens at the place of a seek fail in the same way, and so do the first
     * [failedReturnOpens] opens of the jump back from the index.
     */
    private fun extract(
        file: ByteArray,
        slowJumpMs: Long = 0L,
        jumpFails: Boolean = false,
        seekToUs: Long = C.TIME_UNSET,
        cutShort: Boolean = false,
        maxWholeCuesBytes: Int = MatroskaExtractor.MAX_WHOLE_CUES_BYTES,
        lengthKnown: Boolean = true,
        failedSeekOpens: Int = 0,
        failedReturnOpens: Int = 0,
    ): Run {
        IndexJumpWatch.takeExpected(UNSET)
        IndexJumpWatch.takeGaveUp(UNSET)
        val extractor = MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, 0, null)
        var now = 1_000_000L
        extractor.clockMs = LongSupplier { now }
        extractor.setMaxWholeCuesBytes(maxWholeCuesBytes)
        val output = RecordingOutput()
        extractor.init(output)
        // The last match: the SeekHead names the Cues ID too.
        val cuesAt = lastIndexOf(file, byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)).toLong()
        var input = Input(file, lengthKnown, 0)
        val holder = PositionHolder()
        var seeks = 0
        var failed = false
        var seekDone = false
        var samplesAtSeek = -1
        var opensToFail = failedSeekOpens
        var returnsToFail = failedReturnOpens
        var error: String? = null
        var rounds = 0
        try {
            while (true) {
                if (++rounds > 10_000 || seeks > 20) {
                    error = "stopped after $rounds rounds and $seeks seeks"
                    break
                }
                val result = extractor.read(input, holder)
                if (result == Extractor.RESULT_SEEK) {
                    seeks++
                    if (holder.position == cuesAt && slowJumpMs > 0 && !failed) {
                        failed = true
                        now += slowJumpMs
                        // The data source on this thread took the mark and gave the jump up early.
                        if (IndexJumpWatch.takeExpected(holder.position) && cutShort) IndexJumpWatch.gaveUp(holder.position)
                        input = if (jumpFails) Input(file, lengthKnown, input.getPosition().toInt()) else Input(file, lengthKnown, holder.position.toInt())
                    } else if (!seekDone && returnsToFail > 0 && holder.position < input.getPosition()) {
                        returnsToFail--
                        input = Input(file, lengthKnown, input.getPosition().toInt())
                    } else if (seekDone && opensToFail > 0) {
                        opensToFail--
                        input = Input(file, lengthKnown, input.getPosition().toInt())
                    } else {
                        input = Input(file, lengthKnown, holder.position.toInt())
                    }
                    continue
                }
                if (seekToUs != C.TIME_UNSET && !seekDone && output.seekMap != null && output.tracksEnded) {
                    seekDone = true
                    val point = output.seekMap!!.getSeekPoints(seekToUs).first
                    val standsAt = if (opensToFail > 0) input.getPosition() else point.position
                    if (opensToFail > 0) opensToFail--
                    extractor.seek(standsAt, seekToUs)
                    samplesAtSeek = output.samples
                    input = Input(file, lengthKnown, standsAt.toInt())
                    continue
                }
                if (result == Extractor.RESULT_END_OF_INPUT) break
            }
        } catch (e: Exception) {
            error = if (e is EOFException) "EOF" else "${e.javaClass.simpleName}: ${e.message}"
        }
        return Run(
            output.seekMap,
            output.tracksEnded,
            output.formats,
            output.samples,
            if (samplesAtSeek < 0) -1 else output.samples - samplesAtSeek,
            seeks,
            error,
        )
    }

    private class Input(private val data: ByteArray, private val lengthKnown: Boolean, start: Int) : ExtractorInput {
        private var cursor = start.toLong()
        private var peekPosition = cursor

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (cursor >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length.toLong(), data.size - cursor).toInt()
            System.arraycopy(data, cursor.toInt(), buffer, offset, n)
            cursor += n
            peekPosition = cursor
            return n
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (cursor >= data.size && allowEndOfInput) return false
            if (cursor + length > data.size) throw EOFException()
            System.arraycopy(data, cursor.toInt(), target, offset, length)
            cursor += length
            peekPosition = cursor
            return true
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            readFully(target, offset, length, false)
        }

        override fun skip(length: Int): Int {
            if (cursor >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length.toLong(), data.size - cursor).toInt()
            cursor += n
            peekPosition = cursor
            return n
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (cursor >= data.size && allowEndOfInput) return false
            if (cursor + length > data.size) throw EOFException()
            cursor += length
            peekPosition = cursor
            return true
        }

        override fun skipFully(length: Int) {
            skipFully(length, false)
        }

        override fun peek(target: ByteArray, offset: Int, length: Int): Int {
            if (peekPosition >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length.toLong(), data.size - peekPosition).toInt()
            System.arraycopy(data, peekPosition.toInt(), target, offset, n)
            peekPosition += n
            return n
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (peekPosition >= data.size && allowEndOfInput) return false
            if (peekPosition + length > data.size) throw EOFException()
            System.arraycopy(data, peekPosition.toInt(), target, offset, length)
            peekPosition += length
            return true
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int) {
            peekFully(target, offset, length, false)
        }

        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (peekPosition >= data.size && allowEndOfInput) return false
            if (peekPosition + length > data.size) throw EOFException()
            peekPosition += length
            return true
        }

        override fun advancePeekPosition(length: Int) {
            advancePeekPosition(length, false)
        }

        override fun resetPeekPosition() {
            peekPosition = cursor
        }

        override fun getPeekPosition(): Long = peekPosition

        override fun getPosition(): Long = cursor

        override fun getLength(): Long = if (lengthKnown) data.size.toLong() else C.LENGTH_UNSET.toLong()

        override fun <E : Throwable> setRetryPosition(position: Long, e: E) {
            throw e
        }
    }

    private class RecordingOutput : ExtractorOutput {
        private val tracks = HashMap<Int, RecordingTrack>()
        var seekMap: SeekMap? = null
        var tracksEnded = false
        val formats get() = tracks.values.count { it.format != null }
        val samples get() = tracks.values.sumOf { it.samples }

        override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) { RecordingTrack() }

        override fun endTracks() {
            tracksEnded = true
        }

        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }

    private class RecordingTrack : TrackOutput {
        var format: Format? = null
        var samples = 0
        private val scratch = ByteArray(4096)

        override fun format(format: Format) {
            this.format = format
        }

        @Throws(IOException::class)
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val n = input.read(scratch, 0, minOf(length, scratch.size))
            return if (n == C.RESULT_END_OF_INPUT && allowEndOfInput) C.RESULT_END_OF_INPUT else n
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            data.skipBytes(length)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            samples++
        }
    }

    // --- File ------------------------------------------------------------------------------------

    /** SeekHead, Info, Tracks, evenly spread Clusters of two blocks each, then Cues (and Chapters) at the end. */
    private fun mkv(chaptersAtEnd: Boolean = false, clusterCount: Int = 2): ByteArray {
        val header = element(0x1A45DFA3, uint(0x42F7, 1) + string(0x4282, "matroska") + uint(0x4285, 2))
        val info = element(0x1549A966, uint(0x2AD7B1, 1_000_000) + float(0x4489, DURATION_US / 1_000.0))
        val tracks = element(0x1654AE6B,
            element(0xAE, uint(0xD7, 1) + uint(0x73C5, 1) + uint(0x83, 1) + string(0x86, "V_VP9") +
                element(0xE0, uint(0xB0, 64) + uint(0xBA, 48))) +
                element(0xAE, uint(0xD7, 2) + uint(0x73C5, 2) + uint(0x83, 2) + string(0x86, "A_AC3") +
                    element(0xE1, float(0xB5, 48_000.0) + uint(0x9F, 2))))
        fun cluster(timecodeMs: Long) = element(0x1F43B675, uint(0xE7, timecodeMs) +
            element(0xA3, byteArrayOf(0x81.toByte(), 0, 0, 0x80.toByte()) + ByteArray(600) { 7 }) +
            element(0xA3, byteArrayOf(0x82.toByte(), 0, 0, 0x80.toByte()) + ByteArray(600) { 9 }))
        val clusters = (0 until clusterCount).map { cluster(it * (DURATION_US / 1_000) / clusterCount) }
        fun seek(id: ByteArray, offset: Long) = element(0x4DBB, element(0x53AB, id) + uint(0x53AC, offset, width = 8))
        fun seekHead(cuesOffset: Long, chaptersOffset: Long) = element(0x114D9B74,
            seek(byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B), cuesOffset) +
                (if (chaptersAtEnd) seek(byteArrayOf(0x10, 0x43, 0xA7.toByte(), 0x70), chaptersOffset) else ByteArray(0)))
        val headSize = seekHead(0, 0).size + info.size + tracks.size
        val firstAt = headSize.toLong()
        var clusterAt = firstAt
        var cuePoints = ByteArray(0)
        for (i in clusters.indices) {
            cuePoints += cuePoint(i * (DURATION_US / 1_000) / clusterCount, clusterAt)
            clusterAt += clusters[i].size
        }
        val cues = element(0x1C53BB6B, cuePoints)
        val chapters = if (chaptersAtEnd) {
            element(0x1043A770, element(0x45B9, element(0xB6, uint(0x91, 0) + element(0x80, string(0x85, "Start")))))
        } else {
            ByteArray(0)
        }
        val cuesOffset = clusterAt
        val body = seekHead(cuesOffset, cuesOffset + cues.size) + info + tracks +
            clusters.fold(ByteArray(0)) { all, cluster -> all + cluster } + cues + chapters
        return header + element(0x18538067, body)
    }

    private fun cuePoint(timeMs: Long, clusterPosition: Long) = element(0xBB, uint(0xB3, timeMs) +
        element(0xB7, uint(0xF7, 1) + uint(0xF1, clusterPosition)))

    private fun element(id: Int, content: ByteArray): ByteArray = idBytes(id) + sizeBytes(content.size.toLong()) + content

    private fun uint(id: Int, value: Long, width: Int = 0): ByteArray {
        val length = if (width > 0) width else maxOf(1, (64 - java.lang.Long.numberOfLeadingZeros(value) + 7) / 8)
        return element(id, ByteArray(length) { i -> (value ushr (8 * (length - 1 - i))).toByte() })
    }

    private fun float(id: Int, value: Double): ByteArray {
        val bits = java.lang.Double.doubleToLongBits(value)
        return element(id, ByteArray(8) { i -> (bits ushr (8 * (7 - i))).toByte() })
    }

    private fun string(id: Int, value: String) = element(id, value.toByteArray())

    private fun idBytes(id: Int): ByteArray {
        val length = when {
            id and 0xFF000000.toInt() != 0 -> 4
            id and 0xFF0000 != 0 -> 3
            id and 0xFF00 != 0 -> 2
            else -> 1
        }
        return ByteArray(length) { i -> (id ushr (8 * (length - 1 - i))).toByte() }
    }

    private fun sizeBytes(size: Long): ByteArray {
        var length = 1
        while (size >= (1L shl (7 * length)) - 1) length++
        val bytes = ByteArray(length) { i -> (size ushr (8 * (length - 1 - i))).toByte() }
        bytes[0] = (bytes[0].toInt() or (0x80 ushr (length - 1))).toByte()
        return bytes
    }

    private fun lastIndexOf(data: ByteArray, pattern: ByteArray): Int {
        outer@ for (i in data.size - pattern.size downTo 0) {
            for (j in pattern.indices) if (data[i + j] != pattern[j]) continue@outer
            return i
        }
        return -1
    }

    private companion object {
        const val UNSET = -1L
        const val DURATION_US = 600_000_000L
    }
}
