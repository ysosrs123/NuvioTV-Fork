package com.nuvio.tv.core.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class Hdr10SeiInjectorBadInputTest {
    private val fieldSizes = intArrayOf(1, 2, 3, 4)
    private val streamAlphabet = intArrayOf(0, 0, 0, 1, 2, 3, 0x4E, 0x42, 0x02, 0x11, 0x80)
    private val seiNals = listOf(
        Hdr10SeiInjector.buildMdcvSeiNal(62, 3079),
        Hdr10SeiInjector.buildClliSeiNal(617, 496)!!,
    )

    private fun spliced(sample: ByteArray, length: Int, out: ByteArray, extra: Int): Boolean {
        var k = 0
        while (k < length && out[k] == sample[k]) k++
        for (i in k until length) if (out[i + extra] != sample[i]) return false
        return true
    }

    private fun checkLengthDelimited(sample: ByteArray, length: Int, nlf: Int, label: String) {
        val out = Hdr10SeiInjector.injectLengthDelimited(sample, length, nlf, seiNals)
        if (nlf in 1..4) {
            val extra = seiNals.sumOf { nlf + it.size }
            assertEquals(label, length + extra, out.size)
            assertTrue("$label: sample is not kept around the insertion", spliced(sample, length, out, extra))
        } else {
            assertArrayEquals(label, sample.copyOf(length), out)
        }
        Hdr10SeiInjector.hasHdr10StaticSei(sample, length, annexB = false, nalLengthFieldLength = nlf)
    }

    private fun checkAnnexB(sample: ByteArray, length: Int, label: String) {
        val out = Hdr10SeiInjector.injectAnnexB(sample, length, seiNals)
        val extra = seiNals.sumOf { 4 + it.size }
        assertEquals(label, length + extra, out.size)
        assertTrue("$label: sample is not kept around the insertion", spliced(sample, length, out, extra))
        Hdr10SeiInjector.hasHdr10StaticSei(sample, length, annexB = true, nalLengthFieldLength = 4)
    }

    private fun hasEmulationPrevention(nal: ByteArray): Boolean {
        for (i in 4 until nal.size) {
            if (nal[i - 2].toInt() == 0 && nal[i - 1].toInt() == 0 && (nal[i].toInt() and 0xFF) <= 2) return false
        }
        return true
    }

    @Test
    fun `every cut of a sample is handled`() {
        val nals = listOf(
            BadInput.hevcNal(35, payloadSize = 1),
            BadInput.hevcNal(33, payloadSize = 12),
            BadInput.hevcNal(1, payloadSize = 30),
            BadInput.hevcNal(1, payloadSize = 10),
        )
        for (nlf in fieldSizes) {
            val sample = BadInput.lengthDelimited(nlf, nals)
            for (cut in 0..sample.size) checkLengthDelimited(sample, cut, nlf, "nlf $nlf cut $cut")
        }
        val annexB = BadInput.annexB(nals, nals.indices.map { it % 2 == 0 })
        for (cut in 0..annexB.size) checkAnnexB(annexB, cut, "cut $cut")
    }

    @Test
    fun `damaged samples are handled`() {
        val random = Random(4001)
        repeat(2000) { round ->
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val nals = BadInput.randomPlainNals(random)
            val valid = BadInput.lengthDelimited(nlf, nals)
            val damaged = if (random.nextInt(3) == 0) {
                val at = BadInput.lengthFieldOffsets(valid, nlf).let { it[random.nextInt(it.size)] }
                BadInput.withLengthField(valid, at, nlf, BadInput.HOSTILE_SIZES[random.nextInt(BadInput.HOSTILE_SIZES.size)])
            } else {
                BadInput.damage(random, valid)
            }
            val length = if (random.nextInt(4) == 0) random.nextInt(damaged.size + 1) else damaged.size
            checkLengthDelimited(damaged, length, nlf, "round $round nlf $nlf")

            val annexB = BadInput.damage(random, BadInput.annexB(nals, nals.map { random.nextBoolean() }))
            checkAnnexB(annexB, if (random.nextInt(4) == 0) random.nextInt(annexB.size + 1) else annexB.size, "round $round annex b")
        }
    }

    @Test
    fun `random bytes of up to 64 are handled`() {
        val random = Random(4002)
        repeat(2000) { round ->
            val size = random.nextInt(65)
            val plain = BadInput.randomBytesWithoutFf(random, size)
            val shaped = BadInput.randomFrom(random, size, streamAlphabet)
            for (nlf in fieldSizes + intArrayOf(0, 5, 9)) {
                checkLengthDelimited(plain, size, nlf, "round $round plain nlf $nlf")
                checkLengthDelimited(shaped, size, nlf, "round $round shaped nlf $nlf")
            }
            checkAnnexB(plain, size, "round $round plain")
            checkAnnexB(shaped, size, "round $round shaped")
        }
    }

    @Test
    fun `the SEI goes in front of the first slice of a well formed sample`() {
        val random = Random(4003)
        repeat(500) {
            val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
            val nals = BadInput.randomPlainNals(random)
            val firstSlice = nals.indexOfFirst { ((it[0].toInt() ushr 1) and 0x3F) <= 31 }
            val at = if (firstSlice < 0) nals.size else firstSlice
            val withSei = nals.take(at) + seiNals + nals.drop(at)

            val delimited = BadInput.lengthDelimited(nlf, nals)
            assertFalse(Hdr10SeiInjector.hasHdr10StaticSei(delimited, delimited.size, annexB = false, nalLengthFieldLength = nlf))
            val injected = Hdr10SeiInjector.injectLengthDelimited(delimited, delimited.size, nlf, seiNals)
            assertArrayEquals(BadInput.lengthDelimited(nlf, withSei), injected)
            assertTrue(Hdr10SeiInjector.hasHdr10StaticSei(injected, injected.size, annexB = false, nalLengthFieldLength = nlf))

            val codes = nals.map { random.nextBoolean() }
            val annexB = BadInput.annexB(nals, codes)
            assertFalse(Hdr10SeiInjector.hasHdr10StaticSei(annexB, annexB.size, annexB = true, nalLengthFieldLength = 4))
            val injectedAnnexB = Hdr10SeiInjector.injectAnnexB(annexB, annexB.size, seiNals)
            val expectedCodes = codes.take(at) + seiNals.map { true } + codes.drop(at)
            assertArrayEquals(BadInput.annexB(withSei, expectedCodes), injectedAnnexB)
            assertTrue(Hdr10SeiInjector.hasHdr10StaticSei(injectedAnnexB, injectedAnnexB.size, annexB = true, nalLengthFieldLength = 4))
        }
    }

    @Test
    fun `no SEI NALs means the sample comes back unchanged`() {
        val random = Random(4004)
        repeat(500) {
            val size = random.nextInt(65)
            val sample = BadInput.randomBytesWithoutFf(random, size + 8)
            for (nlf in fieldSizes) {
                assertArrayEquals(sample.copyOf(size), Hdr10SeiInjector.injectLengthDelimited(sample, size, nlf, emptyList()))
            }
            assertArrayEquals(sample.copyOf(size), Hdr10SeiInjector.injectAnnexB(sample, size, emptyList()))
        }
    }

    @Test
    fun `extreme metadata values build well formed SEI NALs`() {
        val values = intArrayOf(Int.MIN_VALUE, -1, 0, 1, 62, 4095, 4096, Int.MAX_VALUE)
        for (pq in values) {
            val nits = Hdr10SeiInjector.pqCodeToNits(pq)
            assertTrue("$pq: $nits", nits.isFinite() && nits >= 0.0 && nits <= 10_000.0 + 1e-6)
        }
        for (min in values) {
            for (max in values) {
                val nal = Hdr10SeiInjector.buildMdcvSeiNal(min, max)
                assertEquals(0x4E, nal[0].toInt() and 0xFF)
                assertEquals(0x01, nal[1].toInt() and 0xFF)
                assertTrue(nal.size >= 2 + 2 + 24 + 1)
                assertTrue(hasEmulationPrevention(nal))
            }
        }
        for (cll in values) {
            for (fall in values) {
                val nal = Hdr10SeiInjector.buildClliSeiNal(cll, fall)
                if (cll <= 0 && fall <= 0) {
                    assertNull(nal)
                } else {
                    assertNotNull(nal)
                    assertTrue(hasEmulationPrevention(nal!!))
                }
            }
        }
    }

    private val overflowingSize = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x42, 0x01, 0x11)

    @Test
    fun `a NAL length of the largest int appends the SEI instead of throwing`() {
        val out = Hdr10SeiInjector.injectLengthDelimited(overflowingSize, overflowingSize.size, 4, seiNals)
        assertEquals(overflowingSize.size + seiNals.sumOf { 4 + it.size }, out.size)
    }

    @Test
    fun `a NAL length of the largest int means no existing SEI is found`() {
        assertFalse(Hdr10SeiInjector.hasHdr10StaticSei(overflowingSize, overflowingSize.size, annexB = false, nalLengthFieldLength = 4))
    }
}
