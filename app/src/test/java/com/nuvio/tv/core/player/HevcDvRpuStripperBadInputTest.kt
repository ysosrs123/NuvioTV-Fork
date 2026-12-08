package com.nuvio.tv.core.player

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

@UnstableApi
class HevcDvRpuStripperBadInputTest {
    private val fieldSizes = intArrayOf(1, 2, 3, 4)
    private val streamAlphabet = intArrayOf(0, 0, 0, 1, 2, 3, 0x7C, 0x7E, 0x11, 0x80)

    private fun dvNals(): List<ByteArray> = listOf(
        BadInput.hevcNal(35, payloadSize = 1),
        BadInput.hevcNal(33, payloadSize = 12),
        BadInput.hevcNal(39, payloadSize = 9),
        BadInput.hevcNal(1, payloadSize = 30),
        BadInput.hevcNal(63, payloadSize = 20),
        BadInput.hevcNal(62, payloadSize = 25),
        BadInput.hevcNal(1, layerId = 1, payloadSize = 8),
    )

    private fun randomDvSample(random: Random, nlf: Int): ByteArray {
        val nals = ArrayList<ByteArray>()
        repeat(1 + random.nextInt(6)) {
            nals += when (random.nextInt(5)) {
                0 -> BadInput.hevcNal(62, payloadSize = random.nextInt(30))
                1 -> BadInput.hevcNal(63, payloadSize = random.nextInt(30))
                2 -> BadInput.hevcNal(1, layerId = 1 + random.nextInt(3), payloadSize = random.nextInt(30))
                else -> BadInput.hevcNal(
                    BadInput.PLAIN_TYPES[random.nextInt(BadInput.PLAIN_TYPES.size)],
                    payloadSize = random.nextInt(30)
                )
            }
        }
        return BadInput.lengthDelimited(nlf, nals)
    }

    private fun exerciseLengthDelimited(sample: ByteArray, length: Int, nlf: Int, label: String) {
        val out = ExposedByteArrayOutputStream(16)
        val changed = HevcDvRpuStripper.stripRpuLengthDelimited(sample, length, nlf, out)
        if (changed) {
            assertTrue("$label: output of ${out.size()} bytes from $length", out.size() <= length)
            val nals = BadInput.walkLengthDelimited(out.backingArray(), out.size(), nlf)
            assertNotNull("$label: output is not well framed", nals)
            for ((type, layer) in nals!!) {
                assertTrue("$label: type $type layer $layer survived", type != 62 && type != 63 && layer == 0)
            }
        }
        val allocated = HevcDvRpuStripper.stripRpuLengthDelimited(sample, length, nlf)
        assertEquals(label, changed, allocated != null)
        if (allocated != null) assertArrayEquals(label, out.toByteArray(), allocated)

        val types = HevcDvRpuStripper.listNalTypesLengthDelimited(sample, length, nlf)
        assertTrue("$label: $types", types.size <= 64 && types.all { it in 0..63 })
        val rpu = HevcDvRpuStripper.findRpuNalLengthDelimited(sample, length, nlf)
        if (rpu != null) {
            assertTrue("$label: $rpu in $length", rpu.first >= nlf && rpu.second > 0 && rpu.first + rpu.second <= length)
            assertEquals(label, 62, (sample[rpu.first].toInt() ushr 1) and 0x3F)
            assertTrue("$label: $types", 62 in types)
        }
        HevcDvRpuStripper.containsHdr10StaticMetadataSei(sample, length, nlf)
    }

    private fun exerciseAnnexB(sample: ByteArray, length: Int, label: String) {
        val out = ExposedByteArrayOutputStream(16)
        val changed = HevcDvRpuStripper.stripRpuAnnexB(sample, length, out)
        if (changed) assertTrue("$label: output of ${out.size()} bytes from $length", out.size() <= length)
        val allocated = HevcDvRpuStripper.stripRpuAnnexB(sample, length)
        assertEquals(label, changed, allocated != null)
        if (allocated != null) assertArrayEquals(label, out.toByteArray(), allocated)

        val rpu = HevcDvRpuStripper.findRpuNalAnnexB(sample, length)
        if (rpu != null) {
            assertTrue("$label: $rpu in $length", rpu.first >= 3 && rpu.second > 0 && rpu.first + rpu.second <= length)
            assertEquals(label, 62, (sample[rpu.first].toInt() ushr 1) and 0x3F)
        }
    }

    @Test
    fun `every cut of a length delimited sample is handled`() {
        for (nlf in fieldSizes) {
            val sample = BadInput.lengthDelimited(nlf, dvNals())
            val fullTypes = HevcDvRpuStripper.listNalTypesLengthDelimited(sample, sample.size, nlf)
            assertEquals(listOf(35, 33, 39, 1, 63, 62, 1), fullTypes)
            for (cut in 0..sample.size) {
                exerciseLengthDelimited(sample, cut, nlf, "nlf $nlf cut $cut")
                val types = HevcDvRpuStripper.listNalTypesLengthDelimited(sample, cut, nlf)
                assertEquals("nlf $nlf cut $cut", fullTypes.subList(0, types.size), types)
            }
        }
    }

    @Test
    fun `every cut of an Annex B sample is handled`() {
        val nals = dvNals()
        val sample = BadInput.annexB(nals, nals.indices.map { it % 2 == 0 })
        for (cut in 0..sample.size) exerciseAnnexB(sample, cut, "cut $cut")
    }

    @Test
    fun `damaged length delimited samples are handled`() {
        val random = Random(1001)
        repeat(3000) { round ->
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val valid = randomDvSample(random, nlf)
            val damaged = if (random.nextInt(3) == 0) {
                val at = BadInput.lengthFieldOffsets(valid, nlf).let { it[random.nextInt(it.size)] }
                BadInput.withLengthField(valid, at, nlf, BadInput.HOSTILE_SIZES[random.nextInt(BadInput.HOSTILE_SIZES.size)])
            } else {
                BadInput.damage(random, valid)
            }
            val length = if (random.nextInt(4) == 0) random.nextInt(damaged.size + 1) else damaged.size
            exerciseLengthDelimited(damaged, length, nlf, "round $round nlf $nlf")
        }
    }

    @Test
    fun `damaged Annex B samples are handled`() {
        val random = Random(1002)
        repeat(3000) { round ->
            val nals = ArrayList<ByteArray>(BadInput.randomPlainNals(random))
            nals.add(random.nextInt(nals.size + 1), BadInput.hevcNal(62, payloadSize = random.nextInt(30)))
            val valid = BadInput.annexB(nals, nals.map { random.nextBoolean() })
            val damaged = BadInput.damage(random, valid)
            val length = if (random.nextInt(4) == 0) random.nextInt(damaged.size + 1) else damaged.size
            exerciseAnnexB(damaged, length, "round $round")
        }
    }

    @Test
    fun `random bytes of up to 64 are handled`() {
        val random = Random(1003)
        repeat(2000) { round ->
            val size = random.nextInt(65)
            val plain = BadInput.randomBytesWithoutFf(random, size)
            val shaped = BadInput.randomFrom(random, size, streamAlphabet)
            for (nlf in fieldSizes) {
                exerciseLengthDelimited(plain, size, nlf, "round $round plain nlf $nlf")
                exerciseLengthDelimited(shaped, size, nlf, "round $round shaped nlf $nlf")
            }
            exerciseAnnexB(plain, size, "round $round plain")
            exerciseAnnexB(shaped, size, "round $round shaped")
        }
    }

    @Test
    fun `samples without a Dolby Vision NAL come back untouched`() {
        val random = Random(1004)
        repeat(1000) {
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val nals = BadInput.randomPlainNals(random)
            val delimited = BadInput.lengthDelimited(nlf, nals)
            assertNull(HevcDvRpuStripper.stripRpuLengthDelimited(delimited, delimited.size, nlf))
            assertNull(HevcDvRpuStripper.findRpuNalLengthDelimited(delimited, delimited.size, nlf))
            val annexB = BadInput.annexB(nals, nals.map { random.nextBoolean() })
            assertNull(HevcDvRpuStripper.stripRpuAnnexB(annexB, annexB.size))
            assertNull(HevcDvRpuStripper.findRpuNalAnnexB(annexB, annexB.size))
        }
    }

    @Test
    fun `stripping leaves exactly the base layer NALs of a well formed sample`() {
        val random = Random(1005)
        repeat(1000) {
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val plain = BadInput.randomPlainNals(random)
            val extra = BadInput.hevcNal(if (random.nextBoolean()) 62 else 63, payloadSize = random.nextInt(30))
            val at = random.nextInt(plain.size + 1)
            val all = ArrayList(plain).also { it.add(at, extra) }

            val delimited = BadInput.lengthDelimited(nlf, all)
            assertArrayEquals(
                BadInput.lengthDelimited(nlf, plain),
                HevcDvRpuStripper.stripRpuLengthDelimited(delimited, delimited.size, nlf)
            )

            val codes = all.map { random.nextBoolean() }
            val annexB = BadInput.annexB(all, codes)
            val expected = BadInput.annexB(
                plain,
                codes.filterIndexed { index, _ -> index != at }
            )
            assertArrayEquals(expected, HevcDvRpuStripper.stripRpuAnnexB(annexB, annexB.size))

            if (extra[0].toInt() == (62 shl 1)) {
                val delimitedHit = HevcDvRpuStripper.findRpuNalLengthDelimited(delimited, delimited.size, nlf)!!
                assertArrayEquals(extra, delimited.copyOfRange(delimitedHit.first, delimitedHit.first + delimitedHit.second))
                val annexHit = HevcDvRpuStripper.findRpuNalAnnexB(annexB, annexB.size)!!
                assertArrayEquals(extra, annexB.copyOfRange(annexHit.first, annexHit.first + annexHit.second))
            }
        }
    }

    @Test
    fun `bytes after the sample length never change the result`() {
        val random = Random(1006)
        repeat(500) {
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val sample = BadInput.damage(random, randomDvSample(random, nlf))
            val padded = sample + BadInput.randomBytesWithoutFf(random, 1 + random.nextInt(64))

            val exactOut = ExposedByteArrayOutputStream(16)
            val paddedOut = ExposedByteArrayOutputStream(16)
            val exact = HevcDvRpuStripper.stripRpuLengthDelimited(sample, sample.size, nlf, exactOut)
            val withPadding = HevcDvRpuStripper.stripRpuLengthDelimited(padded, sample.size, nlf, paddedOut)
            assertEquals(exact, withPadding)
            assertArrayEquals(exactOut.toByteArray(), paddedOut.toByteArray())
            assertEquals(
                HevcDvRpuStripper.findRpuNalLengthDelimited(sample, sample.size, nlf),
                HevcDvRpuStripper.findRpuNalLengthDelimited(padded, sample.size, nlf)
            )

            val annexExact = HevcDvRpuStripper.stripRpuAnnexB(sample, sample.size)
            val annexPadded = HevcDvRpuStripper.stripRpuAnnexB(padded, sample.size)
            assertEquals(annexExact == null, annexPadded == null)
            if (annexExact != null) assertArrayEquals(annexExact, annexPadded)
        }
    }

    private val overflowingSize = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x02, 0x01, 0x11)
    private val overflowingRpu = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7C, 0x01, 0x11)

    @Test
    fun `a NAL length of the largest int makes the stripper give up instead of throwing`() {
        val out = ExposedByteArrayOutputStream(16)
        assertEquals(false, HevcDvRpuStripper.stripRpuLengthDelimited(overflowingSize, overflowingSize.size, 4, out))
        assertNull(HevcDvRpuStripper.stripRpuLengthDelimited(overflowingSize, overflowingSize.size, 4))
    }

    @Test
    fun `an RPU NAL length of the largest int makes the stripper give up instead of throwing`() {
        val out = ExposedByteArrayOutputStream(16)
        assertEquals(false, HevcDvRpuStripper.stripRpuLengthDelimited(overflowingRpu, overflowingRpu.size, 4, out))
    }

    @Test
    fun `a NAL length of the largest int means no RPU is found`() {
        assertNull(HevcDvRpuStripper.findRpuNalLengthDelimited(overflowingSize, overflowingSize.size, 4))
    }

    @Test
    fun `an RPU NAL length of the largest int is not returned as an RPU`() {
        assertNull(HevcDvRpuStripper.findRpuNalLengthDelimited(overflowingRpu, overflowingRpu.size, 4))
    }

    @Test
    fun `a NAL length of the largest int lists no NAL types`() {
        assertEquals(emptyList<Int>(), HevcDvRpuStripper.listNalTypesLengthDelimited(overflowingSize, overflowingSize.size, 4))
    }

    @Test
    fun `a NAL length of the largest int means no HDR10 static SEI is found`() {
        assertEquals(false, HevcDvRpuStripper.containsHdr10StaticMetadataSei(overflowingSize, overflowingSize.size, 4))
    }
}
