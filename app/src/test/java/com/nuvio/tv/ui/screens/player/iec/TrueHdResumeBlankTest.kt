package com.nuvio.tv.ui.screens.player.iec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrueHdResumeBlankTest {

    private val dataStart = TrueHdMatPacker.BURST_HEADER_SIZE + TrueHdMatPacker.MAT_START_CODE.size
    private val middlePos = 30708 + TrueHdMatPacker.BURST_HEADER_SIZE
    private val secondStart = middlePos + TrueHdMatPacker.MAT_MIDDLE_CODE.size
    private val endPos = TrueHdMatPacker.MAT_BUFFER_SIZE - TrueHdMatPacker.MAT_END_CODE.size

    private val majorAu = ByteArray(32) { 0x11 }.also {
        it[0] = 0x00
        it[1] = 0x10
        it[4] = 0xF8.toByte()
        it[5] = 0x72
        it[6] = 0x6F
        it[7] = 0xBA.toByte()
    }

    @Test
    fun blanksSplitTailAndMinorUnitsBeforeTheMajorSync_matAndIecBurst() {
        val majorOffset = dataStart + 2560
        val raw = TrueHdMatPacker.paddingOnlyFrame()
        for (i in dataStart until dataStart + 200) raw[i] = 0x5A
        for (i in dataStart + 500 until dataStart + 540) raw[i] = 0x3C
        System.arraycopy(majorAu, 0, raw, majorOffset, majorAu.size)
        raw[majorOffset + 2560] = 0x77

        val mat = ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE)
        assertTrue(TrueHdMatPacker.blankUntilMajorSync(raw, mat, iecSwapped = false))
        assertArrayEquals(
            TrueHdMatPacker.MAT_START_CODE,
            mat.copyOfRange(TrueHdMatPacker.BURST_HEADER_SIZE, dataStart)
        )
        assertTrue(mat.copyOfRange(dataStart, majorOffset).all { it == 0.toByte() })
        assertArrayEquals(majorAu, mat.copyOfRange(majorOffset, majorOffset + majorAu.size))
        assertEquals(0x77.toByte(), mat[majorOffset + 2560])

        val iec = Iec61937Packer.packTrueHd(raw)
        val out = ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE)
        assertTrue(TrueHdMatPacker.blankUntilMajorSync(iec, out, iecSwapped = true))
        assertArrayEquals(iec.copyOfRange(0, dataStart), out.copyOfRange(0, dataStart))
        assertArrayEquals(
            iec.copyOfRange(middlePos, secondStart),
            out.copyOfRange(middlePos, secondStart)
        )
        assertArrayEquals(
            iec.copyOfRange(endPos, TrueHdMatPacker.MAT_BUFFER_SIZE),
            out.copyOfRange(endPos, TrueHdMatPacker.MAT_BUFFER_SIZE)
        )
        assertTrue(out.copyOfRange(dataStart, majorOffset).all { it == 0.toByte() })
        assertArrayEquals(
            iec.copyOfRange(majorOffset, majorOffset + majorAu.size),
            out.copyOfRange(majorOffset, majorOffset + majorAu.size)
        )
    }

    @Test
    fun majorSyncAcrossTheMiddleCodeIsFound_andAFrameWithoutOneIsAllBlanked() {
        val straddle = TrueHdMatPacker.paddingOnlyFrame()
        straddle[dataStart] = 0x55
        System.arraycopy(majorAu, 0, straddle, middlePos - 4, 4)
        System.arraycopy(majorAu, 4, straddle, secondStart, majorAu.size - 4)

        val out = ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE)
        assertTrue(TrueHdMatPacker.blankUntilMajorSync(straddle, out, iecSwapped = false))
        assertTrue(out.copyOfRange(dataStart, middlePos - 4).all { it == 0.toByte() })
        assertArrayEquals(majorAu.copyOfRange(0, 4), out.copyOfRange(middlePos - 4, middlePos))
        assertArrayEquals(TrueHdMatPacker.MAT_MIDDLE_CODE, out.copyOfRange(middlePos, secondStart))
        assertArrayEquals(
            majorAu.copyOfRange(4, majorAu.size),
            out.copyOfRange(secondStart, secondStart + majorAu.size - 4)
        )

        val noMajor = TrueHdMatPacker.paddingOnlyFrame()
        noMajor[dataStart] = 0x42
        noMajor[secondStart + 100] = 0x24
        val blank = ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE)
        assertFalse(TrueHdMatPacker.blankUntilMajorSync(noMajor, blank, iecSwapped = false))
        assertArrayEquals(TrueHdMatPacker.paddingOnlyFrame(), blank)
    }

    @Test
    fun theSourceFrameIsLeftUntouched() {
        val raw = TrueHdMatPacker.paddingOnlyFrame()
        for (i in dataStart until dataStart + 64) raw[i] = 0x5A
        val before = raw.copyOf()
        TrueHdMatPacker.blankUntilMajorSync(raw, ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE), iecSwapped = false)
        assertArrayEquals(before, raw)
    }
}
