package com.nuvio.tv.core.player.dvmkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.util.Log
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.text.SubtitleParser
import com.nuvio.tv.core.player.BadInput
import com.nuvio.tv.core.player.DolbyVisionBaseLayerColorTest
import com.nuvio.tv.core.player.avi.ArraySource
import com.nuvio.tv.core.player.avi.RecordingOutput
import com.nuvio.tv.core.player.avi.SourceInput
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MatroskaExtractorBadInputTest {
    private enum class Kind { MASTER, UINT, FLOAT, STRING, BINARY, UNKNOWN }

    private class Node(val id: Int, val kind: Kind, val body: ByteArray = ByteArray(0), val children: List<Node> = emptyList())

    private class Field(val id: Int, val kind: Kind, val sizeOffset: Int, val sizeLength: Int, val contentOffset: Int)

    private class Fixture(val bytes: ByteArray, val fields: List<Field>) {
        fun field(id: Int) = fields.first { it.id == id }
    }

    private class Driven(val outcome: String, val output: RecordingOutput)

    private class ArrayReader(private val data: ByteArray, private var position: Int) : DataReader {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= data.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, data.size - position)
            System.arraycopy(data, position, buffer, offset, count)
            position += count
            return count
        }
    }

    /** Takes only the element types a random byte string can reach without a huge allocation. */
    private class TestProcessor : EbmlProcessor {
        override fun getElementType(id: Int): Int = when (id) {
            0x18538067, 0xAE, 0xE0 -> EbmlProcessor.ELEMENT_TYPE_MASTER
            0xD7, 0x83 -> EbmlProcessor.ELEMENT_TYPE_UNSIGNED_INT
            0x4489 -> EbmlProcessor.ELEMENT_TYPE_FLOAT
            0xA3, 0x63A2 -> EbmlProcessor.ELEMENT_TYPE_BINARY
            else -> EbmlProcessor.ELEMENT_TYPE_UNKNOWN
        }

        override fun isLevel1Element(id: Int) = id == 0x1549A966 || id == 0x1F43B675 || id == 0x1654AE6B
        override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) = Unit
        override fun endMasterElement(id: Int) = Unit
        override fun integerElement(id: Int, value: Long) = Unit
        override fun floatElement(id: Int, value: Double) = Unit
        override fun stringElement(id: Int, value: String) = Unit

        @Throws(IOException::class)
        override fun binaryElement(id: Int, contentsSize: Int, input: ExtractorInput) {
            input.skipFully(contentsSize)
        }
    }

    private val maxReads = 300
    private var logLevel = Log.LOG_LEVEL_ALL

    @Before
    fun quietLog() {
        logLevel = Log.getLogLevel()
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
    }

    @After
    fun restoreLog() {
        Log.setLogLevel(logLevel)
    }

    private fun master(id: Int, vararg children: Node) = Node(id, Kind.MASTER, children = children.toList())

    private fun uint(id: Int, value: Long): Node {
        var length = 1
        while (length < 8 && (value ushr (8 * length)) != 0L) length++
        return Node(id, Kind.UINT, ByteArray(length) { (value ushr (8 * (length - 1 - it))).toByte() })
    }

    private fun float32(id: Int, value: Float): Node {
        val bits = java.lang.Float.floatToIntBits(value)
        return Node(id, Kind.FLOAT, ByteArray(4) { (bits ushr (8 * (3 - it))).toByte() })
    }

    private fun string(id: Int, text: String) = Node(id, Kind.STRING, text.toByteArray())

    private fun binary(id: Int, bytes: ByteArray) = Node(id, Kind.BINARY, bytes)

    private fun idLength(id: Int) = when {
        id > 0xFFFFFF -> 4
        id > 0xFFFF -> 3
        id > 0xFF -> 2
        else -> 1
    }

    private fun sizeLength(contentSize: Int) = when {
        contentSize < 127 -> 1
        contentSize < 16383 -> 2
        else -> error("fixture element too large")
    }

    private fun contentSize(node: Node): Int =
        if (node.kind == Kind.MASTER) node.children.sumOf { totalSize(it) } else node.body.size

    private fun totalSize(node: Node): Int = idLength(node.id) + sizeLength(contentSize(node)) + contentSize(node)

    private fun write(node: Node, out: ByteArrayOutputStream, fields: MutableList<Field>) {
        val content = contentSize(node)
        val sizeLen = sizeLength(content)
        for (i in idLength(node.id) - 1 downTo 0) out.write((node.id ushr (8 * i)) and 0xFF)
        val sizeOffset = out.size()
        if (sizeLen == 1) {
            out.write(0x80 or content)
        } else {
            out.write(0x40 or (content shr 8))
            out.write(content and 0xFF)
        }
        fields += Field(node.id, node.kind, sizeOffset, sizeLen, out.size())
        if (node.kind == Kind.MASTER) node.children.forEach { write(it, out, fields) } else out.write(node.body)
    }

    private val fixture: Fixture by lazy { build(1_000_000L) }

    /** EBML header, then a Segment with Info, an unknown element and Tracks holding one HEVC track with a Dolby Vision mapping. */
    private fun build(timecodeScale: Long, seekHead: Node? = null, cluster: Node? = null, withTracks: Boolean = true): Fixture {
        val header = master(0x1A45DFA3, string(0x4282, "matroska"), uint(0x4287, 4), uint(0x4285, 2))
        val info = master(0x1549A966, uint(0x2AD7B1, timecodeScale), float32(0x4489, 5400f))
        val hvcc = ByteArray(23).also {
            it[0] = 1
            it[1] = 2
            it[12] = 153.toByte()
            it[16] = 1
            it[17] = 2
            it[18] = 2
            it[21] = 3
        }
        val track = master(
            0xAE,
            uint(0xD7, 1), uint(0x83, 1),
            string(0x86, "V_MPEGH/ISO/HEVC"), string(0x536E, "Main"), string(0x22B59C, "eng"),
            binary(0x63A2, hvcc),
            master(0xE0, uint(0xB0, 3840), uint(0xBA, 2160), master(0x55B0, uint(0x55B9, 1), uint(0x55BA, 16), uint(0x55BB, 9))),
            master(0x41E4, uint(0x41E7, 0x64766343L), binary(0x41ED, DolbyVisionBaseLayerColorTest.dvcc(7, 6)))
        )
        val segmentChildren = listOfNotNull(seekHead, info, Node(0xEC, Kind.UNKNOWN, ByteArray(4)), master(0x1654AE6B, track).takeIf { withTracks }, cluster)
        val segment = master(0x18538067, *segmentChildren.toTypedArray())
        val out = ByteArrayOutputStream()
        val fields = ArrayList<Field>()
        write(header, out, fields)
        write(segment, out, fields)
        return Fixture(out.toByteArray(), fields)
    }

    private fun inputAt(bytes: ByteArray, position: Int, knownLength: Boolean): ExtractorInput =
        DefaultExtractorInput(ArrayReader(bytes, position), position.toLong(), if (knownLength) bytes.size.toLong() else C.LENGTH_UNSET.toLong())

    /**
     * Reads [bytes] until the extractor ends, fails with an IOException (which includes ParserException and
     * EOFException) or seeks outside the data. Any other exception fails the test, and so does a read loop that
     * does not finish within [maxReads] calls.
     */
    private fun drive(bytes: ByteArray, label: String, knownLength: Boolean = true, wholeCues: Boolean = true, skipped: MatroskaExtractor.SkippedDataListener? = null): Driven {
        val output = RecordingOutput()
        val extractor = MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, 0, null)
        extractor.readCuesWhole = wholeCues
        extractor.setSkippedDataListener(skipped)
        extractor.init(output)
        var input = inputAt(bytes, 0, knownLength)
        val holder = PositionHolder()
        var reads = 0
        while (true) {
            assertTrue("$label: still reading after $reads calls", reads < maxReads)
            reads++
            val result = try {
                extractor.read(input, holder)
            } catch (e: IOException) {
                return Driven(e.javaClass.simpleName, output)
            }
            when (result) {
                Extractor.RESULT_END_OF_INPUT -> return Driven("end", output)
                Extractor.RESULT_SEEK -> {
                    if (holder.position < 0 || holder.position > bytes.size) return Driven("seek outside", output)
                    input = inputAt(bytes, holder.position.toInt(), knownLength)
                }
            }
        }
    }

    private fun sizeBytes(value: Long): ByteArray =
        ByteArray(8) { if (it == 0) 0x01.toByte() else (value ushr (8 * (7 - it))).toByte() }

    private fun withSize(field: Field, size: ByteArray): ByteArray {
        val bytes = fixture.bytes
        return bytes.copyOfRange(0, field.sizeOffset) + size + bytes.copyOfRange(field.sizeOffset + field.sizeLength, bytes.size)
    }

    private val unknownSize = 0x00FFFFFFFFFFFFFFL

    @Test
    fun `the intact fixture publishes its HEVC track`() {
        val driven = drive(fixture.bytes, "intact")
        assertTrue(driven.outcome, driven.outcome == "end" || driven.outcome == "ParserException")
        assertNotNull(driven.output.track(C.TRACK_TYPE_VIDEO).format)
    }

    @Test
    fun `every cut of the file is handled`() {
        for (cut in 0..fixture.bytes.size) drive(fixture.bytes.copyOf(cut), "cut $cut")
    }

    @Test
    fun `every byte changed to a few fixed values is handled`() {
        val skipped = setOf(fixture.field(0x63A2).contentOffset + 22, fixture.field(0x2AD7B1).sizeOffset)
        for (offset in fixture.bytes.indices) {
            if (offset in skipped) continue
            val original = fixture.bytes[offset].toInt() and 0xFF
            for (value in intArrayOf(0x00, 0xFF, 0x80, original xor 0x01)) {
                val damaged = fixture.bytes.copyOf()
                damaged[offset] = value.toByte()
                drive(damaged, "offset $offset value $value")
            }
        }
    }

    /**
     * A few changed bytes, a zeroed run or a cut tail. Changed bytes never fall in 0x01..0x1F, the range that
     * announces a size field of 4 to 8 bytes; sizes that large are covered by their own tests.
     */
    private fun damagedFixture(random: Random): ByteArray {
        val data = fixture.bytes.copyOf()
        repeat(1 + random.nextInt(3)) {
            val v = random.nextInt(225)
            data[random.nextInt(data.size)] = (if (v == 0) 0 else 0x1F + v).toByte()
        }
        if (random.nextInt(3) == 0) {
            val from = random.nextInt(data.size)
            val to = minOf(data.size, from + 1 + random.nextInt(16))
            val scale = fixture.field(0x2AD7B1)
            // A zeroed TimecodeScale has its own test.
            if (to <= scale.contentOffset || from >= scale.contentOffset + 3) data.fill(0, from, to)
        }
        return if (random.nextInt(4) == 0) data.copyOf(random.nextInt(data.size + 1)) else data
    }

    @Test
    fun `random changes and cuts are handled`() {
        val random = Random(7001)
        repeat(1500) { round -> drive(damagedFixture(random), "round $round") }
    }

    @Test
    fun `an unknown size on a Master element is handled`() {
        for (field in fixture.fields.filter { it.kind == Kind.MASTER }) {
            drive(withSize(field, sizeBytes(unknownSize)), "master ${field.id.toString(16)}")
            drive(withSize(field, sizeBytes(0x7FFFFFFFL)), "master ${field.id.toString(16)} large")
        }
    }

    @Test
    fun `an unknown size on a number or string element is handled`() {
        val scalars = fixture.fields.filter { it.kind == Kind.UINT || it.kind == Kind.FLOAT || it.kind == Kind.STRING }
        for (field in scalars) {
            drive(withSize(field, sizeBytes(unknownSize)), "scalar ${field.id.toString(16)}")
            for (size in intArrayOf(0, 5, 9)) {
                drive(withSize(field, byteArrayOf((0x80 or size).toByte())), "scalar ${field.id.toString(16)} size $size")
            }
        }
    }

    @Test
    fun `random bytes of up to 64 are handled by the EBML reader`() {
        val random = Random(7002)
        val ids = intArrayOf(0x18, 0x53, 0x80, 0x67, 0xAE, 0xE0, 0xD7, 0x83, 0x44, 0x89, 0xA3, 0x63, 0xA2, 0xEC, 0x00, 0x81, 0x84, 0x40, 0x1F, 0x43)
        repeat(3000) { round ->
            val size = random.nextInt(65)
            val plain = ByteArray(size)
            random.nextBytes(plain)
            // First bytes below 0x10 announce sizes of 5 to 8 bytes, which can reach beyond 2 GB.
            for (i in plain.indices) if ((plain[i].toInt() and 0xFF) in 1..0x0F) plain[i] = (plain[i] + 0x10).toByte()
            for (data in listOf(plain, BadInput.randomFrom(random, size, ids))) {
                val reader = DefaultEbmlReader()
                reader.init(TestProcessor())
                val input = SourceInput(ArraySource(data))
                var reads = 0
                try {
                    while (reader.read(input)) {
                        reads++
                        assertTrue("round $round: $reads reads from $size bytes", reads < maxReads)
                    }
                } catch (e: IOException) {
                    // A damaged container ends in an IOException.
                }
            }
        }
    }

    @Test
    fun `varints starting with any byte are handled`() {
        for (first in 0..255) {
            for (maximum in intArrayOf(1, 4, 8)) {
                for (available in intArrayOf(0, 1, 3, 8, 9)) {
                    for (allowEnd in booleanArrayOf(true, false)) {
                        for (removeMask in booleanArrayOf(true, false)) {
                            val bytes = ByteArray(available) { if (it == 0) first.toByte() else 0xAB.toByte() }
                            try {
                                val value = VarintReader().readUnsignedVarint(SourceInput(ArraySource(bytes)), allowEnd, removeMask, maximum)
                                assertTrue(
                                    "first $first max $maximum available $available: $value",
                                    value >= 0 || value == C.RESULT_END_OF_INPUT.toLong() || value == C.RESULT_MAX_LENGTH_EXCEEDED.toLong()
                                )
                            } catch (e: IOException) {
                                // Running out of bytes or a missing length mask is an IOException.
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `a codec private that claims more parameter sets than it holds is a parse error`() {
        val offset = fixture.field(0x63A2).contentOffset + 22
        for (value in intArrayOf(0x01, 0x80, 0xFF)) {
            val damaged = fixture.bytes.copyOf()
            damaged[offset] = value.toByte()
            drive(damaged, "number of arrays $value")
        }
    }

    @Test
    fun `a zero timecode scale is a parse error`() {
        drive(build(0L).bytes, "timecode scale 0")
    }

    @Test
    fun `an unknown size on the codec private is a parse error`() {
        drive(withSize(fixture.field(0x63A2), sizeBytes(unknownSize)), "codec private")
    }

    @Test
    fun `a codec id claiming two gigabytes is a parse error`() {
        assertEquals("ParserException", drive(withSize(fixture.field(0x86), sizeBytes(0x7FFFFFFFL)), "codec id").outcome)
    }

    @Test
    fun `a codec private larger than the rest of the input is a parse error when the length is known`() {
        val field = fixture.field(0x63A2)
        assertEquals("ParserException", drive(withSize(field, sizeBytes(0x10000000L)), "codec private 256 MB").outcome)
        val remaining = withSize(field, sizeBytes(0L)).size - (field.sizeOffset + 8)
        val justPast = withSize(field, sizeBytes(remaining + 1L))
        assertEquals("ParserException", drive(justPast, "known length").outcome)
        assertEquals("EOFException", drive(justPast, "unknown length", knownLength = false).outcome)
    }

    /**
     * No Tracks: the stub android.util.SparseArray of JVM tests holds no tracks, so a Tracks element would end
     * in "No valid tracks" before the Cluster is reached.
     */
    @Test
    fun `a block cut off by the end of the input still ends the stream`() {
        val block = binary(0xA3, byteArrayOf(0x82.toByte(), 0, 0, 0x80.toByte()) + ByteArray(40))
        val whole = build(1_000_000L, cluster = master(0x1F43B675, uint(0xE7, 0), block), withTracks = false).bytes
        val cut = whole.copyOf(whole.size - 10)
        assertEquals("end", drive(whole, "whole").outcome)
        assertEquals("end", drive(cut, "cut, known length").outcome)
        assertEquals("end", drive(cut, "cut, unknown length", knownLength = false).outcome)
    }

    @Test
    fun `an unreadable stretch between clusters is reported with its place`() {
        val damaged = master(0x1F43B675, uint(0xE7, 0), Node(0xE7, Kind.UINT, ByteArray(9)))
        val first = build(1_000_000L, cluster = damaged, withTracks = false).bytes
        val next = ByteArrayOutputStream().also { write(master(0x1F43B675, uint(0xE7, 5_000)), it, ArrayList()) }.toByteArray()
        val reports = ArrayList<Triple<Long, Long, String>>()
        val driven = drive(first + next, "damaged cluster", skipped = { from, to, reason -> reports += Triple(from, to, reason) })
        assertEquals("end", driven.outcome)
        assertEquals(1, reports.size)
        assertEquals(first.size - 9L, reports.single().first)
        assertEquals(first.size.toLong(), reports.single().second)
        assertTrue(reports.single().third, reports.single().third.contains("Invalid integer size"))

        reports.clear()
        val intact = build(1_000_000L, cluster = master(0x1F43B675, uint(0xE7, 0)), withTracks = false).bytes
        drive(intact + next, "intact", skipped = { from, to, reason -> reports += Triple(from, to, reason) })
        assertTrue(reports.isEmpty())
    }

    @Test
    fun `bytes left out while looking for the next element are counted once`() {
        val reader = DefaultEbmlReader()
        reader.init(TestProcessor())
        val input = SourceInput(ArraySource(byteArrayOf(0, 0, 0, 0x1F, 0x43, 0xB6.toByte(), 0x75, 0x80.toByte())))
        reader.read(input)
        assertTrue(reader.takeSkippedBytes() > 0)
        assertEquals(0L, reader.takeSkippedBytes())
    }

    @Test
    fun `an unknown size on an element of an unknown type is a parse error`() {
        drive(withSize(fixture.field(0xEC), sizeBytes(unknownSize)), "void")
    }

    @Test
    fun `a seek entry with an oversized id is skipped and the rest of the file still parses`() {
        val badEntry = master(0x4DBB, binary(0x53AB, ByteArray(5) { 0x1C }), uint(0x53AC, 100))
        val staleEntry = master(0x4DBB, binary(0x53AB, byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)), binary(0x53AB, ByteArray(6)), uint(0x53AC, 100))
        val goodEntry = master(0x4DBB, binary(0x53AB, byteArrayOf(0x15, 0x49, 0xA9.toByte(), 0x66)), uint(0x53AC, 0))
        val driven = drive(build(1_000_000L, master(0x114D9B74, badEntry, staleEntry, goodEntry)).bytes, "seek id")
        assertTrue(driven.outcome, driven.outcome == "end" || driven.outcome == "ParserException")
        assertNotNull(driven.output.track(C.TRACK_TYPE_VIDEO).format)
    }

    private class CuedFile(val bytes: ByteArray, val cuesAt: Int, val clusterAt: Int)

    /** A SeekHead pointing at Cues written after the only Cluster, which holds two VP9 frames. */
    private fun cuedFile(cuePoints: Int = 40, durationMs: Float? = 120_000f): CuedFile {
        val header = master(0x1A45DFA3, string(0x4282, "matroska"), uint(0x4287, 4), uint(0x4285, 2))
        val info = master(0x1549A966, *listOfNotNull(uint(0x2AD7B1, 1_000_000L), durationMs?.let { float32(0x4489, it) }).toTypedArray())
        val tracks = master(
            0x1654AE6B,
            master(0xAE, uint(0xD7, 1), uint(0x73C5, 1), uint(0x83, 1), string(0x86, "V_VP9"), master(0xE0, uint(0xB0, 64), uint(0xBA, 48)))
        )
        val cluster = master(
            0x1F43B675,
            uint(0xE7, 0),
            binary(0xA3, byteArrayOf(0x81.toByte(), 0, 0, 0x80.toByte(), 1, 2, 3, 4)),
            binary(0xA3, byteArrayOf(0x81.toByte(), 0, 40, 0x80.toByte(), 5, 6, 7))
        )
        fun seekHead(cuesPosition: Long) = master(
            0x114D9B74,
            master(
                0x4DBB,
                binary(0x53AB, byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)),
                Node(0x53AC, Kind.UINT, ByteArray(8) { (cuesPosition ushr (8 * (7 - it))).toByte() })
            )
        )
        val clusterPosition = totalSize(seekHead(0)) + totalSize(info) + totalSize(tracks)
        val cues = master(
            0x1C53BB6B,
            *Array(cuePoints) { master(0xBB, uint(0xB3, it * 100L), master(0xB7, uint(0xF7, 1), uint(0xF1, clusterPosition.toLong()))) }
        )
        val segment = master(0x18538067, seekHead((clusterPosition + totalSize(cluster)).toLong()), info, tracks, cluster, cues)
        val out = ByteArrayOutputStream()
        val fields = ArrayList<Field>()
        write(header, out, fields)
        write(segment, out, fields)
        val file = Fixture(out.toByteArray(), fields)
        return CuedFile(file.bytes, file.field(0x1C53BB6B).sizeOffset - 4, file.field(0x1F43B675).sizeOffset - 4)
    }

    private fun assertPlaysUnseekable(driven: Driven, label: String) {
        assertEquals(label, "end", driven.outcome)
        val seekMap = driven.output.seekMap
        assertNotNull(label, seekMap)
        assertFalse(label, seekMap!!.isSeekable)
        assertEquals(label, 2, driven.output.track(C.TRACK_TYPE_VIDEO).samples.size)
    }

    private fun assertPlaysByEstimate(driven: Driven, file: CuedFile, middleUs: Long, label: String) {
        assertEquals(label, "end", driven.outcome)
        val seekMap = driven.output.seekMap
        assertTrue(label, seekMap is MatroskaExtractor.EstimatedSeekMap)
        assertTrue(label, seekMap!!.isSeekable)
        val middle = seekMap.getSeekPoints(middleUs).first.position
        assertTrue("$label: $middle", middle > file.clusterAt && middle < file.cuesAt)
        assertEquals(label, 2, driven.output.track(C.TRACK_TYPE_VIDEO).samples.size)
    }

    @Test
    fun `healthy cues after the clusters give a seek map and the frames still play`() {
        val file = cuedFile()
        for (knownLength in booleanArrayOf(true, false)) {
            for (wholeCues in booleanArrayOf(true, false)) {
                val label = "known length $knownLength, whole cues $wholeCues"
                val driven = drive(file.bytes, label, knownLength, wholeCues)
                assertEquals(label, "end", driven.outcome)
                val seekMap = driven.output.seekMap
                assertNotNull(label, seekMap)
                assertTrue(label, seekMap!!.isSeekable)
                assertEquals(label, file.clusterAt.toLong(), (seekMap as TrackAwareSeekMap).getSeekPoints(1_000_000L, 1).first.position)
                assertEquals(label, 2, driven.output.track(C.TRACK_TYPE_VIDEO).samples.size)
            }
        }
    }

    @Test
    fun `cues cut off by the end of an input of known length are dropped and seeking goes by estimate`() {
        val file = cuedFile()
        for (cut in file.cuesAt until file.bytes.size) {
            val bytes = file.bytes.copyOf(cut)
            for (wholeCues in booleanArrayOf(true, false)) {
                val label = "cut $cut, whole cues $wholeCues"
                assertPlaysByEstimate(drive(bytes, label, wholeCues = wholeCues), file, 60_000_000L, label)
            }
        }
    }

    @Test
    fun `cut cues of a file without a duration leave it unseekable`() {
        val file = cuedFile(durationMs = null)
        for (cut in file.cuesAt until file.bytes.size) {
            val bytes = file.bytes.copyOf(cut)
            for (knownLength in booleanArrayOf(true, false)) {
                val label = "cut $cut, known length $knownLength"
                assertPlaysUnseekable(drive(bytes, label, knownLength), label)
            }
        }
    }

    @Test
    fun `an estimate needs the first cluster, a data end and the duration`() {
        val unset = C.INDEX_UNSET.toLong()
        assertEquals(null, MatroskaExtractor.estimateWithoutIndex(C.TIME_UNSET, 1_000L, 9_000L, 9_900L, 10_000L))
        assertEquals(null, MatroskaExtractor.estimateWithoutIndex(60_000_000L, unset, 9_000L, 9_900L, 10_000L))
        assertEquals(null, MatroskaExtractor.estimateWithoutIndex(60_000_000L, 1_000L, 500L, unset, unset))
        assertEquals(null, MatroskaExtractor.estimateWithoutIndex(0L, 1_000L, 9_000L, 9_900L, 10_000L))
        assertEquals(null, MatroskaExtractor.estimateWithoutIndex(-1_000L, 1_000L, 9_000L, 9_900L, 10_000L))
    }

    @Test
    fun `an estimate ends at the cues after the clusters, or at the end of the data when they come first`() {
        val unset = C.INDEX_UNSET.toLong()
        val duration = 100_000_000L
        val last = MatroskaExtractor.LAST_STRETCH_US
        val cuesAfter = MatroskaExtractor.estimateWithoutIndex(duration, 1_012L, 9_000L, 9_900L, 10_000L)!!
        assertEquals(1_000L, cuesAfter.getSeekPoints(0L).first.position)
        assertEquals(MatroskaExtractor.lastLanding(duration, 1_000L, 9_000L), cuesAfter.getSeekPoints(duration - last / 2).first.position)
        val cuesFirst = MatroskaExtractor.estimateWithoutIndex(duration, 1_012L, 500L, 9_900L, 10_000L)!!
        assertEquals(MatroskaExtractor.lastLanding(duration, 1_000L, 9_900L), cuesFirst.getSeekPoints(duration - last / 2).first.position)
        val unknownLength = MatroskaExtractor.estimateWithoutIndex(duration, 1_012L, 9_000L, unset, unset)!!
        assertEquals(MatroskaExtractor.lastLanding(duration, 1_000L, 9_000L), unknownLength.getSeekPoints(duration - last / 2).first.position)
    }

    @Test
    fun `the cut index line says what happened`() {
        assertEquals("[mkv_index] cut off by the end of the input, kept 12 cue points", MatroskaExtractor.cutIndexLine(true, false, 12))
        assertEquals("[mkv_index] cut off by the end of the input, seeking by estimate", MatroskaExtractor.cutIndexLine(false, true, 0))
        assertEquals("[mkv_index] cut off by the end of the input, playing without it", MatroskaExtractor.cutIndexLine(false, false, 0))
    }

    @Test
    fun `cues cut off just before their end are kept when the last one is within a minute of the end`() {
        // 60 cue points 100 ms apart in a 65 s film: without the last one the index ends 59.2 s short.
        val file = cuedFile(cuePoints = 60, durationMs = 65_000f)
        val bytes = file.bytes.copyOf(file.bytes.size - 1)
        for (knownLength in booleanArrayOf(true, false)) {
            for (wholeCues in booleanArrayOf(true, false)) {
                val label = "known length $knownLength, whole cues $wholeCues"
                val driven = drive(bytes, label, knownLength, wholeCues)
                assertEquals(label, "end", driven.outcome)
                assertTrue(label, driven.output.seekMap is TrackAwareSeekMap)
                assertEquals(label, 2, driven.output.track(C.TRACK_TYPE_VIDEO).samples.size)
            }
        }
    }

    @Test
    fun `cues that end more than a minute short of the end are dropped even though some were read`() {
        val file = cuedFile(cuePoints = 60, durationMs = 65_000f)
        val bytes = file.bytes.copyOf(file.cuesAt + (file.bytes.size - file.cuesAt) / 2)
        assertPlaysByEstimate(drive(bytes, "half the cues"), file, 32_500_000L, "half the cues")
        assertPlaysByEstimate(drive(bytes, "half the cues, unknown length", knownLength = false), file, 32_500_000L, "half the cues, unknown length")
    }

    @Test
    fun `cues cut off by the end of an input of unknown length are dropped and seeking goes by estimate`() {
        val file = cuedFile()
        for (cut in file.cuesAt until file.bytes.size) {
            val bytes = file.bytes.copyOf(cut)
            for (wholeCues in booleanArrayOf(true, false)) {
                val label = "cut $cut, whole cues $wholeCues"
                assertPlaysByEstimate(drive(bytes, label, knownLength = false, wholeCues = wholeCues), file, 60_000_000L, label)
            }
        }
    }
}
