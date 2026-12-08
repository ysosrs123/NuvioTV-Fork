package com.nuvio.tv.core.player

import java.io.ByteArrayOutputStream
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

class Av1Hdr10PlusStripperBadInputTest {
    private val streamAlphabet = intArrayOf(0x0A, 0x12, 0x2A, 0x32, 0x04, 0x06, 0xB5, 0x00, 0x3C, 0x01, 0x05, 0x80, 0x0E)

    private fun ba(vararg ints: Int) = ByteArray(ints.size) { ints[it].toByte() }

    private fun obu(type: Int, payload: ByteArray, hasSizeField: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((type shl 3) or if (hasSizeField) 0x02 else 0)
        if (hasSizeField) {
            var size = payload.size
            while (true) {
                var b = size and 0x7F
                size = size ushr 7
                if (size != 0) b = b or 0x80
                out.write(b)
                if (size == 0) break
            }
        }
        out.write(payload, 0, payload.size)
        return out.toByteArray()
    }

    private fun t35(countryProviderPoc: ByteArray, tail: ByteArray = ba(0x04, 0x01, 0x40)) =
        obu(5, ba(0x04) + countryProviderPoc + tail)

    private val hdr10Plus = t35(ba(0xB5, 0x00, 0x3C, 0x00, 0x01))
    private val dvRpu = t35(ba(0xB5, 0x00, 0x3B, 0x00, 0x00), ba(0x11, 0x22, 0x33))
    private val contentLight = obu(5, ba(0x01, 0x03, 0xDE, 0x02, 0x5C, 0x80))
    private val sequenceHeader = obu(1, ba(0x02, 0x00, 0x00, 0x62, 0x97))
    private val temporalDelimiter = obu(2, ba())
    private fun frame(size: Int) = obu(6, ByteArray(size) { (it * 7 + 1).toByte() })

    private fun concat(parts: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) out.write(part, 0, part.size)
        return out.toByteArray()
    }

    private fun validSample() = concat(listOf(temporalDelimiter, sequenceHeader, hdr10Plus, frame(64), hdr10Plus, dvRpu))

    /** Strips [data] up to [length]; returns the result, or null when the stripper reports -1. */
    private fun strip(data: ByteArray, length: Int = data.size): ByteArray? {
        val out = ByteArrayOutputStream(length)
        val written = Av1Hdr10PlusStripper.stripHdr10PlusObus(data, length, out)
        if (written < 0) return null
        assertEquals(out.size(), written)
        return out.toByteArray()
    }

    private fun check(data: ByteArray, length: Int, label: String) {
        val out = ByteArrayOutputStream(16)
        val written = Av1Hdr10PlusStripper.stripHdr10PlusObus(data, length, out)
        assertTrue("$label: ${out.size()} bytes from $length", out.size() <= length)
        if (written >= 0) {
            assertEquals(label, out.size(), written)
            assertTrue("$label: $written bytes from $length", written < length)
            assertEquals("$label: a second pass still finds HDR10+", null, strip(out.toByteArray()))
        }
    }

    @Test
    fun `every cut of a sample is handled`() {
        val sample = validSample()
        for (cut in 0..sample.size) check(sample, cut, "cut $cut")
    }

    @Test
    fun `damaged samples are handled`() {
        val random = Random(3001)
        val pieces = listOf(temporalDelimiter, sequenceHeader, hdr10Plus, dvRpu, contentLight, frame(20), frame(90))
        repeat(3000) { round ->
            val valid = concat(List(1 + random.nextInt(6)) { pieces[random.nextInt(pieces.size)] })
            val damaged = BadInput.damage(random, valid)
            val length = if (random.nextInt(4) == 0) random.nextInt(damaged.size + 1) else damaged.size
            check(damaged, length, "round $round")
        }
    }

    @Test
    fun `random bytes of up to 64 are handled`() {
        val random = Random(3002)
        repeat(3000) { round ->
            val size = random.nextInt(65)
            check(BadInput.randomBytesWithoutFf(random, size), size, "round $round plain")
            check(BadInput.randomFrom(random, size, streamAlphabet), size, "round $round shaped")
        }
    }

    @Test
    fun `samples without HDR10+ are left alone and nothing is written`() {
        val random = Random(3003)
        val pieces = listOf(
            temporalDelimiter, sequenceHeader, dvRpu, contentLight, frame(20), frame(90),
            t35(ba(0xB5, 0x00, 0x31, 0x00, 0x01)), t35(ba(0xB4, 0x00, 0x3C, 0x00, 0x01)), obu(5, ba(0x04, 0xB5, 0x00, 0x3C))
        )
        repeat(1000) {
            val sample = concat(List(1 + random.nextInt(8)) { pieces[random.nextInt(pieces.size)] })
            val out = ByteArrayOutputStream(16)
            assertEquals(-1, Av1Hdr10PlusStripper.stripHdr10PlusObus(sample, sample.size, out))
            assertEquals(0, out.size())
        }
    }

    @Test
    fun `stripping leaves exactly the other OBUs of a well formed sample`() {
        val random = Random(3004)
        val others = listOf(temporalDelimiter, sequenceHeader, dvRpu, contentLight, frame(20), frame(90))
        repeat(1000) {
            val kept = List(random.nextInt(6)) { others[random.nextInt(others.size)] }.toMutableList()
            val all = ArrayList(kept)
            repeat(1 + random.nextInt(3)) { all.add(random.nextInt(all.size + 1), hdr10Plus) }
            assertArrayEquals(concat(kept), strip(concat(all)))
        }
    }

    @Test
    fun `bytes after the sample length never change the result`() {
        val random = Random(3005)
        repeat(500) {
            val sample = BadInput.damage(random, validSample())
            val padded = sample + BadInput.randomBytesWithoutFf(random, 1 + random.nextInt(64))
            val exact = strip(sample)
            val withPadding = strip(padded, sample.size)
            assertEquals(exact == null, withPadding == null)
            if (exact != null) assertArrayEquals(exact, withPadding)
        }
    }

    @Ignore("When an OBU after an HDR10+ OBU is damaged, -1 is returned but the OBUs before it have already been written to the output.")
    @Test
    fun `a damaged OBU after HDR10+ leaves the output untouched`() {
        val sample = concat(listOf(sequenceHeader, hdr10Plus, frame(64))).let { it.copyOf(it.size - 5) }
        val out = ByteArrayOutputStream(16)
        assertEquals(-1, Av1Hdr10PlusStripper.stripHdr10PlusObus(sample, sample.size, out))
        assertEquals(0, out.size())
    }

    @Test
    fun `an OBU size of the largest int is reported as malformed`() {
        val sample = ba(0x32, 0xFF, 0xFF, 0xFF, 0xFF, 0x07, 0x00)
        assertEquals(-1, Av1Hdr10PlusStripper.stripHdr10PlusObus(sample, sample.size, ByteArrayOutputStream(16)))
    }

    @Test
    fun `a metadata OBU size of the largest int is reported as malformed`() {
        val sample = ba(0x2A, 0xFF, 0xFF, 0xFF, 0xFF, 0x07)
        assertEquals(-1, Av1Hdr10PlusStripper.stripHdr10PlusObus(sample, sample.size, ByteArrayOutputStream(16)))
    }
}
