package com.nuvio.tv.ui.screens.player

import androidx.media3.extractor.Ac3Util
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.nio.ByteBuffer

class Ac3AccessUnitsTest {

    private val counter = Ac3AccessUnits()

    private fun syncframe(sizeCode: Int = 0x24): ByteArray = frameOf(byteArrayOf(0x0B, 0x77, 0, 0, sizeCode.toByte(), 0x40))

    private fun dependentEac3(): ByteArray = frameOf(byteArrayOf(0x0B, 0x77, 0x40, 0xFF.toByte(), 0x3F, 0x80.toByte()))

    private fun frameOf(header: ByteArray): ByteArray {
        val size = Ac3Util.parseAc3SyncframeSize(header)
        return ByteArray(size).also { header.copyInto(it) }
    }

    private fun bufferOf(vararg parts: ByteArray): ByteBuffer {
        val all = parts.fold(ByteArray(0)) { acc, p -> acc + p }
        return ByteBuffer.wrap(all)
    }

    @Test
    fun threeSyncframesInOneBuffer_countAsThree() {
        assertEquals(3, counter.count(bufferOf(syncframe(), syncframe(), syncframe())))
    }

    @Test
    fun dtsHdFrameOf2048Samples_canGiveTwoSyncframes() {
        assertEquals(2, counter.count(bufferOf(syncframe(), syncframe())))
    }

    @Test
    fun singleSyncframe_countsAsOne() {
        assertEquals(1, counter.count(bufferOf(syncframe())))
    }

    @Test
    fun countingLeavesThePositionAlone() {
        val buffer = bufferOf(syncframe(), syncframe())
        assertEquals(2, counter.count(buffer))
        assertEquals(0, buffer.position())
    }

    @Test
    fun partlyConsumedBuffer_countsFromItsPosition() {
        val frame = syncframe()
        val buffer = bufferOf(frame, frame, frame)
        buffer.position(frame.size)
        assertEquals(2, counter.count(buffer))
    }

    @Test
    fun trailingBytesOrJunk_fallBackToOne() {
        assertEquals(1, counter.count(bufferOf(syncframe(), syncframe(), byteArrayOf(1, 2, 3))))
        assertEquals(1, counter.count(ByteBuffer.wrap(ByteArray(4000))))
    }

    @Test
    fun wholeFramesThenAPartialOne_countAsOne() {
        val frame = syncframe()
        assertEquals(1, counter.count(bufferOf(frame, frame, frame.copyOf(frame.size / 2))))
    }

    @Test
    fun anAc3CoreWithADependentEac3Frame_countsAsOne() {
        assertEquals(1, counter.count(bufferOf(syncframe(), dependentEac3())))
        assertEquals(1, counter.count(bufferOf(dependentEac3(), dependentEac3())))
    }

    @Test
    fun oddSizedFramesAt44kHz_areWalkedFrameByFrame() {
        val short = syncframe(0x64)
        val long = syncframe(0x65)
        assertNotEquals(short.size, long.size)
        assertEquals(3, counter.count(bufferOf(short, long, short)))
    }
}
