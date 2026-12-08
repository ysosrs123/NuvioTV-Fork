package com.nuvio.tv.core.player

import java.io.ByteArrayOutputStream
import java.util.Random

/** Builders and damage helpers for the bad-input tests. */
internal object BadInput {
    /** NAL types without a Dolby Vision or HDR10+ meaning whose header bytes are never zero. */
    val PLAIN_TYPES = intArrayOf(1, 2, 19, 20, 21, 32, 33, 34, 35, 36)

    /** Length field values that sit on the edges of what a reader has to cope with. */
    val HOSTILE_SIZES = intArrayOf(
        0, 1, 2, 0x7F, 0xFF, 0x7FFF, 0xFFFF, 0x00FFFFFF, 0x01000000, 0x40000000, 0x70000000, 0x7FFF0000,
        Int.MIN_VALUE, -1
    )

    /** A HEVC NAL: 2-byte header, then [payloadSize] bytes that are never zero. */
    fun hevcNal(type: Int, layerId: Int = 0, payloadSize: Int = 6): ByteArray {
        val nal = ByteArray(2 + payloadSize) { 0x11 }
        nal[0] = (((type and 0x3F) shl 1) or ((layerId shr 5) and 1)).toByte()
        nal[1] = (((layerId and 0x1F) shl 3) or 1).toByte()
        return nal
    }

    fun randomPlainNals(random: Random, maxNals: Int = 6): List<ByteArray> =
        List(1 + random.nextInt(maxNals)) {
            hevcNal(PLAIN_TYPES[random.nextInt(PLAIN_TYPES.size)], payloadSize = random.nextInt(40))
        }

    fun lengthDelimited(nlf: Int, nals: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for (nal in nals) {
            for (i in nlf - 1 downTo 0) out.write((nal.size ushr (i * 8)) and 0xFF)
            out.write(nal)
        }
        return out.toByteArray()
    }

    /** Annex B with a 4-byte start code where [longCodes] says so for the NAL at that index, else 3 bytes. */
    fun annexB(nals: List<ByteArray>, longCodes: List<Boolean>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((index, nal) in nals.withIndex()) {
            if (longCodes[index]) out.write(0)
            out.write(0)
            out.write(0)
            out.write(1)
            out.write(nal)
        }
        return out.toByteArray()
    }

    /** Offsets of the length fields of a well-framed length-delimited sample. */
    fun lengthFieldOffsets(sample: ByteArray, nlf: Int): List<Int> {
        val offsets = ArrayList<Int>()
        var pos = 0
        while (pos + nlf <= sample.size) {
            offsets += pos
            var size = 0
            for (i in 0 until nlf) size = (size shl 8) or (sample[pos + i].toInt() and 0xFF)
            pos += nlf + size
        }
        return offsets
    }

    fun withLengthField(sample: ByteArray, at: Int, nlf: Int, value: Int): ByteArray {
        val data = sample.copyOf()
        for (i in 0 until nlf) {
            if (at + i < data.size) data[at + i] = (value ushr (8 * (nlf - 1 - i))).toByte()
        }
        return data
    }

    /** One kind of damage chosen at random: a changed byte, a flipped bit, a cut tail, a repeated run, a zeroed run or a missing run. */
    fun damage(random: Random, source: ByteArray): ByteArray {
        if (source.isEmpty()) return source
        val data = source.copyOf()
        when (random.nextInt(6)) {
            0 -> data[random.nextInt(data.size)] = random.nextInt(256).toByte()
            1 -> {
                val i = random.nextInt(data.size)
                data[i] = (data[i].toInt() xor (1 shl random.nextInt(8))).toByte()
            }
            2 -> return data.copyOf(random.nextInt(data.size))
            3 -> {
                val from = random.nextInt(data.size)
                val to = from + 1 + random.nextInt(data.size - from)
                return data + data.copyOfRange(from, to)
            }
            4 -> {
                val from = random.nextInt(data.size)
                data.fill(0, from, minOf(data.size, from + 1 + random.nextInt(8)))
            }
            else -> {
                val from = random.nextInt(data.size)
                val to = minOf(data.size, from + 1 + random.nextInt(8))
                return data.copyOfRange(0, from) + data.copyOfRange(to, data.size)
            }
        }
        return data
    }

    fun randomFrom(random: Random, size: Int, alphabet: IntArray): ByteArray =
        ByteArray(size) { alphabet[random.nextInt(alphabet.size)].toByte() }

    /** Random bytes with 0xFF replaced, so no 4-byte length field can reach the largest positive int. */
    fun randomBytesWithoutFf(random: Random, size: Int): ByteArray {
        val data = ByteArray(size)
        random.nextBytes(data)
        for (i in data.indices) if (data[i] == 0xFF.toByte()) data[i] = 0xFE.toByte()
        return data
    }

    /**
     * (NAL type, layer id) of each NAL in a length-delimited sample, or null when the framing does not add up exactly.
     * An empty NAL is reported as type -1 when [allowEmpty] is set and counts as broken framing otherwise.
     */
    fun walkLengthDelimited(sample: ByteArray, length: Int, nlf: Int, allowEmpty: Boolean = false): List<Pair<Int, Int>>? {
        val nals = ArrayList<Pair<Int, Int>>()
        var pos = 0
        while (pos < length) {
            if (pos + nlf > length) return null
            var size = 0L
            for (i in 0 until nlf) size = (size shl 8) or (sample[pos + i].toLong() and 0xFF)
            val start = pos + nlf
            if (size < 0 || start + size > length) return null
            if (size == 0L) {
                if (!allowEmpty) return null
                nals += (-1 to 0)
            } else {
                val first = sample[start].toInt() and 0xFF
                val layer = if (size >= 2) ((first and 1) shl 5) or ((sample[start + 1].toInt() and 0xF8) ushr 3) else 0
                nals += ((first ushr 1) and 0x3F) to layer
            }
            pos = (start + size).toInt()
        }
        return nals
    }

    /** The bytes of a case from the shared RPU check cases. */
    fun guardCase(name: String): ByteArray {
        val line = BadInput::class.java.classLoader!!.getResourceAsStream("dovi/rpu-guard-cases.txt")!!
            .bufferedReader().readLines()
            .first { it.startsWith("$name ") }
        val hex = line.trim().split(Regex("\\s+"))[4]
        return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
