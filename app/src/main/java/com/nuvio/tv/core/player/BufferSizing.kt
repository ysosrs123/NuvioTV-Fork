package com.nuvio.tv.core.player

import android.app.ActivityManager
import android.content.Context

/**
 * Automatic playback buffer size: one size per box class, lowered at each player build to what the box has free.
 */
object BufferSizing {
    private const val MB = 1024L * 1024L
    private const val GB = 1024L * MB

    // Automatic buffer per box, by the total memory Android reports. The 1 GB and 1.5 GB sizes are scaled from 2 GB.
    const val BUFFER_1GB_BOX_MB = 100
    const val BUFFER_1_5GB_BOX_MB = 125
    const val BUFFER_2GB_BOX_MB = 200
    const val BUFFER_3GB_BOX_MB = 500
    const val BUFFER_4GB_BOX_MB = 1000
    const val BUFFER_6GB_BOX_MB = 1600
    const val BUFFER_8GB_BOX_MB = 2000

    /** Same edge as the 2 GB size above: boxes sold as 2 GB or less. */
    val SMALL_BOX_RAM_BYTES: Long = (2.3 * GB).toLong()

    /** Small boxes from here up cut a paused buffer only on a warning their own numbers back. */
    val PAUSED_CUT_PROOF_FROM_BYTES: Long = (1.8 * GB).toLong()

    const val SMALL_BOX_CONNECTIONS = 2
    const val NATIVE_MEMORY_CONNECTIONS = 4

    // Kept free above Android's low-memory line, so the box does not start killing apps and swapping.
    const val SYSTEM_MARGIN_MB = 100
    // Kept free when the buffer is sized at the start: Android closes idle apps to hold its own line, and the
    // memory keeper trims the buffer if the box really runs short later.
    const val SIZING_MARGIN_MB = 28
    // Still to come once the player is built: the video decoder and its pictures, about 140 MB on 2 GB boxes.
    // The native allocator's 32 MB arena is not reserved: it holds the first 32 MB of the buffer itself.
    const val VIDEO_OUTPUT_RESERVE_MB = 140
    // A 4K decoder whose pictures live in app memory (a Fire TV Stick 4K Max: no video memory pool the app can
    // read) took 195 to 240 MB at the first frame.
    const val VIDEO_OUTPUT_RESERVE_4K_MB = 220
    /** A bitrate only a 4K file carries; 1080p disc remuxes stay under 40 Mbit/s. */
    const val FOUR_K_BITRATE_BPS = 50_000_000L
    /** About 5 s of a 4K remux at 80 Mbit/s. */
    const val MIN_SIZED_BUFFER_MB = 50
    /**
     * MB a 32-bit process keeps free under its address-space limit for everything but the buffer, per 4096 MB of limit.
     * It comes from the old rule of thumb of a 3300 MB ceiling on 4096 MB and is scaled to the limit the box reports.
     */
    const val ADDRESS_SPACE_SPARE_MB_PER_4GB = 796L
    const val ADDRESS_SPACE_4GB_MB = 4_096L
    /** The least spare on any limit: a 2 GB split scales to about 400 MB, too little to start threads reliably. */
    const val ADDRESS_SPACE_MIN_SPARE_MB = 512L

    /**
     * The spare under a limit of [limitMb]: [ADDRESS_SPACE_SPARE_MB_PER_4GB] per 4096 MB, rounded to whole MB, and
     * never under [ADDRESS_SPACE_MIN_SPARE_MB].
     */
    fun addressSpaceSpareMb(limitMb: Long): Long =
        ((limitMb * ADDRESS_SPACE_SPARE_MB_PER_4GB + ADDRESS_SPACE_4GB_MB / 2) / ADDRESS_SPACE_4GB_MB)
            .coerceAtLeast(ADDRESS_SPACE_MIN_SPARE_MB)

    /** The buffer stops growing once the process uses this much of a [limitMb] limit. */
    fun addressSpaceCeilingMb(limitMb: Long): Long = limitMb - addressSpaceSpareMb(limitMb)

    /** Room the buffer leaves under its ceiling while thumbnail decodes ask for 32-bit address space. */
    const val THUMB_ADDRESS_RESERVE_MB = 100L
    /** The reserves are kept this long after thumbnails last asked. */
    const val THUMB_ADDRESS_WANT_MS = 60_000L
    @Volatile private var thumbAddressWantedAtMs = Long.MIN_VALUE

    fun noteThumbAddressWanted(nowMs: Long = System.nanoTime() / 1_000_000L) {
        thumbAddressWantedAtMs = nowMs
    }

    fun thumbAddressReserveMb(nowMs: Long = System.nanoTime() / 1_000_000L): Long {
        val at = thumbAddressWantedAtMs
        return if (at != Long.MIN_VALUE && nowMs - at in 0 until THUMB_ADDRESS_WANT_MS) THUMB_ADDRESS_RESERVE_MB else 0L
    }

    /** Memory the buffer gives back on a small 32-bit box while a thumbnail copy decodes next to a playing film. */
    const val THUMB_MEMORY_RESERVE_MB = 150L
    @Volatile private var thumbMemoryWantedAtMs = Long.MIN_VALUE

    fun noteThumbMemoryWanted(nowMs: Long = System.nanoTime() / 1_000_000L) {
        thumbMemoryWantedAtMs = nowMs
    }

    fun thumbMemoryReserveMb(nowMs: Long = System.nanoTime() / 1_000_000L): Long {
        val at = thumbMemoryWantedAtMs
        return if (at != Long.MIN_VALUE && nowMs - at in 0 until THUMB_ADDRESS_WANT_MS) THUMB_MEMORY_RESERVE_MB else 0L
    }

    /** The buffer keeper has made the buffer smaller for a thumbnail copy. */
    @Volatile var thumbMemoryReserveApplied: Boolean = false

    internal fun resetThumbAddressWantForTest() {
        thumbAddressWantedAtMs = Long.MIN_VALUE
        thumbMemoryWantedAtMs = Long.MIN_VALUE
    }

    /** 32-bit process: the buffer stops growing once the process uses this much of its address space. */
    val addressSpaceCeiling32BitMb: Long get() = addressSpaceCeilingMb(addressSpaceLimit32BitMb)
    val addressSpaceLimit32BitMb: Long by lazy { addressSpaceLimitMb() }

    /**
     * 1 GB boxes: under the same 1.15 GB edge as [BUFFER_1GB_BOX_MB]. Only these get [oneGbFloorMb]; every bigger box
     * keeps [MIN_SIZED_BUFFER_MB].
     */
    val ONE_GB_BOX_RAM_BYTES: Long = (1.15 * GB).toLong()
    const val ONE_GB_FLOOR_MIN_MB = 16
    const val ONE_GB_FLOOR_SECONDS = 8L
    /** 8 s at 24 Mbit/s while the bitrate is not known: covers 1080p web and most Blu-ray encodes. */
    const val ONE_GB_FLOOR_UNKNOWN_BITRATE_MB = 24

    /** The bitrate the back buffer is sized for while the film's is unknown, a 4K remux at about 80 Mbit/s. */
    const val DEFAULT_BACK_BUFFER_BYTES_PER_SECOND = 10L * MB
    /** 8 Mbit/s: a wrong file size cannot make the back buffer crowd out the buffer ahead. */
    private const val MIN_BACK_BUFFER_BYTES_PER_SECOND = 1L * MB
    /** Buffer ahead that the back buffer always leaves room for. */
    const val MIN_AHEAD_MS = 5_000L
    private const val MIN_AHEAD_SPARE_BYTES = 32L * MB

    /**
     * Loading for buffered time past the budget stops here: twice the budget (at least 32 MB over it) plus the back
     * buffer. A track that gives no samples near the play position keeps the buffered time short however much is held.
     */
    fun minAheadCeilingBytes(budgetBytes: Long, backBufferBytes: Long): Long {
        val budget = budgetBytes.coerceAtLeast(0L)
        return maxOf(2 * budget, budget + MIN_AHEAD_SPARE_BYTES) + backBufferBytes.coerceAtLeast(0L)
    }

    fun autoBufferMbForRam(totalMem: Long): Int = when {
        totalMem <= 0L -> BUFFER_2GB_BOX_MB
        totalMem < 1.15 * GB -> BUFFER_1GB_BOX_MB
        totalMem < 1.45 * GB -> BUFFER_1_5GB_BOX_MB
        totalMem < 2.3 * GB -> BUFFER_2GB_BOX_MB
        totalMem < 3.2 * GB -> BUFFER_3GB_BOX_MB
        totalMem < 4.8 * GB -> BUFFER_4GB_BOX_MB
        totalMem < 6.8 * GB -> BUFFER_6GB_BOX_MB
        else -> BUFFER_8GB_BOX_MB
    }

    fun addressSpaceUsedMbOn32Bit(): Long? {
        if (android.os.Process.is64Bit()) return null
        return runCatching {
            com.nuvio.tv.core.player.thumbnail.MemoryGovernor.parseVmSizeMb(java.io.File("/proc/self/status").readText())
        }.getOrNull()
    }

    /**
     * The top of user space the kernel gives this process: where the main stack ends, rounded up to 16 MB. The kernel
     * starts the stack at most 8 MB under that top, and the top sits on a 16 MB boundary. On 32-bit ARM it is 16 MB
     * under the kernel's PAGE_OFFSET. Read from /proc/self/maps; 4096 when there is no stack line.
     */
    fun addressSpaceLimitMb(): Long = runCatching {
        java.io.File("/proc/self/maps").useLines { limitFromMaps(it) }
    }.getOrNull() ?: ADDRESS_SPACE_4GB_MB

    internal fun limitFromMaps(lines: Sequence<String>): Long? {
        val stack = lines.firstOrNull { it.trimEnd().endsWith("[stack]") } ?: return null
        val end = stack.substringBefore(' ').substringAfter('-').toLongOrNull(16) ?: return null
        val step = 16L * 1024 * 1024
        val rounded = ((end + step - 1) / step) * step
        return (rounded / (1024L * 1024L)).coerceIn(1024L, ADDRESS_SPACE_4GB_MB)
    }

    fun isSmallBox(totalMem: Long): Boolean = totalMem <= 0L || totalMem < SMALL_BOX_RAM_BYTES

    /** Under 1.5 GB, the same edge as Home's small level: the speed-up pieces may hold no more than the buffer. */
    const val PIECE_CAP_RAM_BYTES = 1_536L * MB

    /** Boxes sold as 3 GB or less: a film starts small when swap is used up and memory is near the line. */
    val SWAP_SIZING_RAM_BYTES: Long = (3.2 * GB).toLong()

    fun capsSpeedupPieces(totalMem: Long): Boolean = totalMem in 1 until PIECE_CAP_RAM_BYTES

    /** Total memory decides; Android's low-RAM flag only counts when the total is not known. */
    fun isOneGbBox(totalMem: Long, lowRamDevice: Boolean): Boolean =
        if (totalMem > 0L) totalMem < ONE_GB_BOX_RAM_BYTES else lowRamDevice

    @Volatile private var oneGbBoxRead: Boolean? = null

    fun isOneGbBox(context: Context): Boolean = oneGbBoxRead ?: runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        isOneGbBox(info.totalMem, am?.isLowRamDevice == true)
    }.getOrDefault(false).also { oneGbBoxRead = it }

    /**
     * The least the buffer is sized or cut to. A 1 GB box keeps [ONE_GB_FLOOR_SECONDS] of the film (at least
     * [ONE_GB_FLOOR_MIN_MB], never more than [MIN_SIZED_BUFFER_MB]); every other box keeps [MIN_SIZED_BUFFER_MB].
     */
    fun sizedFloorMb(oneGbBox: Boolean, bitrateBps: Long): Int = when {
        !oneGbBox -> MIN_SIZED_BUFFER_MB
        bitrateBps <= 0L -> ONE_GB_FLOOR_UNKNOWN_BITRATE_MB
        else -> ((bitrateBps / 8L * ONE_GB_FLOOR_SECONDS + MB - 1) / MB)
            .coerceIn(ONE_GB_FLOOR_MIN_MB.toLong(), MIN_SIZED_BUFFER_MB.toLong()).toInt()
    }

    /** What the sizing keeps for the video decoder and its pictures. */
    fun videoOutputReserveMb(fourKInAppMemory: Boolean): Int =
        if (fourKInAppMemory) VIDEO_OUTPUT_RESERVE_4K_MB else VIDEO_OUTPUT_RESERVE_MB

    /** Whether the film looks like 4K before its first byte: a name that says so, or a bitrate only 4K carries. */
    fun looksFourK(bitrateBps: Long, vararg names: String?): Boolean =
        bitrateBps >= FOUR_K_BITRATE_BPS || names.any { it != null && UHD.containsMatchIn(it) }

    private val UHD = Regex("""2160p|\buhd\b|\b4k\b""", RegexOption.IGNORE_CASE)

    /** MPV's demuxer cache: [aheadBytes] read ahead of the play position, [backBytes] kept behind it. */
    data class MpvCache(val aheadBytes: Long, val backBytes: Long) {
        val totalMb: Long get() = (aheadBytes + backBytes) / MB
        fun describe(): String = "${aheadBytes / MB}+${backBytes / MB} MB"
    }

    const val MPV_CACHE_AHEAD_MB = 64
    const val MPV_CACHE_BACK_MB = 64
    val MPV_CACHE_DEFAULT = MpvCache(MPV_CACHE_AHEAD_MB * MB, MPV_CACHE_BACK_MB * MB)

    /**
     * Only small boxes with a known size and the automatic buffer size their MPV cache; a size the viewer set by hand,
     * an unknown box and every box from [SMALL_BOX_RAM_BYTES] up keep [MPV_CACHE_DEFAULT].
     */
    fun mpvCacheFollowsBox(totalMem: Long, automatic: Boolean): Boolean =
        automatic && totalMem > 0L && isSmallBox(totalMem)

    /**
     * MPV's cache on this box: the box's automatic buffer (never more than [MPV_CACHE_DEFAULT]) lowered to what is
     * free at the film's start, with the same floor and decoder reserve as the ExoPlayer buffer. Once lowered, the
     * part ahead is filled first, up to [MPV_CACHE_AHEAD_MB], and only the rest is kept behind, as ExoPlayer's back
     * buffer is cut first. It is sized when MPV starts a film or its view comes back; nothing trims it during the
     * film the way the memory keeper trims ExoPlayer's buffer. [outsideBudgetMb] is memory still to come outside the
     * cache, as for [spareMb].
     */
    fun mpvCacheFor(
        totalMem: Long,
        automatic: Boolean,
        free: FreeMemory?,
        bitrateBps: Long = 0L,
        fourKInAppMemory: Boolean = false,
        outsideBudgetMb: Int = 0
    ): MpvCache {
        if (!mpvCacheFollowsBox(totalMem, automatic)) return MPV_CACHE_DEFAULT
        val defaultMb = MPV_CACHE_AHEAD_MB + MPV_CACHE_BACK_MB
        val boxMb = autoBufferMbForRam(totalMem).coerceAtMost(defaultMb)
        val floorMb = sizedFloorMb(isOneGbBox(totalMem, lowRamDevice = false), bitrateBps)
        val sizedMb = sizedBudgetMb(boxMb, free, outsideBudgetMb, 0, fourKInAppMemory, floorMb)
        if (sizedMb >= defaultMb) return MPV_CACHE_DEFAULT
        val aheadMb = sizedMb.coerceAtMost(MPV_CACHE_AHEAD_MB)
        return MpvCache(aheadMb * MB, (sizedMb - aheadMb) * MB)
    }

    /**
     * What the Usenet engine may still take outside the buffer, from [engineMb]. Counted only on boxes up to
     * [SMALL_BOX_RAM_BYTES]: bigger boxes keep their size and the memory keeper covers them.
     */
    fun engineGrowthMb(totalMem: Long, engineMb: () -> Int): Int = if (isSmallBox(totalMem)) engineMb() else 0

    /** Parallel connections when the user has not picked a number. */
    fun defaultConnectionCount(totalMem: Long, nativeMemory: Boolean, fallback: Int): Int = when {
        !nativeMemory -> fallback
        isSmallBox(totalMem) -> SMALL_BOX_CONNECTIONS
        else -> NATIVE_MEMORY_CONNECTIONS
    }

    /** [swapFreeMb] is read only for a film's start sizing on boxes up to [SWAP_SIZING_RAM_BYTES]; -1 otherwise. */
    data class FreeMemory(
        val availBytes: Long,
        val thresholdBytes: Long,
        val lowMemory: Boolean,
        val swapFreeMb: Long = -1L,
    ) {
        val availMb: Long get() = availBytes / MB
        val thresholdMb: Long get() = thresholdBytes / MB
    }

    fun read(context: Context): FreeMemory? = memoryInfo(context)?.let(::freeMemoryOf)

    /** [read] plus the free swap on boxes up to [SWAP_SIZING_RAM_BYTES], for sizing a film's buffer at its start. */
    fun readForSizing(context: Context): FreeMemory? = runCatching {
        val info = memoryInfo(context) ?: return null
        val free = freeMemoryOf(info) ?: return null
        if (!swapSizesStart(info.totalMem)) return free
        val swap = com.nuvio.tv.core.player.thumbnail.MemoryGovernor.readMeminfo()
            ?.takeIf { it.swapTotalMb > 0L }?.swapFreeMb ?: -1L
        free.copy(swapFreeMb = swap)
    }.getOrNull()

    private fun memoryInfo(context: Context): ActivityManager.MemoryInfo? = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        ActivityManager.MemoryInfo().also(am::getMemoryInfo)
    }.getOrNull()

    private fun freeMemoryOf(info: ActivityManager.MemoryInfo): FreeMemory? =
        if (info.availMem <= 0L) null else FreeMemory(info.availMem, info.threshold.coerceAtLeast(0L), info.lowMemory)

    fun swapSizesStart(totalMem: Long): Boolean = totalMem in 1 until SWAP_SIZING_RAM_BYTES

    /** Swap nearly gone at a film's start ([readForSizing]); the same swap line the memory keeper acts on. */
    fun swapUsedUp(free: FreeMemory): Boolean = free.swapFreeMb in 0 until BufferMemoryKeeper.WARNING_SWAP_MB

    /**
     * Kept free above the low-memory line once the buffer is full. With swap used up it is the room under which the
     * memory keeper cuts the buffer during the film, so the film starts at a size the box can hold; a box with plenty
     * free still gets its full size.
     */
    fun sizingMarginMb(free: FreeMemory): Long =
        if (swapUsedUp(free)) SYSTEM_MARGIN_MB + BufferMemoryKeeper.GROW_RESERVE_MB else SIZING_MARGIN_MB.toLong()

    /**
     * MB the buffer can take before the box drops below its low-memory line plus [sizingMarginMb].
     * [outsideBudgetMb] is memory taken outside this budget (the parallel chunk window, the Usenet engine's growth);
     * [heldByPlayerMb] is buffer memory already held that the new player takes over or frees;
     * [fourKInAppMemory] keeps [VIDEO_OUTPUT_RESERVE_4K_MB] for the decoder instead of [VIDEO_OUTPUT_RESERVE_MB].
     */
    fun spareMb(free: FreeMemory, outsideBudgetMb: Int, heldByPlayerMb: Int, fourKInAppMemory: Boolean = false): Long =
        free.availMb - free.thresholdMb - sizingMarginMb(free) - videoOutputReserveMb(fourKInAppMemory) -
            outsideBudgetMb + heldByPlayerMb

    /** The box's size, lowered to what is free now, never below [floorMb] (or the box's size if smaller). */
    fun sizedBudgetMb(
        boxMb: Int,
        free: FreeMemory?,
        outsideBudgetMb: Int,
        heldByPlayerMb: Int,
        fourKInAppMemory: Boolean = false,
        floorMb: Int = MIN_SIZED_BUFFER_MB
    ): Int {
        if (free == null) return boxMb
        val floor = minOf(floorMb, boxMb)
        if (free.lowMemory) return floor
        return spareMb(free, outsideBudgetMb, heldByPlayerMb, fourKInAppMemory)
            .coerceIn(floor.toLong(), boxMb.toLong()).toInt()
    }

    /** Bytes per second of the film from its average bitrate in bits per second; the 80 Mbit/s default while unknown. */
    fun backBufferBytesPerSecond(fileBitrateBps: Long): Long =
        if (fileBitrateBps <= 0L) DEFAULT_BACK_BUFFER_BYTES_PER_SECOND
        else (fileBitrateBps / 8L).coerceAtLeast(MIN_BACK_BUFFER_BYTES_PER_SECOND)

    /**
     * Every byte of the back buffer counts against the target, and it moves with playback instead of shrinking.
     * At [bytesPerSecond] it takes at most a third of [targetBytes] and leaves [MIN_AHEAD_MS] ahead.
     * A positive [minBufferMs] holds it to half of that, as the official app does with native memory. With
     * [maxBufferMs] it only gets what is left once the buffer ahead holds what the official app would keep in
     * [referenceBytes] (up to [maxBufferMs]), so a target lowered to the free memory comes out of the back buffer first.
     */
    fun backBufferMsForTarget(
        backBufferMs: Int,
        targetBytes: Long,
        bytesPerSecond: Long = DEFAULT_BACK_BUFFER_BYTES_PER_SECOND,
        minBufferMs: Int = 0,
        maxBufferMs: Int = 0,
        referenceBytes: Long = targetBytes
    ): Int {
        if (backBufferMs <= 0) return 0
        val rate = bytesPerSecond.takeIf { it > 0L } ?: DEFAULT_BACK_BUFFER_BYTES_PER_SECOND
        // Official keeps at most Min/2 behind; that only decides what stays ahead, the setting itself is kept when it fits.
        val officialBackMs = if (minBufferMs > 0) backBufferMs.coerceAtMost(minBufferMs / 2) else backBufferMs
        var aheadBytes = MIN_AHEAD_MS * rate / 1000L
        if (maxBufferMs > 0) {
            val officialAheadBytes = (referenceBytes - officialBackMs.toLong() * rate / 1000L).coerceAtLeast(0L)
            aheadBytes = maxOf(aheadBytes, minOf(officialAheadBytes, maxBufferMs.toLong() * rate / 1000L))
        }
        val backBytes = minOf(targetBytes / 3, targetBytes - aheadBytes).coerceAtLeast(0L)
        val keptMs = backBufferMs.toLong().coerceAtMost(backBytes * 1000L / rate).toInt()
        // Cut by memory to less than one 10 s skip back, it is never used: that memory serves the buffer ahead instead.
        return if (keptMs < backBufferMs && keptMs < MIN_USEFUL_BACK_MS) 0 else keptMs
    }

    const val MIN_USEFUL_BACK_MS = 10_000

    /** Bytes [backBufferMs] holds at [bytesPerSecond]. */
    fun backBufferBytes(backBufferMs: Int, bytesPerSecond: Long): Long {
        val rate = bytesPerSecond.takeIf { it > 0L } ?: DEFAULT_BACK_BUFFER_BYTES_PER_SECOND
        return backBufferMs.coerceAtLeast(0).toLong() * rate / 1000L
    }

    /** The budget the back buffer was fitted to at the last player build, for the settings note. */
    data class PlaybackBudget(val nativeMemory: Boolean, val automatic: Boolean, val budgetMb: Int)

    @Volatile
    var lastPlaybackBudget: PlaybackBudget? = null

    fun describe(
        boxMb: Int,
        sizedMb: Int,
        free: FreeMemory?,
        outsideBudgetMb: Int,
        heldByPlayerMb: Int,
        fourKInAppMemory: Boolean = false,
        floorMb: Int = MIN_SIZED_BUFFER_MB
    ): String {
        val floor = if (floorMb == MIN_SIZED_BUFFER_MB) "" else " floorMb=$floorMb"
        return if (free == null) "boxMb=$boxMb sizedMb=$sizedMb free=unknown$floor"
        else "boxMb=$boxMb sizedMb=$sizedMb availMb=${free.availMb} thresholdMb=${free.thresholdMb} " +
            "lowMemory=${free.lowMemory} windowMb=$outsideBudgetMb heldMb=$heldByPlayerMb " +
            "reserveMb=${videoOutputReserveMb(fourKInAppMemory)}$floor" +
            (if (free.swapFreeMb >= 0L) " swapFreeMb=${free.swapFreeMb}" else "")
    }
}
