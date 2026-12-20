package com.nuvio.tv.core.player

import android.content.ComponentCallbacks2
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import androidx.media3.exoplayer.upstream.Allocation
import androidx.media3.exoplayer.upstream.DefaultAllocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BufferMemoryKeeperTest {

    private val mb = 1024L * 1024L
    private val segment = C.DEFAULT_BUFFER_SEGMENT_SIZE
    private val playerId = PlayerId("test")
    private val allocator = DefaultAllocator(true, segment, 0, false)
    private var now = 1_000_000L
    private var free: BufferSizing.FreeMemory? = BufferSizing.FreeMemory(800 * mb, 130 * mb, false)
    private val delayed = mutableListOf<() -> Unit>()

    private val worker = object : BufferMemoryKeeper.Worker {
        override fun run(task: () -> Unit) = task()
        override fun runLater(delayMs: Long, task: () -> Unit) {
            delayed += task
        }
    }

    private fun params(bufferedMs: Long) = LoadControl.Parameters(
        playerId, Timeline.EMPTY, MediaPeriodId(Any()), 0L, bufferedMs * 1000L, 1f,
        true, false, C.TIME_UNSET, C.TIME_UNSET
    )

    private fun customControl(budgetMb: Long = 100) = BitrateAwareLoadControl(
        minBufferMs = 15_000,
        maxBufferMs = 45_000,
        bufferForPlaybackMs = 5_000,
        bufferForPlaybackAfterRebufferMs = 3_000,
        prioritizeTimeOverSizeThresholds = true,
        backBufferDurationMs = 0,
        retainBackBufferFromKeyframe = true,
        budgetBytes = budgetMb * mb,
        allocator = allocator,
    ).also {
        it.onPrepared(playerId)
        it.onTracksSelected(params(0), TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>())
    }

    private fun performanceControl(
        budgetMb: Int = 100,
        minBufferMs: Int = 15_000,
        maxBufferMs: Int = 45_000,
        backBufferMs: Int = 0,
    ) = ReservableLoadControl(
        allocator = allocator,
        minBufferMs = minBufferMs,
        maxBufferMs = maxBufferMs,
        bufferForPlaybackMs = 3_000,
        bufferForPlaybackAfterRebufferMs = 3_000,
        targetBufferBytes = budgetMb * 1024 * 1024,
        prioritizeTimeOverSizeThresholds = false,
        backBufferDurationMs = backBufferMs,
        retainBackBufferFromKeyframe = true,
    ).also {
        it.onPrepared(playerId)
        it.onTracksSelected(params(0), TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>())
    }

    private var swapFree = -1L

    private var lastWarnings = 0

    private val criticalTold = mutableListOf<Boolean>()

    private fun keeper(
        control: BufferBudgetControl,
        budgetManaged: Boolean = true,
        ceilingMb: Long = 0L,
        floorMb: Int = BufferSizing.MIN_SIZED_BUFFER_MB,
        oneGbBox: Boolean = false,
        warningsOnly: Boolean = false,
        onModerate: (() -> Unit)? = null,
        smallBox: Boolean = false,
        noForegroundWarnings: Boolean = false,
    ) = BufferMemoryKeeper(
        control, { freeReads++; free }, { now }, worker, budgetManaged, ceilingMb * mb,
        swapFreeMb = { swapFree },
        addressSpaceUsedMb = { addressSpaceMb },
        addressSpaceCeilingMb = { ceilingMb32 },
        addressSpaceLimitMb = { limitMb32 },
        addressMemo = AddressSpaceMemo(),
        floorBytes = floorMb * mb,
        oneGbBox = oneGbBox,
        onLastWarning = { lastWarnings++ },
        onCritical = { criticalTold += it },
        onMemoryWarning = { memoryWarnings++ },
        onWarningCut = { before, after -> warningCuts += before to after },
        inFront = { front },
        fireOs = fireOs,
        warningsOnly = warningsOnly,
        onModerateWarning = onModerate,
        smallBox = smallBox,
        onPausedPieces = { pausedPieceDrops++ },
        onBoxPressure = { boxPressures++; boxPressurePlaying += it; true },
        noForegroundWarnings = noForegroundWarnings,
    ).also { it.onPlayingChanged(playingNow) }

    private var freeReads = 0
    private var boxPressures = 0
    private val boxPressurePlaying = mutableListOf<Boolean>()
    private var pausedPieceDrops = 0

    private var memoryWarnings = 0
    private val warningCuts = mutableListOf<Pair<Long, Long>>()
    private var front = true
    private var fireOs = false
    private var playingNow = true

    private var addressSpaceMb: Long? = null
    private var ceilingMb32 = 3_300L
    private var limitMb32 = 4_096L

    private fun take(megabytes: Long): List<Allocation> =
        List((megabytes * mb / segment).toInt()) { allocator.allocate() }

    private fun giveBack(allocations: List<Allocation>) = allocations.forEach(allocator::release)

    /** Android's warning on a box that is really short: inside the margin above its low-memory line. */
    private fun warn(k: BufferMemoryKeeper, level: Int) {
        val before = free
        free = BufferSizing.FreeMemory(200 * mb, 130 * mb, false)
        k.onTrimMemory(level)
        free = before
    }

    @Test
    fun `a thumbnail copy's reserve comes off a pressure cap already below the budget`() {
        val k = keeper(customControl(budgetMb = 300))
        // No cap: the reserve comes off the budget.
        assertEquals(779L * mb, k.thumbReservedCap(929L * mb, -1L, 150L * mb, 100L * mb))
        // Pressure had capped it to 677 MB: the reserve still frees 150 MB more.
        assertEquals(527L * mb, k.thumbReservedCap(929L * mb, 677L * mb, 150L * mb, 100L * mb))
        // Never below the floor, and no reserve leaves the cap alone.
        assertEquals(100L * mb, k.thumbReservedCap(929L * mb, 200L * mb, 150L * mb, 100L * mb))
        assertEquals(677L * mb, k.thumbReservedCap(929L * mb, 677L * mb, 0L, 100L * mb))
        k.detach()
    }

    @Test
    fun `a 32-bit box with address space to spare keeps its whole budget`() {
        addressSpaceMb = 2_500L
        val k = keeper(customControl(budgetMb = 300))
        k.attach()
        assertEquals(-1L, k.roomCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        k.detach()
    }

    @Test
    fun `near the 32-bit ceiling the buffer keeps what it holds plus the room left`() {
        addressSpaceMb = 3_260L
        val lc = customControl(budgetMb = 300)
        take(60)
        val k = keeper(lc)
        k.tendAddressSpace()
        assertEquals(100 * mb, k.roomCapBytes)
        assertEquals(100 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `at the 32-bit cap loading stops however little is buffered ahead`() {
        addressSpaceMb = 3_260L
        val lc = customControl(budgetMb = 300)
        take(60)
        val k = keeper(lc)
        k.tendAddressSpace()
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 1_000)))
        take(40)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 1_000)))
        addressSpaceMb = 2_000L
        k.tendAddressSpace()
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 1_000)))
    }

    @Test
    fun `the native memory path stops at the 32-bit cap too and a detached keeper lifts it`() {
        addressSpaceMb = 3_260L
        val lc = performanceControl(budgetMb = 300)
        take(60)
        val k = keeper(lc)
        k.tendAddressSpace()
        take(40)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 1_000)))
        k.detach()
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 1_000)))
    }

    @Test
    fun `a 64-bit box keeps loading past its budget while too little is buffered`() {
        addressSpaceMb = null
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc)
        k.tendAddressSpace()
        take(130)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 1_000)))
    }

    @Test
    fun `past the 32-bit ceiling the buffer drops to its floor and gets room back later`() {
        addressSpaceMb = 3_500L
        val lc = customControl(budgetMb = 300)
        take(60)
        val k = keeper(lc)
        k.tendAddressSpace()
        assertEquals(BufferSizing.MIN_SIZED_BUFFER_MB * mb, k.roomCapBytes)
        addressSpaceMb = 2_000L
        k.tendAddressSpace()
        assertEquals(-1L, k.roomCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
    }

    @Test
    fun `after a seek the buffer may fill again the space it gave back`() {
        addressSpaceMb = 3_280L
        val lc = customControl(budgetMb = 300)
        val held = take(100)
        val k = keeper(lc)
        k.tendAddressSpace()
        assertEquals(120 * mb, k.roomCapBytes)
        giveBack(held)
        k.tendAddressSpace()
        assertEquals(120 * mb, k.roomCapBytes)
    }

    @Test
    fun `space the allocator really returned is not counted twice`() {
        addressSpaceMb = 3_280L
        val lc = customControl(budgetMb = 300)
        val held = take(100)
        val k = keeper(lc)
        k.tendAddressSpace()
        giveBack(held)
        addressSpaceMb = 3_180L
        k.tendAddressSpace()
        assertEquals(120 * mb, k.roomCapBytes)
    }

    @Test
    fun `the next film does not count what the last one held as its own room`() {
        addressSpaceMb = 3_280L
        val held = take(100)
        keeper(customControl(budgetMb = 300)).tendAddressSpace()
        giveBack(held)
        val next = keeper(customControl(budgetMb = 300))
        next.attach()
        assertEquals(maxOf(20L, BufferSizing.MIN_SIZED_BUFFER_MB.toLong()) * mb, next.roomCapBytes)
        next.detach()
    }

    @Test
    fun `growth elsewhere after the buffer gave its range back is not counted as buffer room`() {
        ceilingMb32 = 3_300L
        addressSpaceMb = 3_000L
        val lc = customControl(budgetMb = 1_200)
        val held = take(1_000)
        val k = keeper(lc)
        k.tendAddressSpace()
        giveBack(held.drop(held.size / 10))
        addressSpaceMb = 2_100L
        k.tendAddressSpace()
        addressSpaceMb = 2_700L
        k.tendAddressSpace()
        assertEquals(700 * mb, k.roomCapBytes)
    }

    @Test
    fun `the buffer never grows into the hard spare under the limit`() {
        ceilingMb32 = 3_300L
        addressSpaceMb = 3_000L
        val lc = customControl(budgetMb = 1_200)
        val held = take(1_000)
        val k = keeper(lc)
        k.tendAddressSpace()
        giveBack(held.drop(held.size / 10))
        addressSpaceMb = 2_700L
        k.tendAddressSpace()
        val limitMb = limitMb32
        val growthMb = k.roomCapBytes / mb - 100L
        assertTrue(2_700L + growthMb <= limitMb - BufferMemoryKeeper.ADDRESS_SPACE_HARD_SPARE_MB)
    }

    @Test
    fun `a box with 3 GB of address space keeps its spare below 3 GB`() {
        ceilingMb32 = BufferSizing.addressSpaceCeilingMb(3_072L)
        limitMb32 = 3_072L
        addressSpaceMb = 2_914L
        val k = keeper(customControl(budgetMb = 1_000))
        k.attach()
        assertEquals(BufferSizing.MIN_SIZED_BUFFER_MB * mb, k.roomCapBytes)
        k.detach()
    }

    @Test
    fun `a 64-bit box is never capped by address space`() {
        addressSpaceMb = null
        val lc = customControl(budgetMb = 300)
        take(60)
        val k = keeper(lc)
        k.tendAddressSpace()
        assertEquals(-1L, k.roomCapBytes)
    }

    @Test
    fun `a seek gives back what the new position does not use`() {
        val k = keeper(customControl())
        val old = take(60)
        giveBack(old)
        take(10)
        assertEquals(60 * mb, allocator.memoryFootprint.toLong())
        k.onSeek()
        now += 1_000
        k.onSeek()
        assertEquals(1, delayed.size)
        now += BufferMemoryKeeper.SEEK_SETTLE_MS
        delayed.removeAt(0)()
        assertEquals(10 * mb, allocator.totalBytesAllocated.toLong())
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
    }

    @Test
    fun `a seek that is still settling waits`() {
        val k = keeper(customControl())
        giveBack(take(40))
        k.onSeek()
        now += 500
        delayed.removeAt(0)()
        assertEquals(40 * mb, allocator.availableBytes.toLong())
        assertEquals(1, delayed.size)
        now += BufferMemoryKeeper.SEEK_SETTLE_MS
        delayed.removeAt(0)()
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
    }

    @Test
    fun `running low lowers the budget and the idle pool`() {
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc)
        val held = take(70)
        giveBack(held.take(320))
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        assertEquals(60 * mb, k.capBytes(k.pressureLevel))
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
        // Capped at 60 MB, loading stops a quarter over it (75 MB).
        take(30)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
        assertEquals(100 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `critical cuts deeper but not below the floor`() {
        val k = keeper(customControl(budgetMb = 120))
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        assertEquals(50 * mb, k.capBytes(BufferMemoryKeeper.LEVEL_CRITICAL))
        val big = keeper(customControl(budgetMb = 1000))
        assertEquals(350 * mb, big.capBytes(BufferMemoryKeeper.LEVEL_CRITICAL))
    }

    @Test
    fun `memory pressure cuts the buffer ahead, not the back buffer`() {
        // 2 GB box, 200 MiB, 60 Mbit/s film with a 7.5 s back buffer (56.25 MB).
        val rate = BufferSizing.backBufferBytesPerSecond(60_000_000L)
        val lc = performanceControl(budgetMb = 200, backBufferMs = 7_500)
        lc.backBufferBytes = BufferSizing.backBufferBytes(7_500, rate)
        assertEquals(56_250_000L, lc.backBufferBytes)
        val k = keeper(lc)
        val budget = 200 * mb
        val forward = budget - lc.backBufferBytes
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        val low = k.capBytes(BufferMemoryKeeper.LEVEL_LOW)
        assertEquals(lc.backBufferBytes + forward * 60 / 100, low)
        assertEquals(low, k.effectiveCapBytes())
        assertEquals(low.toInt(), lc.allocatorTargetBytes())
        // 12.3 s ahead under the cut, against 9.3 s when the whole budget was cut to 60 %.
        assertEquals(12_277L, (low - lc.backBufferBytes) * 1000L / rate)
        assertEquals(9_277L, (budget * 60 / 100 - lc.backBufferBytes) * 1000L / rate)
        val critical = k.capBytes(BufferMemoryKeeper.LEVEL_CRITICAL)
        assertEquals(lc.backBufferBytes + forward * 35 / 100, critical)
        assertEquals(7_161L, (critical - lc.backBufferBytes) * 1000L / rate)
    }

    @Test
    fun `the back buffer share keeps the floor and never counts past the budget`() {
        val lc = customControl(budgetMb = 100)
        lc.backBufferBytes = 40 * mb
        val k = keeper(lc)
        assertEquals(40 * mb + 60 * mb * 35 / 100, k.capBytes(BufferMemoryKeeper.LEVEL_CRITICAL))
        lc.backBufferBytes = 0L
        assertEquals(50 * mb, k.capBytes(BufferMemoryKeeper.LEVEL_CRITICAL))
        lc.backBufferBytes = 300 * mb
        assertEquals(100 * mb, k.capBytes(BufferMemoryKeeper.LEVEL_CRITICAL))
        lc.backBufferBytes = 40 * mb
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        k.setLentBytes(48 * mb)
        assertEquals(52 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `hiding the ui only gives idle memory back`() {
        val k = keeper(customControl())
        giveBack(take(30))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
    }

    @Test
    fun `performance mode stops loading at the lowered budget once 5 s are ahead, and may start playing`() {
        val lc = performanceControl(budgetMb = 100)
        val k = keeper(lc)
        take(65)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 2_000)))
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
        assertTrue(lc.shouldStartPlayback(params(bufferedMs = 6_000)))
    }

    @Test
    fun `a 12 s back buffer at 80 Mbit s in a small target never stops loading before 5 s are ahead`() {
        // Native memory and Custom playback buffers on (managed) on a 2 GB box with apps in the background: the
        // target is sized to 62 MB, the back buffer is 12 s, about 120 MB of an 80 Mbit/s remux, and Android
        // reports memory pressure.
        val lc = performanceControl(budgetMb = 62, minBufferMs = 200_000, maxBufferMs = 280_000, backBufferMs = 12_000)
        val k = keeper(lc)
        take(120)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(50 * mb, k.capBytes(k.pressureLevel))
        // media3 warns below 500 ms ahead, and its log cannot print in unit tests.
        androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_OFF)
        try {
            for (aheadMs in listOf(0L, 400L, 2_000L, 3_000L, 4_900L)) {
                assertTrue("$aheadMs ms ahead", lc.shouldContinueLoading(params(bufferedMs = aheadMs)))
            }
        } finally {
            androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_ALL)
        }
        take(50)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 5_000)))
        assertTrue(lc.shouldStartPlayback(params(bufferedMs = 5_000)))
        // Without pressure the full target alone does not stop it either.
        val calm = performanceControl(budgetMb = 62, minBufferMs = 200_000, maxBufferMs = 280_000, backBufferMs = 12_000)
            .also { it.backBufferBytes = 120 * mb }
        assertTrue(calm.shouldContinueLoading(params(bufferedMs = 2_000)))
        assertFalse(calm.shouldContinueLoading(params(bufferedMs = 5_000)))
        // The back buffer the app builds for this target would be under 10 s, so it goes to the buffer ahead.
        assertEquals(0, BufferSizing.backBufferMsForTarget(12_000, 62 * mb))
    }

    @Test
    fun `swap staying used up beside little free memory steps the cut up like low memory does`() {
        val k = keeper(customControl(budgetMb = 100))
        free = BufferSizing.FreeMemory(188 * mb, 144 * mb, false)
        swapFree = 0
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        now += BufferMemoryKeeper.ESCALATE_AFTER_MS - 1
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        now += 1
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
    }

    @Test
    fun `swap used up with room left above the line stays at the first cut`() {
        val k = keeper(customControl(budgetMb = 100))
        free = BufferSizing.FreeMemory(230 * mb, 144 * mb, false)
        swapFree = 4
        k.check()
        now += BufferMemoryKeeper.ESCALATE_AFTER_MS * 3
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
    }

    @Test
    fun `the budget comes back once the box has room again`() {
        front = false
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        now += BufferMemoryKeeper.RESTORE_QUIET_MS - 1
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        now += 1
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        now += BufferMemoryKeeper.RESTORE_QUIET_MS
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        take(110)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
    }

    @Test
    fun `only a critical level limits the downloads, and easing or leaving lifts it`() {
        val k = keeper(customControl(budgetMb = 100))
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(emptyList<Boolean>(), criticalTold)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(listOf(true), criticalTold)
        now += BufferMemoryKeeper.RESTORE_QUIET_MS
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        assertEquals(listOf(true, false), criticalTold)

        val again = keeper(customControl(budgetMb = 100))
        warn(again, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        again.detach()
        assertEquals(listOf(true, false, true, false), criticalTold)
    }

    @Test
    fun `a box with room ignores a critical warning and never limits the downloads`() {
        val k = keeper(customControl(budgetMb = 100))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        k.detach()
        assertEquals(emptyList<Boolean>(), criticalTold)
    }

    @Test
    fun `no room means the budget stays down`() {
        val k = keeper(customControl(budgetMb = 100))
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        free = BufferSizing.FreeMemory(250 * mb, 130 * mb, false)
        now += BufferMemoryKeeper.RESTORE_QUIET_MS
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
    }

    @Test
    fun `android saying memory is low has the same effect, and cuts deeper if it lasts`() {
        val k = keeper(customControl(budgetMb = 100))
        free = BufferSizing.FreeMemory(200 * mb, 130 * mb, true)
        k.onTick()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        now += 10_000
        k.onTick()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        now += BufferMemoryKeeper.ESCALATE_AFTER_MS
        k.onTick()
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
    }

    @Test
    fun `trim signals reach the player through the app's one callback`() {
        val k = keeper(customControl())
        k.attach()
        free = BufferSizing.FreeMemory(200 * mb, 130 * mb, false)
        try {
            MemoryPressure.dispatch(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
            assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
            MemoryPressure.dispatch(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        } finally {
            k.detach()
        }
        MemoryPressure.dispatch(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
    }

    @Test
    fun `a lowered budget shrinks the pool`() {
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc)
        giveBack(take(80))
        lc.setBudgetBytesOverride(40 * mb)
        k.onBudgetLowered()
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
    }

    @Test
    fun `a closing player's pool is left to its background trim`() {
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc)
        giveBack(take(80))
        lc.stopTrim.holdForRelease()
        lc.setBudgetBytesOverride(40 * mb)
        k.onBudgetLowered()
        assertEquals(80 * mb, allocator.availableBytes.toLong())
        assertEquals(0L, k.trimIdle("test"))
        assertEquals(80 * mb, allocator.availableBytes.toLong())
    }

    @Test
    fun `extra downloads take their memory off the buffer budget and give it back`() {
        val control = customControl(budgetMb = 200)
        val keeper = keeper(control)
        keeper.setLentBytes(48 * mb)
        assertEquals(152 * mb, keeper.effectiveCapBytes())
        assertEquals((152 * mb).toInt(), control.allocatorTargetBytes())
        keeper.setLentBytes(0L)
        assertEquals(-1L, keeper.effectiveCapBytes())
        assertEquals((200 * mb).toInt(), control.allocatorTargetBytes())
    }

    @Test
    fun `lent memory never takes the buffer below its floor`() {
        val keeper = keeper(customControl(budgetMb = 100))
        keeper.setLentBytes(96 * mb)
        assertEquals(BufferSizing.MIN_SIZED_BUFFER_MB * mb, keeper.effectiveCapBytes())
    }

    @Test
    fun `lent memory leaves eight seconds of film plus a piece`() {
        val control = customControl(budgetMb = 108)
        val keeper = keeper(control)
        val bps = 82_373_000L
        val floor = BufferMemoryKeeper.lendFloorBytes(bps, 2 * mb)
        assertEquals(bps / 8 * 8 + 2 * mb, floor)
        keeper.setLendFloorBytes(floor)
        keeper.setLentBytes(56 * mb)
        assertEquals(floor, keeper.effectiveCapBytes())
        assertEquals(floor.toInt(), control.allocatorTargetBytes())
        // A light film keeps the sized floor.
        keeper.setLendFloorBytes(BufferMemoryKeeper.lendFloorBytes(8_000_000L, 2 * mb))
        assertEquals(52 * mb, keeper.effectiveCapBytes())
        // No bitrate yet: the sized floor alone.
        assertEquals(0L, BufferMemoryKeeper.lendFloorBytes(0L, 2 * mb))
        keeper.setLendFloorBytes(0L)
        keeper.setLentBytes(96 * mb)
        assertEquals(BufferSizing.MIN_SIZED_BUFFER_MB * mb, keeper.effectiveCapBytes())
    }

    @Test
    fun `a floor above the budget means nothing is lent`() {
        val control = customControl(budgetMb = 60)
        val keeper = keeper(control)
        keeper.setLendFloorBytes(84 * mb)
        keeper.setLentBytes(30 * mb)
        assertEquals(60 * mb, keeper.effectiveCapBytes())
        assertEquals((60 * mb).toInt(), control.allocatorTargetBytes())
    }

    @Test
    fun `lending waits for the first picture and the start cushion`() {
        val control = customControl(budgetMb = 108)
        val keeper = keeper(control)
        keeper.setLendingHeld(true)
        keeper.setLentBytes(56 * mb)
        assertEquals(56 * mb, keeper.lentBytes)
        assertEquals(-1L, keeper.effectiveCapBytes())
        assertEquals((108 * mb).toInt(), control.allocatorTargetBytes())
        take(100)
        assertTrue(control.shouldContinueLoading(params(bufferedMs = 5_000)))
        keeper.setLendingHeld(false)
        assertEquals(52 * mb, keeper.effectiveCapBytes())
        assertEquals((52 * mb).toInt(), control.allocatorTargetBytes())
        assertFalse(control.shouldContinueLoading(params(bufferedMs = 5_000)))
        keeper.setLendingHeld(true)
        assertEquals(-1L, keeper.effectiveCapBytes())
        keeper.setLentBytes(0L)
        keeper.setLendingHeld(false)
        assertEquals(-1L, keeper.effectiveCapBytes())
    }

    @Test
    fun `nothing is lent before the buffer has a size`() {
        val control = ReservableLoadControl(
            allocator = allocator,
            minBufferMs = 15_000,
            maxBufferMs = 45_000,
            bufferForPlaybackMs = 3_000,
            bufferForPlaybackAfterRebufferMs = 3_000,
            targetBufferBytes = C.LENGTH_UNSET,
            prioritizeTimeOverSizeThresholds = false,
            backBufferDurationMs = 0,
            retainBackBufferFromKeyframe = true,
        )
        val keeper = keeper(control)
        keeper.setLentBytes(48 * mb)
        assertEquals(-1L, keeper.effectiveCapBytes())
    }

    @Test
    fun `a hand-set size is not cut while memory is low, but idle memory is still given back`() {
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc, budgetManaged = false)
        giveBack(take(30))
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
        free = BufferSizing.FreeMemory(140 * mb, 130 * mb, true)
        repeat(5) {
            now += BufferMemoryKeeper.ESCALATE_AFTER_MS
            k.onTick()
        }
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals((100 * mb).toInt(), lc.allocatorTargetBytes())
        take(90)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
    }

    @Test
    fun `on Android 14 a hand-set size is cut after 30 s of low memory with swap used up`() {
        val lc = customControl(budgetMb = 200)
        val k = keeper(lc, budgetManaged = false, noForegroundWarnings = true)
        free = BufferSizing.FreeMemory(140 * mb, 130 * mb, true)
        swapFree = 0L
        k.onTick()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        now += BufferMemoryKeeper.ESCALATE_AFTER_MS - 1
        k.onTick()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        now += 1
        k.onTick()
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        assertEquals(70 * mb, k.effectiveCapBytes())
        take(90)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
    }

    @Test
    fun `on Android 14 a hand-set size stays whole while swap is left, and the 30 s start again`() {
        val lc = customControl(budgetMb = 200)
        val k = keeper(lc, budgetManaged = false, noForegroundWarnings = true)
        free = BufferSizing.FreeMemory(140 * mb, 130 * mb, true)
        swapFree = 400L
        repeat(5) {
            now += BufferMemoryKeeper.ESCALATE_AFTER_MS
            k.onTick()
        }
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        swapFree = 0L
        k.onTick()
        now += 20_000L
        k.onTick()
        free = BufferSizing.FreeMemory(400 * mb, 130 * mb, false)
        k.onTick()
        free = BufferSizing.FreeMemory(140 * mb, 130 * mb, true)
        k.onTick()
        now += 20_000L
        k.onTick()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(-1L, k.effectiveCapBytes())
    }

    @Test
    fun `before Android 14 low memory with swap used up leaves a hand-set size alone`() {
        val lc = customControl(budgetMb = 200)
        val k = keeper(lc, budgetManaged = false)
        free = BufferSizing.FreeMemory(140 * mb, 130 * mb, true)
        swapFree = 0L
        repeat(5) {
            now += BufferMemoryKeeper.ESCALATE_AFTER_MS
            k.onTick()
        }
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(-1L, k.effectiveCapBytes())
    }

    @Test
    fun `a hand-set size is still cut when memory is critical`() {
        val lc = customControl(budgetMb = 200)
        val k = keeper(lc, budgetManaged = false)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        assertEquals(70 * mb, k.effectiveCapBytes())
        take(90)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
    }

    @Test
    fun `a critical cut on a hand-set size stays while free memory cannot be read`() {
        val k = keeper(customControl(budgetMb = 100), budgetManaged = false)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        free = null
        now += BufferMemoryKeeper.RESTORE_QUIET_MS
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
    }

    @Test
    fun `a critical cut on a hand-set size comes back in full once memory is no longer low`() {
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc, budgetManaged = false)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        free = BufferSizing.FreeMemory(140 * mb, 130 * mb, true)
        now += BufferMemoryKeeper.RESTORE_QUIET_MS
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        free = BufferSizing.FreeMemory(200 * mb, 130 * mb, false)
        now += BufferMemoryKeeper.RESTORE_QUIET_MS - 1
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        now += 1
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals((100 * mb).toInt(), lc.allocatorTargetBytes())
    }

    @Test
    fun `turning Managed memory budget off lifts a low-memory cut but keeps a critical one`() {
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals((60 * mb).toInt(), lc.allocatorTargetBytes())
        k.setBudgetManaged(false)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals((100 * mb).toInt(), lc.allocatorTargetBytes())

        val critical = keeper(customControl(budgetMb = 100))
        warn(critical, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        critical.setBudgetManaged(false)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, critical.pressureLevel)
    }

    @Test
    fun `a hand-set size still gives memory back after seeks and lends it to extra downloads`() {
        val k = keeper(customControl(budgetMb = 200), budgetManaged = false)
        giveBack(take(40))
        k.onSeek()
        now += BufferMemoryKeeper.SEEK_SETTLE_MS
        delayed.removeAt(0)()
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
        k.setLentBytes(48 * mb)
        assertEquals(152 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `only a size set by hand counts as unmanaged`() {
        assertFalse(BufferMemoryKeeper.budgetManaged(customBuffers = true, budgetManaged = false))
        assertTrue(BufferMemoryKeeper.budgetManaged(customBuffers = true, budgetManaged = true))
        assertTrue(BufferMemoryKeeper.budgetManaged(customBuffers = false, budgetManaged = false))
        assertTrue(BufferMemoryKeeper.budgetManaged(customBuffers = false, budgetManaged = true))
    }

    @Test
    fun `a start-sized budget grows back a step at a time while the box has room, and loading follows`() {
        val lc = performanceControl(budgetMb = 100)
        val k = keeper(lc, ceilingMb = 200)
        take(105)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
        k.check()
        assertEquals(132 * mb, lc.uncappedBudgetBytes)
        assertEquals(32 * mb, k.grownBytes)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 6_000)))
        k.check(); k.check()
        assertEquals(196 * mb, lc.uncappedBudgetBytes)
        k.check()
        assertEquals(200 * mb, lc.uncappedBudgetBytes)
        k.check()
        assertEquals(200 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `no growth while the start squeeze is still on, or beside a nearly full swap`() {
        val lc = customControl(budgetMb = 90)
        val k = keeper(lc, ceilingMb = 200)
        // First frame on a Fire TV Stick: 283 MB available against a 144 MB line.
        free = BufferSizing.FreeMemory(283 * mb, 144 * mb, false)
        k.check()
        assertEquals(90 * mb, lc.uncappedBudgetBytes)
        free = BufferSizing.FreeMemory(520 * mb, 144 * mb, false)
        swapFree = 50
        k.check()
        assertEquals(90 * mb, lc.uncappedBudgetBytes)
        swapFree = 200
        k.check()
        assertEquals(122 * mb, lc.uncappedBudgetBytes)
        // A Google TV box keeps swap nearly full while plenty of RAM is free.
        swapFree = 60
        free = BufferSizing.FreeMemory(658 * mb, 144 * mb, false)
        k.check()
        assertEquals(154 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `memory pressure gives the growth back first and caps the built size`() {
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc, ceilingMb = 200)
        k.check(); k.check()
        assertEquals(164 * mb, lc.uncappedBudgetBytes)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(0L, k.grownBytes)
        assertEquals(100 * mb, lc.uncappedBudgetBytes)
        assertEquals(60 * mb, k.capBytes(BufferMemoryKeeper.LEVEL_LOW))
        // Growth waits for the quiet minute after pressure has eased.
        now += BufferMemoryKeeper.RESTORE_QUIET_MS
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(100 * mb, lc.uncappedBudgetBytes)
        now += BufferMemoryKeeper.RESTORE_QUIET_MS
        k.check()
        assertEquals(132 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `room gone without pressure takes a step back, never below the built size`() {
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc, ceilingMb = 200)
        k.check()
        assertEquals(132 * mb, lc.uncappedBudgetBytes)
        giveBack(take(40))
        free = BufferSizing.FreeMemory(220 * mb, 144 * mb, false)
        k.check()
        assertEquals(100 * mb, lc.uncappedBudgetBytes)
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
        k.check()
        assertEquals(100 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `a hand-set size and a lowered DV7 budget do not grow`() {
        val k = keeper(customControl(budgetMb = 100), budgetManaged = false, ceilingMb = 200)
        k.check()
        assertEquals(0L, k.grownBytes)
        val lc = customControl(budgetMb = 100)
        val g = keeper(lc, ceilingMb = 200)
        g.check()
        assertEquals(132 * mb, lc.uncappedBudgetBytes)
        lc.setBudgetBytesOverride(70 * mb)
        g.onBudgetLowered()
        assertEquals(70 * mb, lc.uncappedBudgetBytes)
        g.check()
        assertEquals(70 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `a warning the box's own numbers do not confirm only gives idle memory back`() {
        fireOs = true
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc, ceilingMb = 200)
        k.check()
        assertEquals(132 * mb, lc.uncappedBudgetBytes)
        giveBack(take(30))
        // A Fire TV Stick at a 4K film's first frame: Android says critical with 273 MB free against a 144 MB line.
        free = BufferSizing.FreeMemory(273 * mb, 144 * mb, false)
        swapFree = 68
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(132 * mb, lc.uncappedBudgetBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
        // The warning was not pressure: growth goes on at the next check without a quiet minute.
        free = BufferSizing.FreeMemory(800 * mb, 130 * mb, false)
        swapFree = -1
        k.check()
        assertEquals(164 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `the warning stands inside the margin, past the line, nearly out of swap, or with memory unreadable`() {
        assertFalse(BufferMemoryKeeper.warningStands(BufferSizing.FreeMemory(273 * mb, 144 * mb, false), 68))
        assertTrue(BufferMemoryKeeper.warningStands(BufferSizing.FreeMemory(240 * mb, 144 * mb, false), 68))
        assertTrue(BufferMemoryKeeper.warningStands(BufferSizing.FreeMemory(400 * mb, 144 * mb, true), 68))
        assertFalse(BufferMemoryKeeper.warningStands(BufferSizing.FreeMemory(400 * mb, 144 * mb, false), 20))
        assertTrue(BufferMemoryKeeper.warningStands(BufferSizing.FreeMemory(300 * mb, 144 * mb, false), 20))
        assertFalse(BufferMemoryKeeper.warningStands(BufferSizing.FreeMemory(400 * mb, 144 * mb, false), -1))

        val inside = keeper(customControl(budgetMb = 100))
        free = BufferSizing.FreeMemory(240 * mb, 144 * mb, false)
        inside.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, inside.pressureLevel)

        val swap = keeper(customControl(budgetMb = 100))
        free = BufferSizing.FreeMemory(300 * mb, 144 * mb, false)
        swapFree = 20
        swap.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, swap.pressureLevel)

        val roomy = keeper(customControl(budgetMb = 100))
        free = BufferSizing.FreeMemory(494 * mb, 144 * mb, false)
        swapFree = 0
        roomy.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, roomy.pressureLevel)

        val unknown = keeper(customControl(budgetMb = 100))
        free = null
        swapFree = -1
        unknown.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, unknown.pressureLevel)
    }

    @Test
    fun `a full swap counts only with memory near the line, closer still for a size the viewer set`() {
        val near = BufferSizing.FreeMemory(274 * mb, 144 * mb, false)
        assertTrue(BufferMemoryKeeper.warningStands(near, 10, budgetManaged = true))
        assertFalse(BufferMemoryKeeper.warningStands(near, 10, budgetManaged = false))
        assertTrue(BufferMemoryKeeper.warningStands(BufferSizing.FreeMemory(234 * mb, 144 * mb, false), 10, budgetManaged = false))
        assertFalse(BufferMemoryKeeper.warningStands(near, 200, budgetManaged = true))
    }

    /** A 904 MB TV while playing: 229 MB free against a 64 MB line, 160 MB of swap left. */
    private fun oneGbTvNumbers() {
        free = BufferSizing.FreeMemory(229 * mb, 64 * mb, false)
        swapFree = 160
    }

    @Test
    fun `on a 1 GB box Android's last warning stands even with free memory`() {
        oneGbTvNumbers()
        assertFalse(BufferMemoryKeeper.warningStands(free!!, swapFree))
        assertTrue(BufferMemoryKeeper.oneGbLastWarning(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, oneGbBox = true))
        assertFalse(BufferMemoryKeeper.oneGbLastWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, oneGbBox = true))
        assertFalse(BufferMemoryKeeper.oneGbLastWarning(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, oneGbBox = false))

        val floorMb = BufferSizing.sizedFloorMb(oneGbBox = true, bitrateBps = 8_000_000L)
        val lc = customControl(budgetMb = 25)
        val k = keeper(lc, floorMb = floorMb, oneGbBox = true)
        giveBack(take(10))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        assertEquals(16 * mb, k.effectiveCapBytes())
        assertEquals(1, lastWarnings)
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
    }

    @Test
    fun `on a 1 GB box the earlier warnings are still judged by the box's numbers`() {
        oneGbTvNumbers()
        val k = keeper(customControl(budgetMb = 25), floorMb = 16, oneGbBox = true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(0, lastWarnings)
    }

    @Test
    fun `a 1 GB box with a hand-set size still takes the last warning, as critical always did`() {
        oneGbTvNumbers()
        val k = keeper(customControl(budgetMb = 60), budgetManaged = false, floorMb = 16, oneGbBox = true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        assertEquals(21 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `2 GB and 4 GB boxes skip the 1 GB rule and take only the warning quarter when the numbers disagree`() {
        for ((totalMem, budgetMb) in listOf((1.9 * 1024 * mb).toLong() to 200L, (3.8 * 1024 * mb).toLong() to 1000L)) {
            val oneGb = BufferSizing.isOneGbBox(totalMem, lowRamDevice = true)
            assertFalse(oneGb)
            val floorMb = BufferSizing.sizedFloorMb(oneGb, 8_000_000L)
            assertEquals(BufferSizing.MIN_SIZED_BUFFER_MB, floorMb)
            oneGbTvNumbers()
            lastWarnings = 0
            val lc = customControl(budgetMb = budgetMb)
            val k = keeper(lc, floorMb = floorMb, oneGbBox = oneGb)
            k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
            assertEquals(budgetMb * mb * 3 / 4, k.effectiveCapBytes())
            assertEquals(budgetMb * mb, lc.uncappedBudgetBytes)
            assertEquals(0, lastWarnings)
            // A warning the numbers confirm cuts to the same caps as before.
            free = BufferSizing.FreeMemory(200 * mb, 130 * mb, false)
            k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
            val expected = maxOf(budgetMb * mb * BufferMemoryKeeper.CRITICAL_SHARE_PERCENT / 100, 50 * mb)
            assertEquals(expected, k.effectiveCapBytes())
            assertEquals(0, lastWarnings)
        }
    }

    @Test
    fun `swap nearly gone with thin room lowers the budget without a warning`() {
        // A 2 GB Xiaomi box during a 4K film: 276 MB available against a 144 MB line, swap empty, no trim warning.
        val lc = customControl(budgetMb = 200)
        val k = keeper(lc)
        free = BufferSizing.FreeMemory(276 * mb, 144 * mb, false)
        swapFree = 0
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        assertTrue(k.effectiveCapBytes() in 1 until 200 * mb)

        val roomy = keeper(customControl(budgetMb = 200))
        free = BufferSizing.FreeMemory(658 * mb, 144 * mb, false)
        roomy.check()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, roomy.pressureLevel)

        val swapLeft = keeper(customControl(budgetMb = 200))
        free = BufferSizing.FreeMemory(276 * mb, 144 * mb, false)
        swapFree = 300
        swapLeft.check()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, swapLeft.pressureLevel)

        val userSize = keeper(customControl(budgetMb = 200), budgetManaged = false)
        swapFree = 0
        userSize.check()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, userSize.pressureLevel)
    }

    @Test
    fun `a box without swap reads -1 and never arms the swap rule`() {
        val thin = BufferSizing.FreeMemory(276 * mb, 144 * mb, false)
        assertFalse(BufferMemoryKeeper.swapRunsOut(thin, -1L))
        assertTrue(BufferMemoryKeeper.swapRunsOut(thin, 0L))
    }

    @Test
    fun `a budget that is not filled yet does not grow on memory the fill will use`() {
        val lc = performanceControl(budgetMb = 731)
        val k = keeper(lc, ceilingMb = 1000)
        // An AM9 at the start of a 4K film: 891 MB available against a 216 MB line, the buffer nearly empty.
        free = BufferSizing.FreeMemory(891 * mb, 216 * mb, false)
        take(10)
        k.check()
        assertEquals(0L, k.grownBytes)
        assertEquals(731 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `a filled budget grows while the box has room beside it`() {
        val lc = performanceControl(budgetMb = 100)
        val k = keeper(lc, ceilingMb = 200)
        free = BufferSizing.FreeMemory(700 * mb, 216 * mb, false)
        take(100)
        k.check()
        assertEquals(32 * mb, k.grownBytes)
        k.check()
        assertEquals(64 * mb, k.grownBytes)
    }

    @Test
    fun `growth stops when the unfilled steps would take the room`() {
        val lc = performanceControl(budgetMb = 100)
        val k = keeper(lc, ceilingMb = 400)
        // Room above the line and margin: 180 MB. Each step adds 32 MB that is not filled.
        free = BufferSizing.FreeMemory(496 * mb, 216 * mb, false)
        take(100)
        repeat(6) { k.check() }
        assertEquals(96 * mb, k.grownBytes)
    }

    @Test
    fun `a paused film does not grow the budget`() {
        val lc = performanceControl(budgetMb = 100)
        val k = keeper(lc, ceilingMb = 200)
        free = BufferSizing.FreeMemory(700 * mb, 216 * mb, false)
        take(100)
        repeat(3) { k.check(playing = false) }
        assertEquals(0L, k.grownBytes)
        k.check(playing = true)
        assertEquals(32 * mb, k.grownBytes)
    }

    @Test
    fun `paused with little room, loading stops at what is held until play`() {
        val lc = performanceControl(budgetMb = 400)
        val k = keeper(lc, ceilingMb = 400)
        // The AM9 paused on a 4K film: 452 MB available against a 216 MB line.
        free = BufferSizing.FreeMemory(452 * mb, 216 * mb, false)
        take(300)
        k.check(playing = false)
        assertEquals(300 * mb, k.pausedCapBytes)
        assertEquals(300 * mb, k.effectiveCapBytes())
        assertEquals(300 * mb, lc.allocatorTargetBytes().toLong())
        take(20)
        k.check(playing = false)
        assertEquals(300 * mb, k.pausedCapBytes)
        k.check(playing = true)
        assertEquals(-1L, k.pausedCapBytes)
        assertEquals(400 * mb, lc.allocatorTargetBytes().toLong())
    }

    @Test
    fun `paused with room to spare keeps loading`() {
        val lc = performanceControl(budgetMb = 400)
        val k = keeper(lc, ceilingMb = 400)
        free = BufferSizing.FreeMemory(1200 * mb, 216 * mb, false)
        take(300)
        k.check(playing = false)
        assertEquals(-1L, k.pausedCapBytes)
        assertEquals(400 * mb, lc.allocatorTargetBytes().toLong())
    }

    @Test
    fun `the paused cap never goes below the floor and joins a pressure cut`() {
        val lc = performanceControl(budgetMb = 400)
        val k = keeper(lc, ceilingMb = 400)
        free = BufferSizing.FreeMemory(452 * mb, 216 * mb, false)
        take(10)
        k.check(playing = false)
        assertEquals(BufferSizing.MIN_SIZED_BUFFER_MB * mb, k.pausedCapBytes)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(minOf(k.capBytes(BufferMemoryKeeper.LEVEL_LOW), k.pausedCapBytes), k.effectiveCapBytes())
    }

    @Test
    fun `leaving the app frees what the teardown hands back as it arrives`() {
        val queued = mutableListOf<Runnable>()
        val stopTrim = AllocatorStopTrim(allocator, background = { queued += it })
        val held = take(64)
        var waits = 0
        stopTrim.trimUntilEmpty(steps = 6, pause = { waits++; if (waits == 2) giveBack(held) })
        assertEquals(1, queued.size)
        queued.single().run()
        assertEquals(0, allocator.totalBytesAllocated)
        assertEquals(0L, allocator.memoryFootprint.toLong())
        assertTrue(waits in 2..3)
    }

    @Test
    fun `background and above count as warnings, ui hidden and the running levels do not`() {
        assertFalse(BufferMemoryKeeper.countsAsWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertFalse(BufferMemoryKeeper.countsAsWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertFalse(BufferMemoryKeeper.countsAsWarning(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(BufferMemoryKeeper.countsAsWarning(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(BufferMemoryKeeper.countsAsWarning(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(BufferMemoryKeeper.countsAsWarning(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun `each warning takes a quarter off and never goes below the floor`() {
        val budget = 500 * mb
        val floor = 50 * mb
        var cap = BufferMemoryKeeper.warningStepDown(-1L, budget, floor)
        assertEquals(375 * mb, cap)
        cap = BufferMemoryKeeper.warningStepDown(cap, budget, floor)
        assertEquals(budget * 9 / 16, cap)
        repeat(20) { cap = BufferMemoryKeeper.warningStepDown(cap, budget, floor) }
        assertEquals(floor, cap)
        assertEquals(30 * mb, BufferMemoryKeeper.warningStepDown(-1L, 30 * mb, floor))
    }

    @Test
    fun `the warning cap comes back a quarter of the budget at a time`() {
        val budget = 400 * mb
        assertEquals(300 * mb, BufferMemoryKeeper.warningStepUp(200 * mb, budget))
        assertEquals(-1L, BufferMemoryKeeper.warningStepUp(300 * mb, budget))
        assertEquals(-1L, BufferMemoryKeeper.warningStepUp(-1L, budget))
    }

    @Test
    fun `the cool-down lasts ten minutes`() {
        val warnedAt = 5_000_000L
        assertFalse(BufferMemoryKeeper.warningCoolDownOver(warnedAt + 9 * 60_000L, warnedAt))
        assertTrue(BufferMemoryKeeper.warningCoolDownOver(warnedAt + 10 * 60_000L, warnedAt))
    }

    @Test
    fun `a background warning with plenty free still gives a quarter back while playing`() {
        // The onn 4K Pro numbers: 474 MB free against a 144 MB line, swap 312 MB free.
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        swapFree = 312
        val lc = customControl(budgetMb = 400)
        val k = keeper(lc)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(300 * mb, k.warningCapBytes)
        assertEquals(300 * mb, k.effectiveCapBytes())
        assertEquals(400 * mb, lc.uncappedBudgetBytes)
        assertEquals(1, memoryWarnings)
        now += 60_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(225 * mb, k.effectiveCapBytes())
        assertEquals(2, memoryWarnings)
    }

    @Test
    fun `ui hidden alone neither cuts nor counts as a warning`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(customControl(budgetMb = 400))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals(0, memoryWarnings)
    }

    @Test
    fun `with the managed budget off a warning does not shrink the buffer`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val lc = customControl(budgetMb = 400)
        val k = keeper(lc, budgetManaged = false)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals(1, memoryWarnings)
    }

    @Test
    fun `a hand-set size gets no address-space room cap while it is far from the limit`() {
        addressSpaceMb = 3_400L
        val lc = customControl(budgetMb = 400)
        val k = keeper(lc, budgetManaged = false)
        take(60)
        k.tendAddressSpace()
        assertEquals(-1L, k.roomCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals((400 * mb).toInt(), lc.allocatorTargetBytes())
    }

    @Test
    fun `a hand-set size gets no paused cap`() {
        val lc = customControl(budgetMb = 400)
        val k = keeper(lc, budgetManaged = false)
        playingNow = false
        k.onPlayingChanged(false)
        free = BufferSizing.FreeMemory(170 * mb, 130 * mb, false)
        take(50)
        k.check(playing = false)
        assertEquals(-1L, k.pausedCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals(0, memoryWarnings)
    }

    @Test
    fun `a hand-set size still lends memory to speed-up downloads`() {
        val k = keeper(customControl(budgetMb = 400), budgetManaged = false)
        take(60)
        k.setLendFloorBytes(150 * mb)
        k.setLentBytes(48 * mb)
        assertEquals(352 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `a hand-set size is trimmed at the failsafe spare above the real limit`() {
        addressSpaceMb = 4_046L
        val lc = customControl(budgetMb = 200)
        val k = keeper(lc, budgetManaged = false, floorMb = 50)
        take(80)
        k.tendAddressSpace()
        assertEquals(50 * mb, k.roomCapBytes)
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
    }

    @Test
    fun `a hand-set size far under the failsafe spare is capped where the limit allows`() {
        addressSpaceMb = 3_762L
        val lc = customControl(budgetMb = 200)
        val k = keeper(lc, budgetManaged = false, floorMb = 50)
        take(80)
        k.tendAddressSpace()
        assertEquals(114 * mb, k.roomCapBytes)
    }

    @Test
    fun `a hand-set size with room under the failsafe keeps no room cap`() {
        addressSpaceMb = 3_000L
        val lc = customControl(budgetMb = 200)
        val k = keeper(lc, budgetManaged = false)
        take(80)
        k.tendAddressSpace()
        assertEquals(-1L, k.roomCapBytes)
    }

    @Test
    fun `a warning on a hand-set size does not reset the critical-cut restore timer`() {
        addressSpaceMb = 3_000L
        val lc = customControl(budgetMb = 100)
        val k = keeper(lc, budgetManaged = false)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        now += 50_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        free = BufferSizing.FreeMemory(200 * mb, 130 * mb, false)
        now += BufferMemoryKeeper.RESTORE_QUIET_MS - 49_000L
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals((100 * mb).toInt(), lc.allocatorTargetBytes())
    }

    @Test
    fun `turning Managed off lifts an address-space cap at once`() {
        addressSpaceMb = 3_500L
        val lc = customControl(budgetMb = 300)
        val k = keeper(lc)
        take(60)
        k.tendAddressSpace()
        assertEquals(50 * mb, k.roomCapBytes)
        k.setBudgetManaged(false)
        assertEquals(-1L, k.roomCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
    }

    @Test
    fun `no growth and no lift for ten minutes after a warning, then a quarter back per check`() {
        free = BufferSizing.FreeMemory(1_200 * mb, 144 * mb, false)
        swapFree = -1
        val lc = performanceControl(budgetMb = 200)
        val k = keeper(lc, ceilingMb = 400)
        take(200)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(150 * mb, k.effectiveCapBytes())
        now += 9 * 60_000L
        k.check()
        assertEquals(150 * mb, k.effectiveCapBytes())
        assertEquals(0L, k.grownBytes)
        now += 60_000L
        k.check()
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals(0L, k.grownBytes)
        now += 10_000L
        k.check()
        assertEquals(32 * mb, k.grownBytes)
    }

    @Test
    fun `without warnings the budget and its growth are as before`() {
        free = BufferSizing.FreeMemory(1_200 * mb, 144 * mb, false)
        swapFree = -1
        val lc = performanceControl(budgetMb = 200)
        val k = keeper(lc, ceilingMb = 400)
        take(200)
        k.check()
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(32 * mb, k.grownBytes)
        assertEquals(232 * mb, lc.uncappedBudgetBytes)
    }

    @Test
    fun `a burst of warnings within five seconds is one cut`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(customControl(budgetMb = 400))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        now += 2_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        now += 2_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(300 * mb, k.effectiveCapBytes())
        assertEquals(listOf(400 * mb to 300 * mb), warningCuts)
        now += 5_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(225 * mb, k.effectiveCapBytes())
        assertEquals(2, warningCuts.size)
    }

    @Test
    fun `frequent warnings settle at twenty seconds of a 4K film, not at 50 MB`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(customControl(budgetMb = 500))
        val remux = 80_000_000L
        k.setStreamBitrate(remux)
        val floor = remux / 8 * 20
        assertEquals(floor, k.warningFloorBytes)
        repeat(12) {
            k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            now += 6 * 60_000L
        }
        assertEquals(floor, k.effectiveCapBytes())
    }

    @Test
    fun `the warning floor is 50 MB while the bitrate is unknown and never above the budget`() {
        assertEquals(50 * mb, BufferMemoryKeeper.warningFloorBytes(0L))
        assertEquals(50 * mb, BufferMemoryKeeper.warningFloorBytes(8_000_000L))
        assertEquals(200_000_000L, BufferMemoryKeeper.warningFloorBytes(80_000_000L))
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(customControl(budgetMb = 150))
        k.setStreamBitrate(80_000_000L)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(150 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `a warning in the background or while paused leaves the buffer, pictures still go`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        front = false
        val back = keeper(customControl(budgetMb = 400))
        back.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(-1L, back.warningCapBytes)
        assertEquals(-1L, back.effectiveCapBytes())
        front = true
        playingNow = false
        val paused = keeper(customControl(budgetMb = 400))
        paused.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(-1L, paused.effectiveCapBytes())
        assertEquals(2, memoryWarnings)
        assertTrue(warningCuts.isEmpty())
        paused.onPlayingChanged(true)
        paused.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(300 * mb, paused.effectiveCapBytes())
    }

    @Test
    fun `running critical while playing in front cuts once per burst, running low and Fire OS keep the old rule`() {
        assertTrue(BufferMemoryKeeper.cutsOnWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, fireOs = false))
        assertFalse(BufferMemoryKeeper.cutsOnWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, fireOs = true))
        assertFalse(BufferMemoryKeeper.cutsOnWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, fireOs = false))
        assertFalse(BufferMemoryKeeper.cutsOnWarning(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, fireOs = false))
        assertTrue(BufferMemoryKeeper.cutsOnWarning(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, fireOs = true))

        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(customControl(budgetMb = 400))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        now += 1_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(300 * mb, k.effectiveCapBytes())
        assertEquals(1, warningCuts.size)

        val low = keeper(customControl(budgetMb = 400))
        low.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(-1L, low.effectiveCapBytes())

        fireOs = true
        val fire = keeper(customControl(budgetMb = 400))
        fire.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(-1L, fire.effectiveCapBytes())
        assertEquals(1, warningCuts.size)
    }

    @Test
    fun `a warning inside a burst still gives idle memory back`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(customControl(budgetMb = 400))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        giveBack(take(40))
        now += 1_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        assertTrue(allocator.availableBytes <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
        assertEquals(1, warningCuts.size)
    }

    @Test
    fun `a paused film with real low memory goes to the critical cap at once`() {
        playingNow = false
        free = BufferSizing.FreeMemory(150 * mb, 144 * mb, true)
        val k = keeper(customControl(budgetMb = 400))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        assertTrue(k.effectiveCapBytes() in 0 until 400 * mb)
    }

    @Test
    fun `warnings that keep coming within 5 s of each other stay one cut`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(customControl(budgetMb = 400))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        now += 4_900L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        now += 4_900L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(1, warningCuts.size)
        now += BufferMemoryKeeper.WARNING_BURST_MS
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(2, warningCuts.size)
    }

    @Test
    fun `a warning while a film plays behind another app does not cut`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        front = false
        val k = keeper(customControl(budgetMb = 400))
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(0, warningCuts.size)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(1, memoryWarnings)
    }

    @Test
    fun `a bitrate learnt mid-film raises a warning cap that sits below its floor`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(customControl(budgetMb = 400))
        repeat(12) {
            k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            now += 6 * 60_000L
        }
        assertEquals(50 * mb, k.effectiveCapBytes())
        k.setStreamBitrate(80_000_000L)
        assertEquals(200_000_000L, k.warningCapBytes)
        assertEquals(200_000_000L, k.effectiveCapBytes())
    }

    @Test
    fun `stock buffers take a quarter off on a warning while playing in front`() {
        free = BufferSizing.FreeMemory(474 * mb, 144 * mb, false)
        val k = keeper(performanceControl(budgetMb = 84), warningsOnly = true)
        k.attach()
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(63 * mb, k.warningCapBytes)
        assertEquals(63 * mb, k.effectiveCapBytes())
        assertEquals(1, memoryWarnings)
        assertEquals(listOf(84 * mb to 63 * mb), warningCuts)
        k.detach()
    }

    @Test
    fun `stock buffers on a warning the box confirms limit the downloads and get it all back later`() {
        val k = keeper(performanceControl(budgetMb = 84), warningsOnly = true)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        assertEquals(listOf(true), criticalTold)
        assertEquals(1, memoryWarnings)
        now += BufferMemoryKeeper.WARNING_COOL_DOWN_MS
        repeat(4) {
            k.check()
            now += BufferMemoryKeeper.RESTORE_QUIET_MS
        }
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals(listOf(true, false), criticalTold)
    }

    @Test
    fun `stock buffers change nothing without a warning`() {
        free = BufferSizing.FreeMemory(150 * mb, 144 * mb, true)
        swapFree = 10
        addressSpaceMb = 3_500L
        playingNow = false
        val lc = performanceControl(budgetMb = 84)
        giveBack(take(20))
        val idle = allocator.availableBytes
        val k = keeper(lc, warningsOnly = true)
        k.attach()
        repeat(10) {
            k.onTick(playing = false)
            now += BufferMemoryKeeper.RESTORE_QUIET_MS
        }
        k.onTick(playing = true)
        k.onSeek()
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertTrue(delayed.isEmpty())
        assertEquals(0, freeReads)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(-1L, k.roomCapBytes)
        assertEquals(-1L, k.pausedCapBytes)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals(84 * 1024 * 1024, lc.allocatorTargetBytes())
        assertEquals(idle, allocator.availableBytes)
        assertEquals(0, memoryWarnings)
        assertTrue(criticalTold.isEmpty())
        k.detach()
    }

    private fun stockControl() = ReservableLoadControl(
        allocator = allocator,
        minBufferMs = 50_000,
        maxBufferMs = 50_000,
        bufferForPlaybackMs = 2_500,
        bufferForPlaybackAfterRebufferMs = 5_000,
        targetBufferBytes = C.LENGTH_UNSET,
        prioritizeTimeOverSizeThresholds = false,
        backBufferDurationMs = 0,
        retainBackBufferFromKeyframe = false,
    ).also { it.onPrepared(playerId) }

    private fun selectFilmTracks(lc: ReservableLoadControl) {
        val video = FixedTrackSelection(TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).build()), 0)
        val audio = FixedTrackSelection(TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3).build()), 0)
        lc.onTracksSelected(params(0), TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>(video, audio))
    }

    @Test
    fun `a warning while the link opens never caps stock buffers at nothing and follows the budget once known`() {
        fireOs = true
        val lc = stockControl()
        val k = keeper(lc, warningsOnly = true)
        k.attach()
        assertEquals(0L, lc.uncappedBudgetBytes)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        assertEquals(-1L, k.effectiveCapBytes())
        selectFilmTracks(lc)
        val budget = lc.uncappedBudgetBytes
        assertEquals(2_200L * segment, budget)
        k.check()
        val cap = budget * BufferMemoryKeeper.LOW_SHARE_PERCENT / 100
        assertEquals(cap, k.effectiveCapBytes())
        assertEquals(cap, lc.allocatorTargetBytes().toLong())
        k.detach()
    }

    @Test
    fun `a warning cut before stock buffers have a size takes a quarter off the real budget once known`() {
        val lc = stockControl()
        val k = keeper(lc, warningsOnly = true)
        k.attach()
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(1, memoryWarnings)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertTrue(warningCuts.isEmpty())
        selectFilmTracks(lc)
        k.check()
        val budget = lc.uncappedBudgetBytes
        val cap = budget - budget / 4
        assertTrue(cap > 100 * mb)
        assertEquals(cap, k.warningCapBytes)
        assertEquals(cap, k.effectiveCapBytes())
        assertEquals(cap, lc.allocatorTargetBytes().toLong())
        assertEquals(listOf(budget to cap), warningCuts)
        k.detach()
    }

    @Test
    fun `on a box under 1_5 GB running moderate lets go of the speed-up pieces and nothing else`() {
        var releases = 0
        val lc = performanceControl(budgetMb = 28)
        val k = keeper(lc, warningsOnly = true, onModerate = { releases++ })
        k.attach()
        try {
            MemoryPressure.dispatch(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
            assertEquals(1, releases)
            assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
            assertEquals(-1L, k.warningCapBytes)
            assertEquals(-1L, k.effectiveCapBytes())
            assertEquals(0, freeReads)
            assertEquals(0, memoryWarnings)
            assertEquals(28 * 1024 * 1024, lc.allocatorTargetBytes())
        } finally {
            k.detach()
        }
        MemoryPressure.dispatch(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        assertEquals(1, releases)
    }

    @Test
    fun `paused on a small box with little room lets go of the speed-up pieces once a pause`() {
        // The onn 4K (476): 215 MB free against a 144 MB line, film paused.
        free = BufferSizing.FreeMemory(215 * mb, 144 * mb, false)
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        take(31)
        k.check(playing = false)
        assertEquals(1, pausedPieceDrops)
        assertTrue(k.pausedPiecesDropped)
        assertEquals(50 * mb, k.pausedCapBytes)
        k.check(playing = false)
        assertEquals(1, pausedPieceDrops)
        k.check(playing = true)
        assertFalse(k.pausedPiecesDropped)
        k.check(playing = false)
        assertEquals(2, pausedPieceDrops)
    }

    @Test
    fun `a second pause soon after playing again lets go of the pieces again`() {
        free = BufferSizing.FreeMemory(215 * mb, 144 * mb, false)
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        k.onPlayingChanged(false)
        k.check(playing = false)
        assertEquals(1, pausedPieceDrops)
        k.onPlayingChanged(true)
        assertFalse(k.pausedPiecesDropped)
        k.onPlayingChanged(false)
        k.check(playing = false)
        assertEquals(2, pausedPieceDrops)
    }

    @Test
    fun `a playing film on a small box keeps its speed-up pieces`() {
        free = BufferSizing.FreeMemory(215 * mb, 144 * mb, false)
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        repeat(5) { k.check(playing = true) }
        assertEquals(0, pausedPieceDrops)
    }

    @Test
    fun `a paused film on a small box with room to spare keeps its speed-up pieces`() {
        free = BufferSizing.FreeMemory(900 * mb, 144 * mb, false)
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        k.check(playing = false)
        assertEquals(0, pausedPieceDrops)
    }

    @Test
    fun `a 4 GB box keeps its speed-up pieces while paused with little room`() {
        free = BufferSizing.FreeMemory(452 * mb, 216 * mb, false)
        val k = keeper(performanceControl(budgetMb = 400), ceilingMb = 400)
        take(300)
        k.check(playing = false)
        assertEquals(300 * mb, k.pausedCapBytes)
        assertEquals(0, pausedPieceDrops)
        assertFalse(k.pausedPiecesDropped)
    }

    @Test
    fun `stock buffers on a small box let go of the speed-up pieces while paused with little room, and nothing else`() {
        free = BufferSizing.FreeMemory(215 * mb, 144 * mb, false)
        swapFree = 72
        playingNow = false
        val lc = performanceControl(budgetMb = 84)
        take(31)
        val k = keeper(lc, warningsOnly = true, smallBox = true)
        k.attach()
        k.onTick(playing = true)
        assertEquals(1, freeReads)
        assertEquals(0, pausedPieceDrops)
        repeat(3) {
            k.onTick(playing = false)
            now += BufferMemoryKeeper.RESTORE_QUIET_MS
        }
        assertEquals(1, pausedPieceDrops)
        assertEquals(4, freeReads)
        assertEquals(0, boxPressures)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(-1L, k.pausedCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals(84 * 1024 * 1024, lc.allocatorTargetBytes())
        k.detach()
    }

    @Test
    fun `a small box out of swap near its line tells the other holders once, then every few minutes`() {
        // Report 892: 2 GB box, Android 14, film paused, swap 0 of 599 MB, 233 MB against a 144 MB line.
        free = BufferSizing.FreeMemory(233 * mb, 144 * mb, false)
        swapFree = 0
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        k.check(playing = false)
        assertEquals(1, boxPressures)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        now += BufferMemoryKeeper.BOX_PRESSURE_REPEAT_MS - 1
        k.check(playing = false)
        assertEquals(1, boxPressures)
        now += 1
        k.check(playing = true)
        assertEquals(2, boxPressures)
    }

    @Test
    fun `the holders hear whether the film is paused, and the box stays short until it recovers`() {
        free = BufferSizing.FreeMemory(233 * mb, 144 * mb, false)
        swapFree = 0
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        k.check(playing = true)
        now += 10_000
        k.check(playing = false)
        assertEquals(listOf(true), boxPressurePlaying)
        assertTrue(k.boxShort)
        free = BufferSizing.FreeMemory(900 * mb, 144 * mb, false)
        now += 10_000
        k.check(playing = false)
        assertFalse(k.boxShort)
    }

    @Test
    fun `a bigger box is never short in the keeper's eyes`() {
        free = BufferSizing.FreeMemory(140 * mb, 144 * mb, true)
        val k = keeper(performanceControl(budgetMb = 400), ceilingMb = 400)
        k.check(playing = false)
        assertFalse(k.boxShort)
    }

    @Test
    fun `a paused live stream past its window holds its buffer empty until play`() {
        // 34 MB held while a live stream sits paused, 89 MB above the line with swap gone.
        free = BufferSizing.FreeMemory(233 * mb, 144 * mb, false)
        swapFree = 0
        playingNow = false
        val lc = performanceControl(budgetMb = 84)
        val k = keeper(lc, smallBox = true)
        val held = take(34)
        k.check(playing = false)
        var jumped = 0
        k.emptyPausedBuffer { jumped++ }
        assertEquals(1, jumped)
        assertEquals(0L, k.pausedCapBytes)
        assertEquals(0L, k.effectiveCapBytes())
        assertEquals(0, lc.allocatorTargetBytes())
        giveBack(held)
        k.trimIdle("seek")
        assertTrue(allocator.totalBytesAllocated == 0 && allocator.memoryFootprint <= BufferMemoryKeeper.KEEP_IDLE_BYTES)
        k.onPlayingChanged(true)
        assertEquals(-1L, k.pausedCapBytes)
        assertEquals(k.capBytes(BufferMemoryKeeper.LEVEL_LOW), lc.allocatorTargetBytes().toLong())
        k.detach()
    }

    @Test
    fun `the live buffer stays on a bigger box, while playing, and with a hand-set size`() {
        playingNow = false
        var jumped = 0
        keeper(performanceControl(budgetMb = 84)).emptyPausedBuffer { jumped++ }
        playingNow = true
        keeper(performanceControl(budgetMb = 84), smallBox = true).emptyPausedBuffer { jumped++ }
        playingNow = false
        keeper(performanceControl(budgetMb = 84), budgetManaged = false, smallBox = true).emptyPausedBuffer { jumped++ }
        keeper(performanceControl(budgetMb = 84), warningsOnly = true, smallBox = true).emptyPausedBuffer { jumped++ }
        assertEquals(0, jumped)
    }

    @Test
    fun `a small box that recovers and runs short again tells the holders straight away`() {
        free = BufferSizing.FreeMemory(140 * mb, 144 * mb, true)
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        k.check(playing = true)
        free = BufferSizing.FreeMemory(900 * mb, 144 * mb, false)
        now += 10_000
        k.check(playing = true)
        free = BufferSizing.FreeMemory(140 * mb, 144 * mb, true)
        now += 10_000
        k.check(playing = true)
        assertEquals(2, boxPressures)
    }

    @Test
    fun `stock buffers on a small box past its line tell the holders and cut nothing`() {
        free = BufferSizing.FreeMemory(140 * mb, 144 * mb, true)
        swapFree = 0
        val lc = performanceControl(budgetMb = 84)
        val k = keeper(lc, warningsOnly = true, smallBox = true)
        k.check(playing = true)
        assertEquals(listOf(true), boxPressurePlaying)
        assertTrue(k.boxShort)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(84 * 1024 * 1024, lc.allocatorTargetBytes())
    }

    @Test
    fun `stock buffers on a small box out of swap near the line, paused, tell the holders once and keep the buffer`() {
        // Paused with swap at 40, then 0, then 4 MB, 200 to 240 MB free against a 144 MB line.
        playingNow = false
        val lc = performanceControl(budgetMb = 84)
        val k = keeper(lc, warningsOnly = true, smallBox = true)
        for ((availMb, swapMb) in listOf(200L to 40L, 240L to 0L, 220L to 4L)) {
            free = BufferSizing.FreeMemory(availMb * mb, 144 * mb, false)
            swapFree = swapMb
            k.onTick(playing = false)
            assertTrue(k.boxShort)
            now += 60_000L
        }
        assertEquals(1, boxPressures)
        assertEquals(listOf(false), boxPressurePlaying)
        assertEquals(BufferMemoryKeeper.LEVEL_NONE, k.pressureLevel)
        assertEquals(-1L, k.pausedCapBytes)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(84 * 1024 * 1024, lc.allocatorTargetBytes())
        var jumped = 0
        k.emptyPausedBuffer { jumped++ }
        assertEquals(0, jumped)
        now += BufferMemoryKeeper.BOX_PRESSURE_REPEAT_MS
        k.onTick(playing = false)
        assertEquals(2, boxPressures)
        free = BufferSizing.FreeMemory(600 * mb, 144 * mb, false)
        swapFree = 300
        k.onTick(playing = false)
        assertFalse(k.boxShort)
    }

    @Test
    fun `stock buffers on a small box with an Android warning still watch the box's numbers`() {
        val lc = performanceControl(budgetMb = 84)
        val k = keeper(lc, warningsOnly = true, smallBox = true)
        warn(k, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        free = BufferSizing.FreeMemory(220 * mb, 144 * mb, false)
        swapFree = 4
        now += 10_000L
        k.check(playing = false)
        assertTrue(k.boxShort)
        assertEquals(1, boxPressures)
    }

    @Test
    fun `stock buffers on a bigger box with the same numbers read and tell nothing`() {
        free = BufferSizing.FreeMemory(220 * mb, 144 * mb, false)
        swapFree = 4
        playingNow = false
        val k = keeper(performanceControl(budgetMb = 84), warningsOnly = true)
        repeat(3) { k.onTick(playing = false) }
        assertEquals(0, boxPressures)
        assertFalse(k.boxShort)
        assertEquals(0, freeReads)
    }

    @Test
    fun `a small box past its low-memory line tells the other holders`() {
        free = BufferSizing.FreeMemory(140 * mb, 144 * mb, true)
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        k.check(playing = true)
        assertEquals(1, boxPressures)
    }

    @Test
    fun `a small box with room, or swap left, tells nobody`() {
        val k = keeper(performanceControl(budgetMb = 84), smallBox = true)
        free = BufferSizing.FreeMemory(900 * mb, 144 * mb, false)
        swapFree = 0
        k.check(playing = false)
        free = BufferSizing.FreeMemory(233 * mb, 144 * mb, false)
        swapFree = 300
        k.check(playing = false)
        assertEquals(0, boxPressures)
    }

    @Test
    fun `a bigger box out of swap near its line tells nobody`() {
        free = BufferSizing.FreeMemory(233 * mb, 144 * mb, false)
        swapFree = 0
        val k = keeper(performanceControl(budgetMb = 400), ceilingMb = 400)
        k.check(playing = false)
        free = BufferSizing.FreeMemory(140 * mb, 144 * mb, true)
        now += BufferMemoryKeeper.BOX_PRESSURE_REPEAT_MS
        k.check(playing = false)
        assertEquals(0, boxPressures)
    }

    @Test
    fun `stock buffers on a 4 GB box read nothing and drop nothing while paused`() {
        free = BufferSizing.FreeMemory(215 * mb, 144 * mb, false)
        playingNow = false
        val k = keeper(performanceControl(budgetMb = 84), warningsOnly = true)
        k.attach()
        repeat(3) { k.onTick(playing = false) }
        assertEquals(0, freeReads)
        assertEquals(0, pausedPieceDrops)
        k.detach()
    }

    @Test
    fun `a Fire Stick's critical warning with room above the line keeps the downloads`() {
        fireOs = true
        // Build 1669, a 4K remux's start: 219 MB against a 144 MB line, swap at 42 MB.
        free = BufferSizing.FreeMemory(219 * mb, 144 * mb, false)
        swapFree = 42
        val k = keeper(performanceControl(budgetMb = 50), smallBox = true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        assertFalse(criticalTold.contains(true))
        now += 1_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        assertFalse(criticalTold.contains(true))
        k.detach()
    }

    @Test
    fun `a Fire Stick's critical warning still counts near the line, past it, or off a small box`() {
        fireOs = true
        swapFree = 42
        free = BufferSizing.FreeMemory(190 * mb, 144 * mb, false)
        val near = keeper(performanceControl(budgetMb = 50), smallBox = true)
        near.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, near.pressureLevel)
        near.detach()

        free = BufferSizing.FreeMemory(219 * mb, 144 * mb, true)
        val past = keeper(performanceControl(budgetMb = 50), smallBox = true)
        past.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, past.pressureLevel)
        past.detach()

        free = BufferSizing.FreeMemory(219 * mb, 144 * mb, false)
        val oneGb = keeper(performanceControl(budgetMb = 50), smallBox = true, oneGbBox = true)
        oneGb.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, oneGb.pressureLevel)
        oneGb.detach()

        val big = keeper(performanceControl(budgetMb = 50))
        big.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, big.pressureLevel)
        big.detach()

        val complete = keeper(performanceControl(budgetMb = 50), smallBox = true)
        complete.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, complete.pressureLevel)
        complete.detach()

        // A size set by hand has no tick that steps a low level up again.
        val byHand = keeper(performanceControl(budgetMb = 50), budgetManaged = false, smallBox = true)
        byHand.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, byHand.pressureLevel)
        byHand.detach()

        fireOs = false
        val android = keeper(performanceControl(budgetMb = 50), smallBox = true)
        android.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, android.pressureLevel)
        android.detach()
    }

    @Test
    fun `a Fire Stick held at low steps up to critical once swap runs out near the line`() {
        fireOs = true
        swapFree = 42
        free = BufferSizing.FreeMemory(219 * mb, 144 * mb, false)
        val k = keeper(performanceControl(budgetMb = 50), smallBox = true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(BufferMemoryKeeper.LEVEL_LOW, k.pressureLevel)
        free = BufferSizing.FreeMemory(190 * mb, 144 * mb, false)
        swapFree = 5
        now += BufferMemoryKeeper.ESCALATE_AFTER_MS
        k.check()
        assertEquals(BufferMemoryKeeper.LEVEL_CRITICAL, k.pressureLevel)
        assertTrue(criticalTold.contains(true))
        k.detach()
    }
}
