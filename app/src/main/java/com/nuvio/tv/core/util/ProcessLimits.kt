package com.nuvio.tv.core.util

import android.content.Context
import java.io.File

/**
 * Thread and request limits follow the box, not only the APK: a box sold as 3 GB that the update moved from the 32-bit
 * to the 64-bit APK keeps the limits the 32-bit APK gave it. A 3 GB box installed as 64-bit keeps the full limits.
 */
object ProcessLimits {
    /** Boxes sold as 2 GB report about 1.9 GiB, those sold as 3 GB about 2.9 GiB. */
    const val TWO_GB_CLASS_MAX_MB = 2_560L
    /** Boxes sold as 4 GB report about 3.7 GiB. */
    const val THREE_GB_CLASS_MAX_MB = 3_276L

    /** Kept across app updates and left out of Android's backup, so only this install's own history counts. */
    private const val RAN_32_BIT_MARKER = "process-ran-32-bit"

    @Volatile private var full: Boolean? = null

    fun isThreeGbClass(totalMb: Long): Boolean = totalMb in (TWO_GB_CLASS_MAX_MB + 1)..THREE_GB_CLASS_MAX_MB

    /** False for a 32-bit process, and for a 64-bit process on a 3 GB box that this install ran as 32-bit before. */
    fun usesFullLimits(is64Bit: Boolean, totalMb: Long, switchedFrom32Bit: Boolean): Boolean =
        is64Bit && !(switchedFrom32Bit && isThreeGbClass(totalMb))

    /** Reads or leaves the marker; the 64-bit read happens only on a 3 GB box. */
    fun switchedFrom32Bit(markerDir: File?, is64Bit: Boolean, totalMb: Long): Boolean {
        val marker = markerDir?.let { File(it, RAN_32_BIT_MARKER) } ?: return false
        return runCatching {
            if (!is64Bit) {
                if (!marker.exists()) marker.createNewFile()
                false
            } else {
                isThreeGbClass(totalMb) && marker.exists()
            }
        }.getOrDefault(false)
    }

    /** Returns whether this process gets the full limits. */
    fun record(context: Context, is64Bit: Boolean, totalMb: Long): Boolean {
        val switched = switchedFrom32Bit(runCatching { context.noBackupFilesDir }.getOrNull(), is64Bit, totalMb)
        return usesFullLimits(is64Bit, totalMb, switched).also { full = it }
    }

    val fullLimits: Boolean
        get() = full ?: runCatching { android.os.Process.is64Bit() }.getOrDefault(true)
}
