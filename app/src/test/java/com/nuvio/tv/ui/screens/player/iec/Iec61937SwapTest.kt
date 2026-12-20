package com.nuvio.tv.ui.screens.player.iec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.random.Random

class Iec61937SwapTest {

    @Test
    fun trueHdFrame_payloadIsEveryPairSwapped_andNothingElseMoves() {
        val random = Random(7)
        repeat(5) {
            val original = random.nextBytes(Iec61937Packer.TRUEHD_IEC_SIZE)
            val packed = Iec61937Packer.packTrueHdInPlace(original.copyOf())
            val expected = pairSwapped(original, Iec61937Packer.DATA_OFFSET, original.size)
            assertArrayEquals(
                expected.copyOfRange(Iec61937Packer.DATA_OFFSET, expected.size),
                packed.copyOfRange(Iec61937Packer.DATA_OFFSET, packed.size)
            )
        }
    }

    @Test
    fun bigEndianDtsCore_ofEveryLength_isSwappedPairByPair_includingAnOddLastByte() {
        val random = Random(11)
        val burst = Iec61937Packer.dtsCoreBurstBytes(512)
        for (size in listOf(96, 97, 100, 103, 1001, 1006, 1015, burst - Iec61937Packer.DATA_OFFSET - 1)) {
            val frame = random.nextBytes(size)
            val out = ByteArray(burst)
            assertTrue(Iec61937Packer.packDtsCoreInto(ByteBuffer.wrap(frame), 512, littleEndian = false, out = out))
            val start = Iec61937Packer.DATA_OFFSET
            val padded = ByteArray(burst).also { System.arraycopy(frame, 0, it, start, size) }
            val expected = pairSwapped(padded, start, start + size + (size and 1))
            assertArrayEquals("size $size", expected.copyOfRange(start, burst), out.copyOfRange(start, burst))
        }
    }

    @Test
    fun littleEndianDtsCore_isLeftAsItIs() {
        val frame = Random(3).nextBytes(1001)
        val out = ByteArray(Iec61937Packer.dtsCoreBurstBytes(512))
        assertTrue(Iec61937Packer.packDtsCoreInto(ByteBuffer.wrap(frame), 512, littleEndian = true, out = out))
        assertArrayEquals(frame, out.copyOfRange(Iec61937Packer.DATA_OFFSET, Iec61937Packer.DATA_OFFSET + frame.size))
    }

    private fun pairSwapped(data: ByteArray, from: Int, until: Int): ByteArray {
        val out = data.copyOf()
        var i = from
        while (i + 1 < until) {
            out[i] = data[i + 1]
            out[i + 1] = data[i]
            i += 2
        }
        return out
    }
}
