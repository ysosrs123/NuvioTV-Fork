package com.nuvio.tv.core.player

import android.os.SystemClock
import android.util.Log

/** Bytes something holds now. The memory rules read the speed-up pieces through it, whatever counts them. */
fun interface HeldBytes {
    fun bytes(): Long
}

/**
 * The most a stock buffer may hold. Its bytes sit in the Java heap, where the film shares a fixed allowance with
 * everything else Arc keeps. A reserve of the allowance always stays free. The buffer also stops at a share of the
 * allowance, and on a box under 1.5 GB at what the box can give it now, but those two yield while less than the load
 * control's minimum is buffered ahead, so they can never starve playback.
 */
class StockBufferCeiling(
    private val heapLimitBytes: () -> Long = { Runtime.getRuntime().maxMemory() },
    private val heapUsedBytes: () -> Long = { Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } },
    /** Speed-up pieces kept in the Java heap; they are native unless that allocation failed. */
    private val heapPieceBytes: HeldBytes = HeldBytes { 0L },
    /** What the box can give the buffer now, given everything the allocator holds; negative for no limit. */
    private val boxCap: (footprintBytes: Long) -> Long = { -1L },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    /** The size this film starts with on a box short of memory ([startSize]); negative for no limit. */
    @Volatile var startCapBytes: Long = -1L,
) {
    @Volatile private var readAtMs = Long.MIN_VALUE
    @Volatile private var boxReadAtMs = Long.MIN_VALUE
    @Volatile private var shareBytes = Long.MAX_VALUE
    @Volatile private var reserveBytes = Long.MAX_VALUE
    @Volatile private var boxBytes = -1L
    @Volatile private var told = false

    private fun refresh(footprintBytes: Long) {
        val now = clock()
        if (readAtMs == Long.MIN_VALUE || now - readAtMs !in 0 until READ_EVERY_MS) {
            val limit = heapLimitBytes()
            val pieces = heapPieceBytes.bytes()
            shareBytes = shareBytes(limit, pieces)
            reserveBytes = reserveBytes(limit, heapUsedBytes(), footprintBytes, pieces)
            readAtMs = now
        }
        if (boxReadAtMs == Long.MIN_VALUE || now - boxReadAtMs !in 0 until BOX_READ_EVERY_MS) {
            boxBytes = runCatching { boxCap(footprintBytes) }.getOrDefault(-1L)
            boxReadAtMs = now
        }
    }

    /**
     * Whether loading stops at [heldBytes]. [footprintBytes] is everything the allocator holds, idle memory included.
     * With [lowAhead] (less than the minimum buffered ahead) only the reserve counts.
     */
    fun reached(heldBytes: Long, footprintBytes: Long, lowAhead: Boolean): Boolean {
        refresh(footprintBytes)
        val stop = heldBytes >= reserveBytes ||
            (!lowAhead && (heldBytes >= shareBytes || (boxBytes >= 0L && heldBytes >= boxBytes) ||
                (startCapBytes >= 0L && heldBytes >= startCapBytes)))
        if (stop && !told) {
            told = true
            Log.i(TAG, "BUFFER_GATE: stock ceiling heldMb=${heldBytes / MB} shareMb=${shareBytes / MB} " +
                "reserveMb=${reserveBytes / MB} boxMb=${if (boxBytes < 0L) "none" else (boxBytes / MB).toString()} " +
                "startMb=${if (startCapBytes < 0L) "none" else (startCapBytes / MB).toString()} " +
                "lowAhead=$lowAhead")
        }
        return stop
    }

    companion object {
        private const val TAG = "StockBufferCeiling"
        private const val MB = 1024L * 1024L

        /** The buffer and the pieces together take no more than this share of the heap allowance. */
        const val SHARE_PERCENT = 45L
        /** Kept free of the allowance whatever else fills it. */
        const val RESERVE_PERCENT = 15L
        /** A film always gets this much, or it could not play at all. */
        const val MIN_BYTES = 32L * MB
        const val READ_EVERY_MS = 250L
        /** The box's free memory is read less often: it is a call into the system. */
        const val BOX_READ_EVERY_MS = 5_000L

        private fun noLimit(heapLimitBytes: Long) = heapLimitBytes <= 0L || heapLimitBytes == Long.MAX_VALUE

        fun shareBytes(heapLimitBytes: Long, heapPieceBytes: Long): Long {
            if (noLimit(heapLimitBytes)) return Long.MAX_VALUE
            return (heapLimitBytes * SHARE_PERCENT / 100 - heapPieceBytes.coerceAtLeast(0L)).coerceAtLeast(MIN_BYTES)
        }

        fun reserveBytes(heapLimitBytes: Long, heapUsedBytes: Long, footprintBytes: Long, heapPieceBytes: Long): Long {
            if (noLimit(heapLimitBytes)) return Long.MAX_VALUE
            val pieces = heapPieceBytes.coerceAtLeast(0L)
            val others = (heapUsedBytes - footprintBytes.coerceAtLeast(0L) - pieces).coerceAtLeast(0L)
            return (heapLimitBytes - heapLimitBytes * RESERVE_PERCENT / 100 - others - pieces).coerceAtLeast(MIN_BYTES)
        }

        /** The smaller of [shareBytes] and [reserveBytes]: where a buffer with enough buffered ahead stops. */
        fun ceilingBytes(heapLimitBytes: Long, heapUsedBytes: Long, footprintBytes: Long, heapPieceBytes: Long): Long =
            minOf(shareBytes(heapLimitBytes, heapPieceBytes), reserveBytes(heapLimitBytes, heapUsedBytes, footprintBytes, heapPieceBytes))

        /**
         * Boxes under [BufferSizing.PIECE_CAP_RAM_BYTES]: what [BufferSizing.sizedBudgetMb] gives a buffer of
         * [stockTargetMb] with the memory free now and [heldByBufferMb] counted back. Negative on bigger boxes, with
         * room for the full target, and while the free memory cannot be read.
         */
        fun boxCapBytes(
            totalRamBytes: Long,
            free: BufferSizing.FreeMemory?,
            heldByBufferMb: Int,
            fourKInAppMemory: Boolean,
            floorMb: Int,
            stockTargetMb: Int = STOCK_TARGET_MB,
        ): Long {
            if (totalRamBytes !in 1 until BufferSizing.PIECE_CAP_RAM_BYTES || free == null) return -1L
            val sized = BufferSizing.sizedBudgetMb(stockTargetMb, free, 0, heldByBufferMb, fourKInAppMemory, floorMb)
            return if (sized >= stockTargetMb) -1L else sized * MB
        }

        /** What a film's stock buffer starts with and why; [sizedMb] equals [stockMb] when nothing changes. */
        data class StartSize(val stockMb: Int, val sizedMb: Int, val why: String) {
            val capBytes: Long get() = if (sizedMb >= stockMb) -1L else sizedMb * MB
        }

        /** Boxes from [BufferSizing.PIECE_CAP_RAM_BYTES] up to [BufferSizing.SWAP_SIZING_RAM_BYTES]. */
        fun sizesStart(totalRamBytes: Long): Boolean =
            totalRamBytes >= BufferSizing.PIECE_CAP_RAM_BYTES && BufferSizing.swapSizesStart(totalRamBytes)

        /**
         * The stock buffer's size at a film's start on a box of [sizesStart]. It is smaller only with swap used up and
         * too little memory for the full buffer, the decoder and [engineMb] (what the Usenet engine may still take)
         * above the low-memory line, and then by no more than what is missing.
         */
        fun startSize(
            totalRamBytes: Long,
            free: BufferSizing.FreeMemory?,
            engineMb: Int,
            heldByBufferMb: Int,
            fourKInAppMemory: Boolean,
            bitrateBps: Long,
            stockMb: Int = STOCK_TARGET_MB,
        ): StartSize {
            if (!sizesStart(totalRamBytes)) return StartSize(stockMb, stockMb, "other_box")
            if (free == null) return StartSize(stockMb, stockMb, "memory_unknown")
            if (!BufferSizing.swapUsedUp(free)) return StartSize(stockMb, stockMb, "swap_left")
            // The wider margin for a used-up swap is where the memory keeper cuts; it does not cut stock buffers.
            val sized = BufferSizing.sizedBudgetMb(
                stockMb, free.copy(swapFreeMb = -1L), engineMb, heldByBufferMb, fourKInAppMemory, startFloorMb(bitrateBps),
            )
            return StartSize(stockMb, sized, if (sized < stockMb) "short" else "room")
        }

        const val START_FLOOR_SECONDS = 8L
        /** [START_FLOOR_SECONDS] at 100 Mbit/s. */
        const val START_FLOOR_MAX_MB = 96

        /** The least a film starts with: [START_FLOOR_SECONDS] of it, at 80 Mbit/s while its bitrate is not known. */
        fun startFloorMb(bitrateBps: Long): Int {
            val rate = if (bitrateBps > 0L) bitrateBps / 8L else BufferSizing.DEFAULT_BACK_BUFFER_BYTES_PER_SECOND
            return ((rate * START_FLOOR_SECONDS + MB - 1) / MB)
                .coerceIn(BufferSizing.MIN_SIZED_BUFFER_MB.toLong(), START_FLOOR_MAX_MB.toLong()).toInt()
        }

        /** Media3's own target for a film with one video and one audio track, rounded up. */
        const val STOCK_TARGET_MB = 138
    }
}
