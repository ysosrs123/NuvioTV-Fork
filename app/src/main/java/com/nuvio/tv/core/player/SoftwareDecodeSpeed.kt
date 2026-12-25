package com.nuvio.tv.core.player

import android.os.Process
import android.util.Log
import java.io.File

/**
 * Whether the box is quick enough for MPV to decode heavy video in software at real time. Measured at 1080p HEVC Range
 * Extensions: an AM9 Pro (Cortex-A510 at 2.4 GHz) keeps real time with cores to spare, a Fire TV Stick 4K Max (A55 at
 * 2.0 GHz) plays at 0.6 to 0.75 speed with cores idle, so single-core speed decides it. A box qualifies with a core
 * clocked at [FAST_CORE_KHZ] or more, or with a big core (Cortex-A7x or X). The clock only counts in a 64-bit process:
 * FFmpeg's 10-bit code is mostly plain C on 32-bit ARM, and a 32-bit box of that chip family lost near half the frames.
 * Read once, logged once.
 */
object SoftwareDecodeSpeed {
    const val FAST_CORE_KHZ = 2_200_000L
    private const val TAG = "SoftwareDecodeSpeed"

    /** Cortex-A72 to A78, A710 to A725, X1 to X925 (ARM's MIDR part numbers). */
    private val BIG_CORE_PARTS = setOf(
        0xd08, 0xd09, 0xd0a, 0xd0b, 0xd0d, 0xd0e, 0xd41, 0xd44, 0xd47, 0xd48, 0xd4b, 0xd4d, 0xd4e, 0xd81, 0xd82, 0xd85, 0xd87
    )

    fun keepsUp(topCoreKhz: Long?, cpuParts: Set<Int>, is64Bit: Boolean): Boolean =
        (is64Bit && (topCoreKhz ?: 0L) >= FAST_CORE_KHZ) || cpuParts.any { it in BIG_CORE_PARTS }

    private val PART_LINE = Regex("^CPU part\\s*:\\s*0x([0-9a-fA-F]+)")

    fun partsFromCpuInfo(lines: Sequence<String>): Set<Int> =
        lines.mapNotNull { PART_LINE.find(it)?.groupValues?.get(1)?.toIntOrNull(16) }.toSet()

    val boxKeepsUp: Boolean by lazy {
        val topKhz = runCatching {
            File("/sys/devices/system/cpu").listFiles { f -> f.name.matches(Regex("cpu[0-9]+")) }.orEmpty()
                .mapNotNull { File(it, "cpufreq/cpuinfo_max_freq").takeIf(File::canRead)?.readText()?.trim()?.toLongOrNull() }
                .maxOrNull()
        }.getOrNull()
        val parts = runCatching { File("/proc/cpuinfo").useLines { partsFromCpuInfo(it) } }.getOrDefault(emptySet())
        val is64Bit = Process.is64Bit()
        keepsUp(topKhz, parts, is64Bit).also {
            Log.i(TAG, "SOFT_DECODE_SPEED: keepsUp=$it topCoreKhz=$topKhz is64Bit=$is64Bit parts=${parts.joinToString { p -> "0x%x".format(p) }}")
        }
    }
}
