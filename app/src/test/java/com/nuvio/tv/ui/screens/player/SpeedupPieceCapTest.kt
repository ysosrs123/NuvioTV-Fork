package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.ReservableLoadControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedupPieceCapTest {

    private val mb = 1024L * 1024L

    @Test
    fun `only boxes under 1_5 GB cap the pieces`() {
        assertTrue(BufferSizing.capsSpeedupPieces(904 * mb))
        assertTrue(BufferSizing.capsSpeedupPieces(1_485 * mb))
        assertFalse(BufferSizing.capsSpeedupPieces(1_536 * mb))
        assertFalse(BufferSizing.capsSpeedupPieces(1_900 * mb))
        assertFalse(BufferSizing.capsSpeedupPieces(3_900 * mb))
        assertFalse(BufferSizing.capsSpeedupPieces(0L))
    }

    @Test
    fun `the downloads and the piece behind the reader fit in the buffer`() {
        val small = ParallelRangeDataSource.pieceCapDepth(28 * mb, 8 * mb)
        assertEquals(2, small)
        assertTrue((small + 1) * 8 * mb <= 28 * mb)
        val onn = ParallelRangeDataSource.pieceCapDepth(84 * mb, 16 * mb)
        assertEquals(4, onn)
        assertTrue((onn + 1) * 16 * mb <= 84 * mb)
        assertEquals(24, ParallelRangeDataSource.pieceCapDepth(200 * mb, 8 * mb))
    }

    @Test
    fun `never fewer downloads than memory critical allows, and no cap while the buffer is unknown`() {
        assertEquals(ParallelRangeDataSource.CRITICAL_MEMORY_DEPTH, ParallelRangeDataSource.pieceCapDepth(23 * mb, 16 * mb))
        assertEquals(Int.MAX_VALUE, ParallelRangeDataSource.pieceCapDepth(0L, 8 * mb))
        assertEquals(Int.MAX_VALUE, ParallelRangeDataSource.pieceCapDepth(84 * mb, 0L))
    }

    private fun stockFilmControl(allocator: DefaultAllocator): ReservableLoadControl {
        val playerId = PlayerId("test")
        val lc = ReservableLoadControl(
            allocator = allocator,
            minBufferMs = 50_000,
            maxBufferMs = 50_000,
            bufferForPlaybackMs = 2_500,
            bufferForPlaybackAfterRebufferMs = 5_000,
            targetBufferBytes = C.LENGTH_UNSET,
            prioritizeTimeOverSizeThresholds = false,
            backBufferDurationMs = 0,
            retainBackBufferFromKeyframe = false,
        )
        lc.onPrepared(playerId)
        val params = LoadControl.Parameters(
            playerId, Timeline.EMPTY, MediaPeriodId(Any()), 0L, 0L, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET
        )
        val video = FixedTrackSelection(TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build()), 0)
        val audio = FixedTrackSelection(TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).build()), 0)
        lc.onTracksSelected(params, TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>(video, audio))
        return lc
    }

    @Test
    fun `stock buffers cap the pieces at what the buffer holds, not at the media3 target`() {
        // The 455 box: 904 MB, 8 MB pieces, stock buffer holding about 25 MB of a 138 MB target.
        val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE, 0, false)
        val lc = stockFilmControl(allocator)
        assertTrue(lc.uncappedBudgetBytes > 130 * mb)
        assertEquals(lc.uncappedBudgetBytes, pieceCapBufferBytes(lc, stock = true))
        val held = List((25 * mb / C.DEFAULT_BUFFER_SEGMENT_SIZE).toInt()) { allocator.allocate() }
        assertEquals(25 * mb, pieceCapBufferBytes(lc, stock = true))
        val depth = ParallelRangeDataSource.pieceCapDepth(pieceCapBufferBytes(lc, stock = true), 8 * mb)
        assertEquals(ParallelRangeDataSource.CRITICAL_MEMORY_DEPTH, depth)
        assertTrue((depth + 1) * 8 * mb <= 25 * mb)
        assertEquals(lc.uncappedBudgetBytes, pieceCapBufferBytes(lc, stock = false))
        held.forEach(allocator::release)
    }

    @Test
    fun `a paused film lets go of its pieces on 2 GB boxes, not on 4 GB ones`() {
        assertTrue(BufferSizing.isSmallBox(1_917 * mb))
        assertFalse(BufferSizing.isSmallBox(3_900 * mb))
    }
}
