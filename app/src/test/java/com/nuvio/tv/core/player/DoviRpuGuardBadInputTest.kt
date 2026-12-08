package com.nuvio.tv.core.player

import com.nuvio.tv.core.player.DoviRpuGuard.Verdict
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DoviRpuGuardBadInputTest {
    private class Case(val escaped: Boolean, val bytes: ByteArray)

    private val cases: Map<String, Case> by lazy {
        javaClass.classLoader!!.getResourceAsStream("dovi/rpu-guard-cases.txt")!!.bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val fields = line.trim().split(Regex("\\s+"))
                val hex = fields[4]
                fields[0] to Case(fields[3] == "1", ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
            }
    }

    private val plain: ByteArray get() = cases.getValue("p8-plain").bytes

    /** [body] runs from the start byte up to the checksum; the checksum and the end byte are added. */
    private fun sealed(body: ByteArray): ByteArray {
        val data = body.copyOf(body.size + 5)
        val crc = DoviRpuGuard.crc32Mpeg2(data, 1, body.size)
        data[body.size] = (crc ushr 24).toByte()
        data[body.size + 1] = (crc ushr 16).toByte()
        data[body.size + 2] = (crc ushr 8).toByte()
        data[body.size + 3] = crc.toByte()
        data[body.size + 4] = 0x80.toByte()
        return data
    }

    private fun check(data: ByteArray, escaped: Boolean, label: String): DoviRpuGuard.Result {
        val result = DoviRpuGuard.check(data, escaped = escaped)
        if (result.verdict == Verdict.OK) {
            assertTrue("$label: profile ${result.profile}", result.profile in 0..8)
        } else {
            assertEquals("$label: ${result.verdict}", -1, result.profile)
        }
        return result
    }

    @Test
    fun `sealing the plain RPU without its checksum gives back the same verdict`() {
        val body = plain.copyOf(plain.size - 5)
        assertEquals(DoviRpuGuard.Result(Verdict.OK, 8), DoviRpuGuard.check(sealed(body), escaped = false))
    }

    @Test
    fun `every cut of a valid RPU is refused`() {
        for ((name, case) in cases) {
            if (case.bytes.size < 100) continue
            val full = DoviRpuGuard.check(case.bytes, escaped = case.escaped)
            if (full.verdict != Verdict.OK) continue
            for (cut in 0 until case.bytes.size) {
                val result = check(case.bytes.copyOf(cut), case.escaped, "$name cut $cut")
                assertTrue("$name cut $cut", result.verdict != Verdict.OK)
            }
        }
    }

    @Test
    fun `every cut with a rewritten checksum is handled`() {
        for (length in 1..plain.size - 5) {
            check(sealed(plain.copyOf(length)), escaped = false, label = "length $length")
        }
    }

    @Test
    fun `single changed bytes with a rewritten checksum are handled`() {
        val random = Random(5001)
        val verdicts = HashSet<Verdict>()
        repeat(3000) { round ->
            val body = plain.copyOf(plain.size - 5)
            repeat(1 + random.nextInt(3)) {
                body[1 + random.nextInt(body.size - 1)] = random.nextInt(256).toByte()
            }
            verdicts += check(sealed(body), escaped = false, label = "round $round").verdict
        }
        val early = setOf(Verdict.BAD_CRC, Verdict.TOO_SHORT, Verdict.BAD_START, Verdict.NO_END_BYTE)
        assertTrue("$verdicts", Verdict.OK in verdicts)
        assertTrue("$verdicts", verdicts.any { it !in early })
    }

    @Test
    fun `random bodies behind a valid header and checksum are handled`() {
        val random = Random(5002)
        val verdicts = HashSet<Verdict>()
        repeat(3000) { round ->
            val header = plain.copyOf(6 + random.nextInt(26))
            val tail = ByteArray(random.nextInt(200)).also(random::nextBytes)
            val data = sealed(header + tail)
            verdicts += check(data, escaped = false, label = "round $round plain").verdict
            check(data, escaped = true, label = "round $round escaped")
        }
        val early = setOf(Verdict.BAD_CRC, Verdict.TOO_SHORT, Verdict.BAD_START, Verdict.NO_END_BYTE)
        assertTrue("$verdicts", verdicts.any { it !in early })
    }

    @Test
    fun `changed bytes in the escaped RPUs are handled`() {
        val random = Random(5003)
        val names = listOf("p5", "p7", "p8", "p8-no-cmv40")
        repeat(2000) { round ->
            val name = names[random.nextInt(names.size)]
            val data = BadInput.damage(random, cases.getValue(name).bytes)
            check(data, escaped = true, label = "round $round $name")
            check(data, escaped = false, label = "round $round $name bare")
        }
    }

    @Test
    fun `random bytes of up to 64 are handled`() {
        val random = Random(5004)
        val shaped = intArrayOf(0, 0, 1, 25, 8, 9, 124, 0x80, 3)
        repeat(3000) { round ->
            val size = random.nextInt(65)
            val bytes = ByteArray(size).also(random::nextBytes)
            val alphabet = BadInput.randomFrom(random, size, shaped)
            for (escaped in booleanArrayOf(true, false)) {
                check(bytes, escaped, "round $round random")
                check(alphabet, escaped, "round $round shaped")
            }
        }
    }

    @Test
    fun `ranges outside the array are refused as too short`() {
        val data = plain
        val offsets = intArrayOf(Int.MIN_VALUE, -1, 0, 1, data.size - 24, data.size, data.size + 1, Int.MAX_VALUE)
        val lengths = intArrayOf(
            Int.MIN_VALUE, -1, 0, 24, 25, data.size, data.size + 1,
            DoviRpuGuard.MAX_RPU_BYTES, DoviRpuGuard.MAX_RPU_BYTES + 1, Int.MAX_VALUE
        )
        for (offset in offsets) {
            for (length in lengths) {
                val result = DoviRpuGuard.check(data, offset, length, escaped = false)
                if (result.verdict == Verdict.OK) {
                    assertTrue("$offset $length", result.profile in 0..8)
                } else {
                    assertEquals("$offset $length", -1, result.profile)
                }
                val outside = offset < 0 || length < 25 || offset.toLong() > data.size.toLong() - length
                if (outside) assertEquals("$offset $length", Verdict.TOO_SHORT, result.verdict)
            }
        }
    }
}
