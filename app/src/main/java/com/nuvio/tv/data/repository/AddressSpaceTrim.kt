package com.nuvio.tv.data.repository

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.core.image.PictureMemoryRelease
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.thumbnail.ThumbNative

/**
 * A 32-bit process (the Google TV Streamer runs Arc as one) has 4 GB of address space in all. After a long session the
 * allocator and the picture caches keep much of it reserved; a picture or a thread that needs one free stretch then
 * cannot be mapped and Arc crashes on Home. While nothing plays and the space runs low, the pictures held in memory are
 * let go and the allocator is asked to hand freed memory back.
 */
internal object AddressSpaceTrim {
    const val LOW_GAP_MB = 256L
    const val HIGH_USE_PERCENT = 83L
    const val MIN_INTERVAL_MS = 10L * 60 * 1000
    private const val TAG = "AddressSpaceTrim"

    @Volatile private var lastTrimMs = Long.MIN_VALUE / 2

    fun due(
        is64Bit: Boolean,
        playing: Boolean,
        usedMb: Long,
        limitMb: Long,
        largestGapMb: Long,
        nowMs: Long,
        lastTrimMs: Long,
    ): Boolean {
        if (is64Bit || playing || nowMs - lastTrimMs < MIN_INTERVAL_MS) return false
        val nearLimit = limitMb > 0 && usedMb * 100 >= limitMb * HIGH_USE_PERCENT
        return largestGapMb in 0 until LOW_GAP_MB || nearLimit
    }

    fun runIfDue(context: Context, playing: Boolean) {
        if (android.os.Process.is64Bit() || playing) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrimMs < MIN_INTERVAL_MS) return
        val before = read(false) ?: return
        val limitMb = runCatching { BufferSizing.addressSpaceLimit32BitMb }.getOrDefault(0L)
        if (!due(false, playing, before.usedMb, limitMb, before.largestGapMb, now, lastTrimMs)) return
        lastTrimMs = now
        PictureMemoryRelease.releaseForAddressSpace(context)
        Runtime.getRuntime().gc()
        // Loading the library only for this would take more address space than it gives back.
        val purged = ThumbNative.available && runCatching { ThumbNative.nativePurge() }.isSuccess
        val after = read(true)
        Log.i(
            TAG,
            "ADDRESS_SPACE_TRIM: usedMb ${before.usedMb}->${after?.usedMb ?: -1} " +
                "largestGapMb ${before.largestGapMb}->${after?.largestGapMb ?: -1} limitMb=$limitMb " +
                "maps ${before.maps}->${after?.maps ?: -1} purged=$purged"
        )
    }

    private data class Space(val usedMb: Long, val largestGapMb: Long, val maps: Int)

    private fun read(force: Boolean): Space? {
        val reading = AddressSpaceSample.read(SystemClock.elapsedRealtime(), force) ?: return null
        val facts = reading.facts ?: return null
        return Space(reading.usedMb, facts.largestGapMb, facts.maps)
    }
}
