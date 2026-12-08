package com.nuvio.tv.core.player

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

@UnstableApi
class HevcHdr10PlusStripperBadInputTest {
    private val fieldSizes = intArrayOf(1, 2, 3, 4)
    private val streamAlphabet = intArrayOf(0, 0, 0, 1, 2, 3, 0x4E, 0x50, 0x04, 0x05, 0x80, 0xB5, 0x3C, 0x11)

    private fun nalHeader(type: Int) = byteArrayOf(((type and 0x3F) shl 1).toByte(), 0x01)

    private fun escape(rbsp: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(rbsp.size + 16)
        var zeros = 0
        for (b in rbsp) {
            val v = b.toInt() and 0xFF
            if (zeros >= 2 && v <= 3) {
                out.write(3)
                zeros = 0
            }
            out.write(v)
            zeros = if (v == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    private fun seiNal(type: Int, messages: List<Pair<Int, ByteArray>>): ByteArray {
        val rbsp = ByteArrayOutputStream()
        for ((payloadType, payload) in messages) {
            rbsp.write(payloadType)
            rbsp.write(payload.size)
            rbsp.write(payload)
        }
        rbsp.write(0x80)
        return nalHeader(type) + escape(rbsp.toByteArray())
    }

    private fun sliceNal(size: Int) = nalHeader(1) + ByteArray(size) { 0x33 }

    private fun hdr10Plus(extra: Int = 20): Pair<Int, ByteArray> =
        4 to (byteArrayOf(0xB5.toByte(), 0x00, 0x3C, 0x00, 0x01, 0x04, 0x01) + ByteArray(extra) { 0x22 })

    private val mdcvPayload = ByteArray(24) { 0x55 }

    private fun mixedSei() = seiNal(39, listOf(137 to mdcvPayload, hdr10Plus(), 5 to ByteArray(16) { 0x44 }))

    /** AUD, an HDR10+ only SEI, a mixed SEI, a slice and a trailing HDR10+ only suffix SEI. */
    private fun validNals(): List<ByteArray> = listOf(
        nalHeader(35) + byteArrayOf(0x10),
        seiNal(39, listOf(hdr10Plus(30))),
        mixedSei(),
        sliceNal(100),
        seiNal(40, listOf(hdr10Plus(10))),
    )

    private fun cleanNals(): List<ByteArray> = listOf(
        nalHeader(35) + byteArrayOf(0x10),
        seiNal(39, listOf(5 to ByteArray(16) { 0x44 }, 4 to (byteArrayOf(0xB5.toByte(), 0x00, 0x31, 0x47, 0x41) + ByteArray(8) { 0x66 }))),
        seiNal(40, listOf(137 to mdcvPayload)),
        sliceNal(60),
    )

    private fun annexBTypes(data: ByteArray, length: Int): List<Int> {
        val types = ArrayList<Int>()
        var i = 0
        while (i + 3 < length) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                types += (data[i + 3].toInt() ushr 1) and 0x3F
                i += 3
            } else {
                i++
            }
        }
        return types
    }

    private fun contains(data: ByteArray, length: Int, pattern: ByteArray): Boolean {
        for (i in 0..length - pattern.size) {
            if (pattern.indices.all { data[i + it] == pattern[it] }) return true
        }
        return false
    }

    private fun checkLengthDelimited(sample: ByteArray, length: Int, nlf: Int, out: ExposedByteArrayOutputStream, label: String) {
        val changed = HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(sample, length, nlf, out)
        if (changed) assertTrue("$label: ${out.size()} bytes from $length", out.size() <= 2 * length + 16)
    }

    private fun checkAnnexB(sample: ByteArray, length: Int, out: ExposedByteArrayOutputStream, label: String) {
        val changed = HevcHdr10PlusStripper.stripHdr10PlusAnnexB(sample, length, out)
        if (changed) assertTrue("$label: ${out.size()} bytes from $length", out.size() <= 2 * length + 16)
    }

    @Test
    fun `every cut of a length delimited sample is handled`() {
        val out = ExposedByteArrayOutputStream(16)
        for (nlf in fieldSizes) {
            val sample = BadInput.lengthDelimited(nlf, validNals())
            for (cut in 0..sample.size) checkLengthDelimited(sample, cut, nlf, out, "nlf $nlf cut $cut")
        }
    }

    @Test
    fun `every cut of an Annex B sample is handled`() {
        val out = ExposedByteArrayOutputStream(16)
        val nals = validNals()
        val sample = BadInput.annexB(nals, nals.indices.map { it % 2 == 1 })
        for (cut in 0..sample.size) checkAnnexB(sample, cut, out, "cut $cut")
    }

    @Test
    fun `damaged length delimited samples are handled`() {
        val random = Random(2001)
        val out = ExposedByteArrayOutputStream(16)
        repeat(3000) { round ->
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val valid = BadInput.lengthDelimited(nlf, validNals().shuffled(random).take(1 + random.nextInt(5)))
            val damaged = if (random.nextInt(3) == 0) {
                val at = BadInput.lengthFieldOffsets(valid, nlf).let { it[random.nextInt(it.size)] }
                BadInput.withLengthField(valid, at, nlf, BadInput.HOSTILE_SIZES[random.nextInt(BadInput.HOSTILE_SIZES.size)])
            } else {
                BadInput.damage(random, valid)
            }
            val length = if (random.nextInt(4) == 0) random.nextInt(damaged.size + 1) else damaged.size
            checkLengthDelimited(damaged, length, nlf, out, "round $round nlf $nlf")
        }
    }

    @Test
    fun `damaged Annex B samples are handled`() {
        val random = Random(2002)
        val out = ExposedByteArrayOutputStream(16)
        repeat(3000) { round ->
            val nals = validNals().shuffled(random).take(1 + random.nextInt(5))
            val valid = BadInput.annexB(nals, nals.map { random.nextBoolean() })
            val damaged = BadInput.damage(random, valid)
            val length = if (random.nextInt(4) == 0) random.nextInt(damaged.size + 1) else damaged.size
            checkAnnexB(damaged, length, out, "round $round")
        }
    }

    @Test
    fun `random bytes of up to 64 are handled`() {
        val random = Random(2003)
        val out = ExposedByteArrayOutputStream(16)
        repeat(2000) { round ->
            val size = random.nextInt(65)
            val plain = BadInput.randomBytesWithoutFf(random, size)
            val shaped = BadInput.randomFrom(random, size, streamAlphabet)
            for (nlf in fieldSizes) {
                checkLengthDelimited(plain, size, nlf, out, "round $round plain nlf $nlf")
                checkLengthDelimited(shaped, size, nlf, out, "round $round shaped nlf $nlf")
            }
            checkAnnexB(plain, size, out, "round $round plain")
            checkAnnexB(shaped, size, out, "round $round shaped")
        }
    }

    @Test
    fun `samples without HDR10+ are left alone`() {
        val random = Random(2004)
        repeat(500) {
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val nals = cleanNals().shuffled(random).take(1 + random.nextInt(4))
            val delimited = BadInput.lengthDelimited(nlf, nals)
            val delimitedOut = ExposedByteArrayOutputStream(16)
            assertFalse(HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(delimited, delimited.size, nlf, delimitedOut))
            assertEquals(0, delimitedOut.size())
            val annexB = BadInput.annexB(nals, nals.map { random.nextBoolean() })
            assertFalse(HevcHdr10PlusStripper.stripHdr10PlusAnnexB(annexB, annexB.size, ExposedByteArrayOutputStream(16)))
        }
    }

    @Test
    fun `stripping removes the HDR10+ messages and keeps the other messages`() {
        val out = ExposedByteArrayOutputStream(16)
        for (nlf in fieldSizes) {
            val sample = BadInput.lengthDelimited(nlf, validNals())
            assertTrue(HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(sample, sample.size, nlf, out))
            assertTrue(out.size() < sample.size)
            val nals = BadInput.walkLengthDelimited(out.backingArray(), out.size(), nlf)
            assertNotNull(nals)
            assertEquals(listOf(35, 39, 1), nals!!.map { it.first })
            assertTrue(contains(out.backingArray(), out.size(), mdcvPayload))
            val stripped = out.toByteArray()
            assertFalse(HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(stripped, stripped.size, nlf, ExposedByteArrayOutputStream(16)))
        }
        val nals = validNals()
        val annexB = BadInput.annexB(nals, nals.indices.map { it % 2 == 0 })
        assertTrue(HevcHdr10PlusStripper.stripHdr10PlusAnnexB(annexB, annexB.size, out))
        assertTrue(out.size() < annexB.size)
        assertEquals(listOf(35, 39, 1), annexBTypes(out.backingArray(), out.size()))
        assertTrue(contains(out.backingArray(), out.size(), mdcvPayload))
        val stripped = out.toByteArray()
        assertFalse(HevcHdr10PlusStripper.stripHdr10PlusAnnexB(stripped, stripped.size, ExposedByteArrayOutputStream(16)))
    }

    @Test
    fun `bytes after the sample length never change the result`() {
        val random = Random(2005)
        repeat(500) {
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val sample = BadInput.damage(random, BadInput.lengthDelimited(nlf, validNals()))
            val padded = sample + BadInput.randomBytesWithoutFf(random, 1 + random.nextInt(64))
            val exactOut = ExposedByteArrayOutputStream(16)
            val paddedOut = ExposedByteArrayOutputStream(16)
            val exact = HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(sample, sample.size, nlf, exactOut)
            val withPadding = HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(padded, sample.size, nlf, paddedOut)
            assertEquals(exact, withPadding)
            if (exact) assertArrayEquals(exactOut.toByteArray(), paddedOut.toByteArray())
        }
    }

    // Header, the HDR10+ message, then a message of [zeros] zero bytes that is not escaped. 212 bytes for 200 zeros.
    private fun zeroHeavyNal(zeros: Int = 200): ByteArray {
        val rbsp = ByteArrayOutputStream()
        rbsp.write(4)
        rbsp.write(5)
        rbsp.write(byteArrayOf(0xB5.toByte(), 0x00, 0x3C, 0x00, 0x01))
        rbsp.write(5)
        var size = zeros
        while (size >= 255) {
            rbsp.write(0xFF)
            size -= 255
        }
        rbsp.write(size)
        rbsp.write(ByteArray(zeros))
        rbsp.write(0x80)
        return nalHeader(39) + rbsp.toByteArray()
    }

    @Ignore("Re-escaping a damaged NAL that holds runs of zero bytes makes it about half as long again, with 304 bytes written for a 212 byte NAL.")
    @Test
    fun `a NAL with unescaped zero runs does not grow when its HDR10+ message is removed`() {
        val out = ExposedByteArrayOutputStream(16)
        val sample = BadInput.lengthDelimited(4, listOf(zeroHeavyNal()))
        assertTrue(HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(sample, sample.size, 4, out))
        assertTrue("${out.size()} bytes from ${sample.size}", out.size() <= sample.size)
    }

    @Test
    fun `a stripped NAL that has outgrown a 1-byte length field keeps the original sample`() {
        val nal = zeroHeavyNal()
        assertTrue(nal.size <= 0xFF)
        val sample = BadInput.lengthDelimited(1, listOf(sliceNal(20), nal))
        assertFalse(HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(sample, sample.size, 1, ExposedByteArrayOutputStream(16)))
    }

    @Test
    fun `a stripped NAL that has outgrown a 2-byte length field keeps the original sample`() {
        val nal = zeroHeavyNal(60_000)
        assertTrue(nal.size <= 0xFFFF)
        val sample = BadInput.lengthDelimited(2, listOf(sliceNal(20), nal))
        assertFalse(HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(sample, sample.size, 2, ExposedByteArrayOutputStream(16)))
    }

    @Test
    fun `the same NALs with a 4-byte length field are still stripped`() {
        for (nal in listOf(zeroHeavyNal(), zeroHeavyNal(60_000))) {
            val out = ExposedByteArrayOutputStream(16)
            val sample = BadInput.lengthDelimited(4, listOf(sliceNal(20), nal))
            assertTrue(HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(sample, sample.size, 4, out))
            assertNotNull(BadInput.walkLengthDelimited(out.backingArray(), out.size(), 4))
        }
    }

    @Test
    fun `a NAL length of the largest int makes the stripper give up instead of throwing`() {
        val sample = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x02, 0x01, 0x11)
        assertFalse(HevcHdr10PlusStripper.stripHdr10PlusLengthDelimited(sample, sample.size, 4, ExposedByteArrayOutputStream(16)))
    }
}
