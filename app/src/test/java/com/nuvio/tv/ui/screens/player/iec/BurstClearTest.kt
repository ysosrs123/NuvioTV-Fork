package com.nuvio.tv.ui.screens.player.iec

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random

class BurstClearTest {

    private val random = Random(20261223L)

    /** A cleared buffer holds what the shared zeros hold, so any write into them shows here. */
    @After
    fun sharedZerosAreStillZero() {
        val probe = dirty(BurstClear.CHUNK_BYTES)
        BurstClear.clear(probe)
        assertArrayEquals(ByteArray(probe.size), probe)
    }

    @Test
    fun clear_zeroesEverySizeCompletely() {
        val chunk = BurstClear.CHUNK_BYTES
        for (size in intArrayOf(0, 1, 7, 2048, chunk - 1, chunk, chunk + 1, 65536, 2 * chunk, 2 * chunk + 3, 262144)) {
            val buffer = dirty(size)
            BurstClear.clear(buffer)
            assertArrayEquals("size=$size", ByteArray(size), buffer)
        }
    }

    @Test
    fun clearedBuffersAreIndependent() {
        val first = dirty(BurstClear.CHUNK_BYTES)
        BurstClear.clear(first)
        first.fill(0x5A)
        val second = dirty(BurstClear.CHUNK_BYTES)
        BurstClear.clear(second)
        assertArrayEquals(ByteArray(second.size), second)
    }

    @Test
    fun dtsHd_dirtyBufferMatchesAFreshOne() {
        for (period in intArrayOf(512, 2048, 8192, 16384, 32768)) {
            for (size in intArrayOf(1, 100, 513, Iec61937Packer.dtsHdMaxAccessUnitBytes(period))) {
                val unit = payload(size)
                assertSameBurst("period=$period size=$size", period shl 2) {
                    Iec61937Packer.packDtsHdInto(ByteBuffer.wrap(unit), period, it)
                }
            }
        }
    }

    @Test
    fun dtsCore_dirtyBufferMatchesAFreshOne() {
        for (samples in intArrayOf(512, 1024, 2048)) {
            val burst = samples shl 2
            for (size in intArrayOf(96, 1005, burst - Iec61937Packer.DATA_OFFSET, burst)) {
                val frame = payload(size)
                for (littleEndian in booleanArrayOf(false, true)) {
                    assertSameBurst("samples=$samples size=$size littleEndian=$littleEndian", burst) {
                        assertTrue(Iec61937Packer.packDtsCoreInto(ByteBuffer.wrap(frame), samples, littleEndian, it))
                    }
                }
            }
        }
    }

    @Test
    fun dolbyDigital_dirtyBufferMatchesAFreshOne() {
        for (size in intArrayOf(1, 768, 1793, 2560)) {
            val frame = payload(size)
            assertSameBurst("size=$size", Iec61937Packer.AC3_BURST_BYTES) {
                assertTrue(Iec61937Packer.packAc3Into(frame, 0, size, 0, it))
            }
        }
    }

    @Test
    fun dolbyDigitalPlus_dirtyBufferMatchesAFreshOne() {
        for (size in intArrayOf(1, 1536, 3073, Iec61937Packer.EAC3_BURST_BYTES - Iec61937Packer.DATA_OFFSET)) {
            val frame = payload(size)
            assertSameBurst("size=$size", Iec61937Packer.EAC3_BURST_BYTES) {
                assertTrue(Iec61937Packer.packEac3Into(frame, 0, size, it))
            }
        }
    }

    @Test
    fun pause_dirtyBufferMatchesAFreshOne() {
        for (size in intArrayOf(4, 12, 64, 2048, 24576, Iec61937Packer.TRUEHD_IEC_SIZE, 65536)) {
            assertSameBurst("size=$size", size) { Iec61937Packer.packPauseInto(it, 1024) }
        }
    }

    @Test
    fun trueHd_dirtyRecycledFramesMatchFreshOnes() {
        val fresh = packTrueHd(recycle = false)
        val recycled = packTrueHd(recycle = true)
        assertTrue("expected several frames, got ${fresh.size}", fresh.size >= 3)
        assertEquals(fresh.size, recycled.size)
        for (i in fresh.indices) assertArrayEquals("frame $i", fresh[i], recycled[i])
    }

    private fun packTrueHd(recycle: Boolean): List<ByteArray> {
        val packer = TrueHdMatPacker()
        val frames = ArrayList<ByteArray>()
        // Larger than the pool holds, so that every frame of the recycling run starts out dirty.
        if (recycle) repeat(16) { packer.recycleFrame(dirty(TrueHdMatPacker.MAT_BUFFER_SIZE)) }
        for (i in 0 until 240) {
            packer.packAccessUnit(accessUnit(frameTime = (i * 40) and 0xFFFF, major = i % 24 == 0))
            while (packer.hasFrame()) {
                val frame = Iec61937Packer.packTrueHdInPlace(packer.pollFrame()!!)
                frames.add(frame.copyOf())
                if (recycle) {
                    frame.fill(0x5A)
                    packer.recycleFrame(frame)
                }
            }
        }
        return frames
    }

    private fun accessUnit(frameTime: Int, major: Boolean): ByteArray {
        val unit = ByteArray(400) { (it * 13 + frameTime).toByte() }
        unit[0] = 0
        unit[1] = (unit.size / 2).toByte()
        unit[2] = (frameTime shr 8).toByte()
        unit[3] = frameTime.toByte()
        unit.fill(0, 4, 40)
        if (major) {
            unit[4] = 0xF8.toByte()
            unit[5] = 0x72
            unit[6] = 0x6F
            unit[7] = 0xBA.toByte()
        }
        return unit
    }

    private fun assertSameBurst(where: String, size: Int, pack: (ByteArray) -> Unit) {
        val fresh = ByteArray(size).also(pack)
        val reused = dirty(size).also(pack)
        assertArrayEquals(where, fresh, reused)
    }

    private fun payload(size: Int): ByteArray = ByteArray(size).also { random.nextBytes(it) }

    private fun dirty(size: Int): ByteArray = ByteArray(size) { 0x5A }
}
