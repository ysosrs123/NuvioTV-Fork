package com.nuvio.tv.core.player

import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Random

@UnstableApi
class DolbyVisionMatroskaTransformerBadInputTest {

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.v(any(), any()) } returns 0
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<Throwable>()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private val fieldSizes = intArrayOf(1, 2, 3, 4)
    private val streamAlphabet = intArrayOf(0, 0, 0, 1, 2, 3, 0x7C, 0x7E, 0x11, 0x80)

    private val configRecords: List<ByteArray?> = listOf(
        null,
        ByteArray(0),
        ByteArray(3) { 0xFF.toByte() },
        DolbyVisionBaseLayerColorTest.dvcc(7, 6),
        DolbyVisionBaseLayerColorTest.dvcc(8, 1),
        DolbyVisionBaseLayerColorTest.dvcc(5, 0),
    )
    private val p7Record = DolbyVisionBaseLayerColorTest.dvcc(7, 6)

    private fun converting() = DolbyVisionMatroskaTransformer(
        config = DolbyVisionConversionConfig(active = true, manualDv81 = true, dv5Enabled = true)
    )

    private fun stripping() = DolbyVisionMatroskaTransformer(
        config = DolbyVisionConversionConfig(active = false),
        stripRpuOnly = true
    )

    private fun strippingWithHdr10Plus() = DolbyVisionMatroskaTransformer(
        config = DolbyVisionConversionConfig(active = false),
        stripRpuOnly = true,
        stripHdr10PlusSei = true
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

    /**
     * Runs one sample through [transformer]. The input comes back as it was, or a rewritten sample no longer than
     * the input (or, with [mayGrow], no longer than twice the input plus a small bound).
     */
    private fun exercise(
        transformer: DolbyVisionMatroskaTransformer,
        sample: ByteArray,
        length: Int,
        nlf: Int,
        record: ByteArray?,
        blockAdditional: ByteArray?,
        mayGrow: Boolean,
        label: String
    ) {
        val result = transformer.transformHevcSample(sample, length, nlf, blockAdditional, record)
        assertNotNull(label, result)
        val outLength = transformer.lastTransformedSampleLength()
        if (result === sample) {
            assertEquals(label, length, outLength)
            return
        }
        val bound = if (mayGrow) 2 * length + 16 else length
        assertTrue("$label: $outLength bytes from $length", outLength in 0..bound)
        assertTrue("$label: buffer of ${result!!.size} bytes holds $outLength", result.size >= outLength)
        if (!mayGrow) {
            val nals = BadInput.walkLengthDelimited(result, outLength, nlf, allowEmpty = true)
            assertNotNull("$label: output is not well framed", nals)
            for ((type, layer) in nals!!) {
                assertTrue("$label: type $type layer $layer survived", type != 62 && type != 63 && layer == 0)
            }
        }
    }

    private fun forEachKind(block: (DolbyVisionMatroskaTransformer, ByteArray?, Boolean, String) -> Unit) {
        val convert = converting()
        val strip = stripping()
        val stripPlus = strippingWithHdr10Plus()
        for (record in configRecords) {
            block(convert, record, false, "convert")
            block(strip, record, false, "strip")
            block(stripPlus, record, true, "strip with HDR10+")
        }
    }

    private fun obu(type: Int, payload: ByteArray): ByteArray =
        byteArrayOf(((type shl 3) or 0x02).toByte(), payload.size.toByte()) + payload

    private fun av1Sample(): ByteArray {
        val t35 = byteArrayOf(0x04, 0xB5.toByte(), 0x00, 0x3C, 0x00, 0x01, 0x04, 0x01, 0x40)
        return obu(2, ByteArray(0)) + obu(1, ByteArray(5) { 0x22 }) + obu(5, t35) + obu(6, ByteArray(50) { 0x33 })
    }

    @Test
    fun `every cut of a sample is handled`() {
        for (nlf in fieldSizes) {
            val sample = BadInput.lengthDelimited(
                nlf,
                listOf(
                    BadInput.hevcNal(35, payloadSize = 1),
                    BadInput.hevcNal(1, payloadSize = 30),
                    BadInput.hevcNal(63, payloadSize = 20),
                    BadInput.hevcNal(62, payloadSize = 25),
                    BadInput.hevcNal(1, layerId = 1, payloadSize = 8),
                )
            )
            forEachKind { transformer, record, mayGrow, kind ->
                for (cut in 0..sample.size) {
                    exercise(transformer, sample, cut, nlf, record, null, mayGrow, "$kind nlf $nlf cut $cut")
                }
            }
        }
    }

    @Test
    fun `damaged samples are handled`() {
        val random = Random(6001)
        forEachKind { transformer, record, mayGrow, kind ->
            repeat(500) { round ->
                val nlf = fieldSizes[random.nextInt(fieldSizes.size)]
                val valid = randomDvSample(random, nlf)
                val damaged = if (random.nextInt(3) == 0) {
                    val at = BadInput.lengthFieldOffsets(valid, nlf).let { it[random.nextInt(it.size)] }
                    BadInput.withLengthField(valid, at, nlf, BadInput.HOSTILE_SIZES[random.nextInt(BadInput.HOSTILE_SIZES.size)])
                } else {
                    BadInput.damage(random, valid)
                }
                val length = if (random.nextInt(4) == 0) random.nextInt(damaged.size + 1) else damaged.size
                val blockAdditional = if (random.nextInt(4) == 0) ByteArray(random.nextInt(40)).also(random::nextBytes) else null
                exercise(transformer, damaged, length, nlf, record, blockAdditional, mayGrow, "$kind round $round nlf $nlf")
            }
        }
    }

    @Test
    fun `random bytes of up to 64 are handled`() {
        val random = Random(6002)
        forEachKind { transformer, record, mayGrow, kind ->
            repeat(300) { round ->
                val size = random.nextInt(65)
                val plain = BadInput.randomBytesWithoutFf(random, size)
                val shaped = BadInput.randomFrom(random, size, streamAlphabet)
                for (nlf in fieldSizes) {
                    exercise(transformer, plain, size, nlf, record, null, mayGrow, "$kind round $round plain nlf $nlf")
                    exercise(transformer, shaped, size, nlf, record, null, mayGrow, "$kind round $round shaped nlf $nlf")
                }
            }
        }
    }

    @Test
    fun `a missing sample gives no result`() {
        assertNull(converting().transformHevcSample(null, 0, 4, null, p7Record))
        assertNull(stripping().transformHevcSample(null, 10, 4, null, null))
    }

    @Test
    fun `an empty NAL is not a reason to fail`() {
        val sample = BadInput.lengthDelimited(4, listOf(BadInput.hevcNal(35, payloadSize = 1), BadInput.hevcNal(63, payloadSize = 5))) +
            byteArrayOf(0, 0, 0, 0) +
            BadInput.lengthDelimited(4, listOf(BadInput.hevcNal(1, payloadSize = 10)))
        exercise(converting(), sample, sample.size, 4, p7Record, null, false, "convert")
    }

    @Test
    fun `a NAL length running past the sample end returns the sample as it was`() {
        val damaged = BadInput.lengthDelimited(4, listOf(BadInput.hevcNal(63, payloadSize = 5), BadInput.hevcNal(1, payloadSize = 10))) +
            byteArrayOf(0, 0, 0x03, 0xE8.toByte(), 0x02, 0x01, 0x11)
        for (transformer in listOf(converting(), stripping())) {
            val result = transformer.transformHevcSample(damaged, damaged.size, 4, null, p7Record)
            assertSame(damaged, result)
            assertEquals(damaged.size, transformer.lastTransformedSampleLength())
        }
    }

    @Test
    fun `an RPU NAL of one or two bytes is dropped`() {
        for (rpu in listOf(byteArrayOf(0x7C), byteArrayOf(0x7C, 0x01))) {
            val sample = BadInput.lengthDelimited(
                4,
                listOf(BadInput.hevcNal(35, payloadSize = 1), rpu, BadInput.hevcNal(1, payloadSize = 10))
            )
            for (transformer in listOf(converting(), stripping())) {
                val result = transformer.transformHevcSample(sample, sample.size, 4, null, p7Record)
                assertNotNull(result)
                val nals = BadInput.walkLengthDelimited(result!!, transformer.lastTransformedSampleLength(), 4)
                assertEquals(listOf(35, 1), nals!!.map { it.first })
            }
        }
    }

    @Test
    fun `block additional data of any size is handled`() {
        val random = Random(6003)
        val convert = converting()
        val strip = stripping()
        repeat(1000) {
            val data = ByteArray(random.nextInt(65)).also(random::nextBytes)
            val record = configRecords[random.nextInt(configRecords.size)]
            val type = random.nextInt()
            assertNull(convert.onDolbyVisionBlockAdditionalData(data, type, record))
            assertEquals(0, strip.onDolbyVisionBlockAdditionalData(data, type, record)!!.size)
            assertNull(convert.onDolbyVisionBlockAdditionalData(null, type, record))
        }
    }

    @Test
    fun `codec strings of any shape are handled`() {
        val random = Random(6004)
        val alphabet = "dvhe.dvh1.0123456789 -x".toCharArray()
        val transformers = listOf(converting(), stripping(), strippingWithHdr10Plus())
        repeat(2000) {
            val codecs = String(CharArray(random.nextInt(15)) { alphabet[random.nextInt(alphabet.size)] })
            val record = configRecords[random.nextInt(configRecords.size)]
            for (transformer in transformers) {
                transformer.onDolbyVisionCodecString(codecs, record)
                transformer.shouldTransform(codecs, record)
                transformer.probesFirstSample(codecs, record)
            }
        }
    }

    @Test
    fun `AV1 samples of any shape are handled`() {
        val random = Random(6005)
        val av1Stripper = DolbyVisionMatroskaTransformer(DolbyVisionConversionConfig(active = false), stripHdr10PlusSei = true)
        val idle = DolbyVisionMatroskaTransformer(DolbyVisionConversionConfig(active = false))
        repeat(3000) { round ->
            val damaged = BadInput.damage(random, av1Sample())
            val length = if (random.nextInt(4) == 0) random.nextInt(damaged.size + 1) else damaged.size
            val result = av1Stripper.transformAv1Sample(damaged, length)
            if (result != null) {
                val outLength = av1Stripper.lastTransformedSampleLength()
                assertTrue("round $round: $outLength bytes from $length", outLength in 0 until length)
                assertTrue("round $round", result.size >= outLength)
            }
            assertNull(idle.transformAv1Sample(damaged, length))
        }
        val clean = av1Sample()
        assertNotNull(av1Stripper.transformAv1Sample(clean, clean.size))
        assertTrue(av1Stripper.lastTransformedSampleLength() < clean.size)
    }

    private fun rpuSample(nlf: Int, rpu: ByteArray): ByteArray =
        BadInput.lengthDelimited(nlf, listOf(BadInput.hevcNal(1, payloadSize = 40), rpu))

    @Test
    fun `the profile of the first RPU is read from a valid sample and from nothing else`() {
        for (nlf in intArrayOf(2, 3, 4)) {
            for ((name, profile) in listOf("p5" to 5, "p7" to 7, "p8" to 8)) {
                val sample = rpuSample(nlf, BadInput.guardCase(name))
                assertEquals(name, profile, UnlabelledDolbyVision.profileOfFirstRpu(sample, sample.size, nlf))
                for (cut in 0 until sample.size) {
                    assertNull("$name nlf $nlf cut $cut", UnlabelledDolbyVision.profileOfFirstRpu(sample, cut, nlf))
                }
            }
        }
    }

    @Test
    fun `damaged samples never give an invented RPU profile`() {
        val random = Random(6006)
        val rpus = listOf("p5", "p7", "p8").map { BadInput.guardCase(it) }
        repeat(2000) { round ->
            val nlf = 2 + random.nextInt(3)
            val valid = rpuSample(nlf, rpus[random.nextInt(rpus.size)])
            val damaged = if (random.nextInt(3) == 0) {
                val at = BadInput.lengthFieldOffsets(valid, nlf).let { it[random.nextInt(it.size)] }
                BadInput.withLengthField(valid, at, nlf, BadInput.HOSTILE_SIZES[random.nextInt(BadInput.HOSTILE_SIZES.size)])
            } else {
                BadInput.damage(random, valid)
            }
            val profile = UnlabelledDolbyVision.profileOfFirstRpu(damaged, damaged.size, nlf)
            assertTrue("round $round: $profile", profile == null || profile in 0..8)
        }
    }

    @Test
    fun `an RPU NAL claiming two gigabytes is refused`() {
        val sample = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7C, 0x01, 0x11)
        assertNull(UnlabelledDolbyVision.profileOfFirstRpu(sample, sample.size, 4))
    }

    @Test
    fun `only a Profile 5 first RPU relabels the track`() {
        val format = Format.Builder().setWidth(3840).setHeight(2160).build()
        val p5 = rpuSample(4, BadInput.guardCase("p5"))
        val relabelled = converting().relabelFromFirstSample(format, p5, p5.size, 4)
        assertTrue(relabelled!!.codecs!!.startsWith("dvhe.05."))
        val p8 = rpuSample(4, BadInput.guardCase("p8"))
        assertNull(converting().relabelFromFirstSample(format, p8, p8.size, 4))
        assertNull(converting().relabelFromFirstSample(format, p5, p5.size - 1, 4))
    }

    private val overflowingSize = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x02, 0x01, 0x11)

    @Test
    fun `a NAL length of the largest int returns the sample as it was when converting`() {
        val transformer = converting()
        assertSame(overflowingSize, transformer.transformHevcSample(overflowingSize, overflowingSize.size, 4, null, p7Record))
    }

    @Test
    fun `a NAL length of the largest int returns the sample as it was when stripping`() {
        val transformer = stripping()
        assertSame(overflowingSize, transformer.transformHevcSample(overflowingSize, overflowingSize.size, 4, null, null))
    }
}
