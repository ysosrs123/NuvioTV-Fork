package com.nuvio.tv.core.player

import android.content.ComponentCallbacks2
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Gives idle buffer memory back to the box and lowers the buffer budget while the box is short of memory. A budget
 * that was sized down to the memory free at the start grows back towards [ceilingBytes], a step at a time, once the
 * box has room again. Growth only changes how far ahead the player may read; nothing buffered is dropped.
 * All work runs on its own thread, never on the playback thread.
 */
@UnstableApi
class BufferMemoryKeeper(
    val control: BufferBudgetControl,
    private val freeMemory: () -> BufferSizing.FreeMemory?,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val worker: Worker = SharedWorker,
    budgetManaged: Boolean = true,
    /** The box's own size for this budget; 0 or no more than the built budget means no growth. */
    ceilingBytes: Long = 0L,
    private val swapFreeMb: () -> Long = { -1L },
    /** MB of address space the process uses on a 32-bit box ([BufferSizing.addressSpaceUsedMbOn32Bit]); null on 64-bit. */
    private val addressSpaceUsedMb: () -> Long? = { null },
    private val addressSpaceCeilingMb: () -> Long = { BufferSizing.addressSpaceCeiling32BitMb },
    private val addressSpaceLimitMb: () -> Long = { BufferSizing.addressSpaceLimit32BitMb },
    private val addressMemo: AddressSpaceMemo = AddressSpaceMemo(),
    /** The least a pressure cut or the lending leaves; [BufferSizing.sizedFloorMb]. */
    floorBytes: Long = BufferSizing.MIN_SIZED_BUFFER_MB * MB,
    /** A 1 GB box ([BufferSizing.isOneGbBox]): Android's last warning always counts. */
    private val oneGbBox: Boolean = false,
    private val onLastWarning: () -> Unit = {},
    /** True when the level reaches critical, false when it leaves it or the keeper is detached. Runs on the worker. */
    private val onCritical: (Boolean) -> Unit = {},
    /** Android warned at [ComponentCallbacks2.TRIM_MEMORY_BACKGROUND] or above. Runs on the worker. */
    private val onMemoryWarning: () -> Unit = {},
    /** The buffer limit before and after a warning cut. Runs on the worker. */
    private val onWarningCut: (Long, Long) -> Unit = { _, _ -> },
    private val inFront: () -> Boolean = { MemoryPressure.inFront },
    /** Fire OS sends RUNNING_CRITICAL to every app with hundreds of MB free; there only the box's numbers count. */
    private val fireOs: Boolean = false,
    /**
     * Stock buffers: only Android's warnings act on the buffer. On small boxes the box's own numbers are still read to
     * tell the other holders ([onBoxPressure], [boxShort]).
     */
    val warningsOnly: Boolean = false,
    /** Set on boxes under 1.5 GB: RUNNING_MODERATE lets go of the speed-up pieces and nothing else. Runs on the worker. */
    private val onModerateWarning: (() -> Unit)? = null,
    /** A box under [BufferSizing.SMALL_BOX_RAM_BYTES]: a paused film with little room lets go of its speed-up pieces. */
    val smallBox: Boolean = false,
    /**
     * A small box from [BufferSizing.PAUSED_CUT_PROOF_FROM_BYTES]: a warning while paused cuts the buffer only when
     * the box's own numbers back it ([warningStands]). Below that the warning alone is enough.
     */
    private val pausedCutNeedsProof: Boolean = false,
    /** Drops the speed-up pieces past the reader's next one on Android's last warning ([lastWarningDropsPieces]). */
    private val onLastWarningPieces: () -> Unit = {},
    /** Drops the speed-up pieces past the reader's next one. Runs on the worker. */
    private val onPausedPieces: () -> Unit = {},
    /**
     * Small boxes: the box's own numbers say it is short of memory. Android 14 and later send no RUNNING warnings to
     * the app in front, so this stands in for them. Gets whether the film plays; returns whether anything was told.
     * Runs on the worker.
     */
    private val onBoxPressure: (Boolean) -> Boolean = { false },
    /**
     * Android 14 and later: no RUNNING_CRITICAL reaches the app in front, so [ESCALATE_AFTER_MS] of lowMemory with swap
     * used up stands in for it, for a hand-set size too.
     */
    private val noForegroundWarnings: Boolean = false,
) {
    interface Worker {
        fun run(task: () -> Unit)
        fun runLater(delayMs: Long, task: () -> Unit)
    }

    @Volatile var pressureLevel: Int = LEVEL_NONE
        private set
    @Volatile private var lastPressureAtMs = 0L
    @Volatile private var lastCheckLogAtMs = Long.MIN_VALUE / 2
    @Volatile private var levelSetAtMs = 0L
    /** When [pressureLevel] last changed, on [clock]; 0 while it never has. */
    val levelChangedAtMs: Long get() = levelSetAtMs
    @Volatile private var lastSeekAtMs = 0L
    @Volatile private var seekTrimQueued = false
    @Volatile private var detached = false
    private var criticalTold = false
    @Volatile var lentBytes: Long = 0L
        private set
    /** What the lending may never take the buffer below (seconds of film), on top of the sized floor. */
    @Volatile var lendFloorBytes: Long = 0L
        private set
    /** Lending waits until the film has its first picture and its start cushion. */
    @Volatile var lendingHeld: Boolean = false
        private set
    /** Off: a size the user set is only cut when memory is critical; idle memory is still given back. */
    @Volatile var budgetManaged: Boolean = budgetManaged
        private set
    @Volatile var ceilingBytes: Long = ceilingBytes.coerceAtLeast(0L)
        private set
    /** Budget added above the built size so far. */
    @Volatile var grownBytes: Long = 0L
        private set
    /** Where loading stops while paused with little room; -1 while playing or with room. */
    @Volatile var pausedCapBytes: Long = -1L
        private set
    @Volatile var floorBytes: Long = floorBytes.coerceAtLeast(0L)
        private set
    /** The speed-up pieces were let go during this pause. */
    @Volatile var pausedPiecesDropped: Boolean = false
        private set
    /** Lowered a quarter by each background-level warning; -1 while none applies. */
    @Volatile var warningCapBytes: Long = -1L
        private set
    @Volatile private var lastWarningAtMs = Long.MIN_VALUE / 2
    private var lastPieceDropAtMs = Long.MIN_VALUE / 2
    private var lastBoxPressureAtMs = Long.MIN_VALUE / 2
    private var boxShortTold = false
    private var handSetShortSinceMs = NOT_SHORT
    /** Small boxes: the box's own numbers said it is short of memory at the last check. */
    @Volatile var boxShort: Boolean = false
        private set
    /**
     * Warning cuts in this film that the box's own numbers backed, and when the cap last lifted a step; [WarningRegrow]
     * paces the way back by them. [onNewFilm] starts the count again.
     */
    @Volatile private var warningCuts = 0
    @Volatile private var lastStepUpAtMs = Long.MIN_VALUE / 2
    /** A warning cut that came before the budget had a size (stock buffers before the first track selection). */
    @Volatile private var warningCutPending = false
    /** The budget the cap was last worked out from; [Long.MIN_VALUE] until a cap was first applied. */
    @Volatile private var appliedBudgetBytes = Long.MIN_VALUE
    /** Seconds of film at the stream's bitrate that warnings alone never cut below; [warningFloorBytes]. */
    @Volatile var warningFloorBytes: Long = MIN_WARNING_FLOOR_BYTES
        private set
    @Volatile var playing: Boolean = false
        private set
    /** 32-bit only: what is held plus the address space left under the ceiling; -1 while there is room for the budget. */
    @Volatile var roomCapBytes: Long = -1L
        private set

    private val trimListener: (Int) -> Unit = ::onTrimMemory

    fun attach() {
        val from = if (onModerateWarning != null) ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE
            else ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        MemoryPressure.addListener(from, trimListener)
        if (!warningsOnly) worker.run { tendAddressSpace() }
    }

    fun detach() {
        detached = true
        boxShort = false
        if (appliedThumbReserveMb > 0L) BufferSizing.thumbMemoryReserveApplied = false
        control.setAddressSpaceCapBytes(-1L)
        MemoryPressure.removeListener(trimListener)
        worker.run { tellCritical() }
    }

    private fun tellCritical() {
        val critical = !detached && pressureLevel == LEVEL_CRITICAL
        if (critical == criticalTold) return
        criticalTold = critical
        runCatching { onCritical(critical) }
    }

    fun onTrimMemory(level: Int) {
        if (detached) return
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            val release = onModerateWarning ?: return
            worker.run {
                runCatching(release)
                Log.i(TAG, "BUFFER_MEMORY: trim:$level speed-up pieces let go")
            }
            return
        }
        val wanted = when {
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> LEVEL_NONE
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> LEVEL_CRITICAL
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> LEVEL_LOW
            else -> LEVEL_NONE
        }
        worker.run {
            if (wanted == LEVEL_NONE) {
                if (!warningsOnly) trimIdle("trim:$level")
                return@run
            }
            if (oneGbLastWarning(level, oneGbBox)) {
                raise(LEVEL_CRITICAL, "trim:$level oneGb")
                runCatching(onLastWarning)
                return@run
            }
            if (lastWarningDropsPieces(level, smallBox && pausedCutNeedsProof, fireOs, playing,
                    runCatching(inFront).getOrDefault(false))) {
                dropPiecesOnLastWarning(level)
            }
            val background = countsAsWarning(level)
            val warning = cutsOnWarning(level, fireOs)
            val cuts = warning && (playing || pausedCut()) && runCatching(inFront).getOrDefault(false)
            if (background || cuts) runCatching(onMemoryWarning)
            if (cuts) stepDownForWarning(level)
            val free = freeMemory()
            val swap = swapFreeMb()
            if (free == null || warningStands(free, swap, budgetManaged)) {
                val fireRoom = free != null && fireOs && smallBox && !oneGbBox && budgetManaged &&
                    level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && fireCriticalHasRoom(free)
                if (wanted == LEVEL_CRITICAL && fireRoom) {
                    raise(LEVEL_LOW, "trim:$level fire room")
                    return@run
                }
                raise(wanted, "trim:$level")
                return@run
            }
            if (cuts && budgetManaged) return@run
            val freed = trimIdle(null)
            Log.i(TAG, "BUFFER_MEMORY: trim:$level set aside availMb=${free.availMb} thresholdMb=${free.thresholdMb} " +
                "swapFreeMb=$swap freedMb=${freed / MB}")
        }
    }

    private fun dropPiecesOnLastWarning(level: Int) {
        val now = clock()
        if (warningInBurst(now, lastPieceDropAtMs)) return
        lastPieceDropAtMs = now
        runCatching(onLastWarningPieces)
        Log.i(TAG, "BUFFER_MEMORY: last warning trim:$level speed-up pieces past the next one let go")
    }

    private fun pausedCut(): Boolean {
        if (!smallBox) return false
        if (!pausedCutNeedsProof) return true
        val free = freeMemory() ?: return true
        return warningStands(free, swapFreeMb(), budgetManaged)
    }

    /**
     * A warning while a film plays in front counts whatever the free memory reads: the buffer gives a quarter back
     * (one cut per burst, never below the warning floor) and stays smaller for [WARNING_COOL_DOWN_MS].
     */
    private fun stepDownForWarning(level: Int) {
        if (!budgetManaged) return
        val now = clock()
        val inBurst = warningInBurst(now, lastWarningAtMs)
        lastWarningAtMs = now
        lastPressureAtMs = now
        if (grownBytes > 0L) {
            grownBytes = 0L
            control.setGrowthBytes(0L)
        }
        if (inBurst) {
            trimIdle(null)
            return
        }
        val budget = control.uncappedBudgetBytes
        if (budget <= 0L) {
            warningCutPending = true
            val freed = trimIdle(null)
            Log.i(TAG, "BUFFER_MEMORY: warning trim:$level waits for the budget freedMb=${freed / MB}")
            return
        }
        cutForWarning(budget)
        val freed = trimIdle(null)
        Log.i(TAG, "BUFFER_MEMORY: warning trim:$level capMb=${capOrBudgetMb()} budgetMb=${budget / MB} " +
            "floorMb=${warningFloorBytes / MB} freedMb=${freed / MB}")
    }

    private fun cutForWarning(budget: Long) {
        val before = effectiveCapBytes().takeIf { it >= 0L } ?: budget
        if (freeMemory()?.let { warningStands(it, swapFreeMb()) } == true) warningCuts++
        warningCapBytes = warningStepDown(warningCapBytes, budget, maxOf(floorBytes, warningFloorBytes))
        applyTarget()
        val after = effectiveCapBytes().takeIf { it >= 0L } ?: budget
        runCatching { onWarningCut(before, after) }
    }

    /** The budget changed under the cap (its first size, a track change): the cap is worked out again from it. */
    private fun followBudget() {
        val budget = control.uncappedBudgetBytes
        if (warningCutPending && budget > 0L && budgetManaged) {
            warningCutPending = false
            cutForWarning(budget)
            Log.i(TAG, "BUFFER_MEMORY: warning cut now the budget is known capMb=${capOrBudgetMb()} budgetMb=${budget / MB}")
            return
        }
        if (appliedBudgetBytes == Long.MIN_VALUE || budget == appliedBudgetBytes) return
        applyTarget()
        Log.i(TAG, "BUFFER_MEMORY: budget changed to ${budget / MB} MB capMb=${capOrBudgetMb()}")
    }

    /** A reused player starts another film: the way back after warnings counts from nothing again. */
    fun onNewFilm() {
        worker.run {
            warningCuts = 0
            lastStepUpAtMs = Long.MIN_VALUE / 2
        }
    }

    /** Playing or paused, as the player last said. */
    fun onPlayingChanged(isPlaying: Boolean) {
        playing = isPlaying
        if (isPlaying) pausedPiecesDropped = false
        if (isPlaying && pausedCapBytes == 0L) liftEmptyPausedCap()
    }

    /** Play pressed again after [emptyPausedBuffer]: loading starts at once, not at the next check. */
    fun liftEmptyPausedCap() {
        if (detached) return
        worker.run {
            if (pausedCapBytes != 0L) return@run
            pausedCapBytes = -1L
            applyTarget()
            Log.i(TAG, "BUFFER_MEMORY: paused live buffer, loading again capMb=${capOrBudgetMb()}")
        }
    }

    /**
     * Small boxes, a paused live stream whose buffer fell out of the live window: the buffer is let go by [then] (a jump
     * to the live point) and refills only to the few seconds play needs to start, until play. Runs [then] on the worker.
     */
    fun emptyPausedBuffer(then: () -> Unit) {
        if (detached || warningsOnly || !smallBox) return
        worker.run {
            if (detached || playing || !budgetManaged || control.uncappedBudgetBytes <= 0L) return@run
            val heldMb = control.bufferAllocator.totalBytesAllocated / MB
            pausedCapBytes = 0L
            applyTarget()
            Log.i(TAG, "BUFFER_MEMORY: paused live stream past its window, buffer held to a start cushion heldMb=$heldMb")
            runCatching(then)
        }
    }

    /** The warning floor for the stream's bitrate; 50 MB while it is unknown (0). */
    fun setStreamBitrate(bitrateBps: Long) {
        if (detached) return
        val floor = warningFloorBytes(bitrateBps)
        worker.run {
            if (floor == warningFloorBytes) return@run
            warningFloorBytes = floor
            if (warningCapBytes < 0L) return@run
            val raised = warningCapBytes.coerceAtLeast(minOf(floor, control.uncappedBudgetBytes))
            if (raised != warningCapBytes) {
                warningCapBytes = raised
                applyTarget()
            }
        }
    }

    /** After the cool-down the warning cap lifts a quarter of the budget per check while the box has room for it. */
    private fun tendWarningCap(now: Long, free: BufferSizing.FreeMemory?): Boolean {
        if (warningCapBytes < 0L || !WarningRegrow.mayStepUp(now, lastWarningAtMs, warningCuts, lastStepUpAtMs)) return false
        val budget = control.uncappedBudgetBytes
        val next = warningStepUp(warningCapBytes, budget)
        val addedMb = ((if (next < 0L) budget else next) - warningCapBytes).coerceAtLeast(0L) / MB
        val roomMb = free?.let { it.availMb - it.thresholdMb - BufferSizing.SYSTEM_MARGIN_MB } ?: return false
        if (roomMb < addedMb) return false
        warningCapBytes = next
        lastStepUpAtMs = now
        applyTarget()
        Log.i(TAG, "BUFFER_MEMORY: warning cap eased capMb=${capOrBudgetMb()} availMb=${free.availMb}")
        return true
    }

    fun setFloorBytes(bytes: Long) {
        if (detached) return
        val floor = bytes.coerceAtLeast(0L)
        worker.run {
            if (floor == floorBytes) return@run
            floorBytes = floor
            if (warningCapBytes >= 0L) warningCapBytes = warningCapBytes.coerceAtLeast(minOf(floor, control.uncappedBudgetBytes))
            if (pressureLevel != LEVEL_NONE || lentBytes > 0L || warningCapBytes >= 0L) applyTarget()
        }
    }

    fun setBudgetManaged(enabled: Boolean) {
        if (detached || enabled == budgetManaged) return
        budgetManaged = enabled
        worker.run {
            if (!budgetManaged) warningCutPending = false
            if (!budgetManaged && pausedCapBytes >= 0L) {
                pausedCapBytes = -1L
                applyTarget()
            }
            if (!budgetManaged && warningCapBytes >= 0L) {
                warningCapBytes = -1L
                applyTarget()
            }
            if (!budgetManaged && pressureLevel == LEVEL_LOW) {
                pressureLevel = LEVEL_NONE
                applyTarget()
                Log.i(TAG, "BUFFER_MEMORY: pressure lifted level=0 capMb=${capOrBudgetMb()} managed=false")
            }
            if (!warningsOnly) tendAddressSpace()
        }
    }

    /** A seek drops the buffer it leaves; what the new position does not refill is given back. */
    fun onSeek() {
        if (detached || warningsOnly) return
        lastSeekAtMs = clock()
        if (seekTrimQueued) return
        seekTrimQueued = true
        worker.runLater(SEEK_SETTLE_MS) { seekTrim() }
    }

    private fun seekTrim() {
        val sinceSeek = clock() - lastSeekAtMs
        if (sinceSeek < SEEK_SETTLE_MS) {
            worker.runLater(SEEK_SETTLE_MS - sinceSeek) { seekTrim() }
            return
        }
        seekTrimQueued = false
        trimIdle("seek")
    }

    /** The budget went down (for example DV7 conversion): the allocator's pool follows and growth stops there. */
    fun onBudgetLowered() {
        if (detached) return
        worker.run {
            if (grownBytes > 0L) {
                grownBytes = 0L
                control.setGrowthBytes(0L)
            }
            ceilingBytes = minOf(ceilingBytes, control.uncappedBudgetBytes)
            applyTarget()
            trimIdle("budget")
        }
    }

    /** Memory the extra downloads of the Automatic speed-up hold; the buffer gives the same amount up. */
    fun setLentBytes(bytes: Long) {
        if (detached) return
        val lent = bytes.coerceAtLeast(0L)
        worker.run {
            if (lent == lentBytes) return@run
            val returned = lent < lentBytes
            lentBytes = lent
            applyTarget()
            if (!returned) trimIdle("lent")
            Log.i(TAG, "BUFFER_MEMORY: lent to downloads mb=${lent / MB} capMb=${capOrBudgetMb()}")
        }
    }

    fun setLendFloorBytes(bytes: Long) {
        if (detached) return
        val floor = bytes.coerceAtLeast(0L)
        worker.run {
            if (floor == lendFloorBytes) return@run
            lendFloorBytes = floor
            if (lentBytes > 0L && !lendingHeld) applyTarget()
        }
    }

    fun setLendingHeld(held: Boolean) {
        if (detached) return
        worker.run {
            if (held == lendingHeld) return@run
            lendingHeld = held
            if (lentBytes <= 0L) return@run
            applyTarget()
            if (!held) trimIdle("lent")
            Log.i(TAG, "BUFFER_MEMORY: lending ${if (held) "held for the start" else "resumed"} mb=${lentBytes / MB} capMb=${capOrBudgetMb()}")
        }
    }

    /** About every 10 s, playing or paused: Android 14 and later no longer sends RUNNING_LOW to visible apps. */
    fun onTick(playing: Boolean = true) {
        if (detached) return
        this.playing = playing
        worker.run { check(playing) }
    }

    internal fun check(playing: Boolean = true) {
        if (detached) return
        followBudget()
        if (warningsOnly && pressureLevel == LEVEL_NONE && warningCapBytes < 0L) {
            if (!smallBox) {
                tendPausedPieces(playing, freeMemory)
                return
            }
            val free = freeMemory()
            tendPausedPieces(playing) { free }
            tendBoxShortStock(free, swapFreeMb(), clock(), playing)
            return
        }
        val free = freeMemory()
        val now = clock()
        if (now - lastCheckLogAtMs >= CHECK_LOG_EVERY_MS) {
            lastCheckLogAtMs = now
            Log.i(TAG, "BUFFER_MEMORY: check availMb=${free?.availMb} thresholdMb=${free?.thresholdMb} " +
                "budgetMb=${control.uncappedBudgetBytes / MB} heldMb=${control.bufferAllocator.totalBytesAllocated / MB} " +
                "level=$pressureLevel playing=$playing")
        }
        tendPausedPieces(playing) { free }
        tendThumbReserve()
        if (!warningsOnly) {
            tendPausedCap(playing, free)
            tendAddressSpace()
        }
        if (!warningsOnly && free != null && free.lowMemory) {
            val swapNow = swapFreeMb()
            val standsIn = handSetShortLongEnough(now, swapNow)
            val level = if (standsIn || (pressureLevel == LEVEL_LOW && now - levelSetAtMs >= ESCALATE_AFTER_MS)) LEVEL_CRITICAL
                else maxOf(pressureLevel, LEVEL_LOW)
            raise(level, "lowMemory availMb=${free.availMb} thresholdMb=${free.thresholdMb}" +
                if (standsIn) " swapFreeMb=$swapNow no warning" else "")
            tellBoxPressure(now, playing, free, swapNow)
            return
        }
        handSetShortSinceMs = NOT_SHORT
        val swap = swapFreeMb()
        if (!warningsOnly && free != null && swapRunsOut(free, swap)) {
            // Swap used up is the last stop before Android closes the app on a small box, so it steps up like lowMemory does.
            // A Fire Stick plays for minutes with swap used up and 70 to 90 MB above its line, so only the last
            // stretch above the line steps up.
            val nearLine = free.availMb - free.thresholdMb < SWAP_ESCALATE_ROOM_MB
            val level = if (nearLine && pressureLevel == LEVEL_LOW && now - levelSetAtMs >= ESCALATE_AFTER_MS) LEVEL_CRITICAL
                else maxOf(pressureLevel, LEVEL_LOW)
            raise(level, "swap availMb=${free.availMb} thresholdMb=${free.thresholdMb} swapFreeMb=$swap")
            tellBoxPressure(now, playing, free, swap)
            return
        }
        if (warningsOnly) {
            tendBoxShortStock(free, swap, now, playing)
        } else {
            boxShortTold = false
            boxShort = false
        }
        val warningEased = tendWarningCap(now, free)
        if (pressureLevel == LEVEL_NONE) {
            if (!warningsOnly && playing && now - lastPressureAtMs >= RESTORE_QUIET_MS &&
                WarningRegrow.coolDownOver(now, lastWarningAtMs, warningCuts) &&
                warningCapBytes < 0L && !warningEased
            ) tendGrowth(free)
            return
        }
        if (now - lastPressureAtMs < RESTORE_QUIET_MS) {
            trimIdle("pressure")
            return
        }
        val next = if (budgetManaged) pressureLevel - 1 else LEVEL_NONE
        val addedMb = (capBytes(next) - capBytes(pressureLevel)) / MB
        val roomMb = free?.let { it.availMb - it.thresholdMb - BufferSizing.SYSTEM_MARGIN_MB } ?: 0L
        if (free == null || (budgetManaged && roomMb < addedMb)) {
            lastPressureAtMs = now
            return
        }
        pressureLevel = next
        lastPressureAtMs = now
        levelSetAtMs = now
        applyTarget()
        tellCritical()
        Log.i(TAG, "BUFFER_MEMORY: pressure eased level=$next capMb=${capOrBudgetMb()} availMb=${free.availMb}")
    }

    /**
     * No pressure for a quiet minute: the budget grows a step towards the ceiling while the box keeps
     * [GROW_RESERVE_MB] beyond its margin, and gives a step back when the room is gone.
     */
    private fun tendGrowth(free: BufferSizing.FreeMemory?) {
        if (free == null || !budgetManaged) return
        val base = control.uncappedBudgetBytes - grownBytes
        val gap = ceilingBytes - base - grownBytes
        val roomMb = free.availMb - free.thresholdMb - BufferSizing.SYSTEM_MARGIN_MB
        if (grownBytes > 0L && roomMb < 0L) {
            grownBytes = (grownBytes - GROW_STEP_MB * MB).coerceAtLeast(0L)
            control.setGrowthBytes(grownBytes)
            applyTarget()
            val freed = trimIdle(null)
            Log.i(TAG, "BUFFER_MEMORY: budget back a step: room gone availMb=${free.availMb} thresholdMb=${free.thresholdMb} " +
                "budgetMb=${control.uncappedBudgetBytes / MB} freedMb=${freed / MB}")
            return
        }
        // Budget that is not filled yet still comes out of the box's free memory once the buffer fills, on a pause for instance.
        val unfilledMb = (control.uncappedBudgetBytes - control.bufferAllocator.totalBytesAllocated).coerceAtLeast(0L) / MB
        if (gap <= 0L || roomMb - GROW_RESERVE_MB - unfilledMb < GROW_STEP_MB) return
        val swap = swapFreeMb()
        if (swap in 0 until GROW_MIN_SWAP_MB && roomMb < GROW_ROOM_BESIDE_SWAP_MB) return
        grownBytes += minOf(GROW_STEP_MB * MB, gap)
        control.setGrowthBytes(grownBytes)
        applyTarget()
        Log.i(TAG, "BUFFER_MEMORY: budget grew to ${control.uncappedBudgetBytes / MB} MB (built ${base / MB}, box ${ceilingBytes / MB}) " +
            "availMb=${free.availMb} thresholdMb=${free.thresholdMb} swapFreeMb=$swap")
    }

    /**
     * A 32-bit process has 3 or 4 GB of address space for everything; the buffer may only take what is left under
     * [BufferSizing.addressSpaceCeiling32BitMb], whatever the box's RAM, plus what it gave back and can fill again.
     * A size set by hand is only trimmed when the process comes within [ADDRESS_SPACE_HARD_SPARE_MB] of the limit.
     */
    internal fun tendAddressSpace() {
        if (detached) return
        val usedMb = addressSpaceUsedMb() ?: return
        val ceilingMb = addressSpaceCeilingMb() - BufferSizing.thumbAddressReserveMb()
        val budget = control.uncappedBudgetBytes.coerceAtLeast(0L)
        val held = control.bufferAllocator.totalBytesAllocated.toLong()
        if (!budgetManaged) {
            val limitMb = addressSpaceLimitMb()
            val cap = (held + (limitMb - ADDRESS_SPACE_HARD_SPARE_MB - usedMb) * MB)
                .coerceIn(minOf(budget, floorBytes), budget)
            val next = if (cap >= budget) -1L else cap
            if (next == roomCapBytes) return
            if (next >= 0L && roomCapBytes >= 0L && kotlin.math.abs(next - roomCapBytes) < ROOM_STEP_BYTES) return
            roomCapBytes = next
            applyTarget()
            val freed = if (next >= 0L && held > next) trimIdle(null) else 0L
            Log.i(TAG, "BUFFER_MEMORY: address space usedMb=$usedMb ceilingMb=$ceilingMb reusableMb=0 " +
                "roomCapMb=${if (next < 0L) "none" else (next / MB).toString()} budgetMb=${budget / MB} freedMb=${freed / MB} " +
                "managed=false limitMb=$limitMb")
            return
        }
        val reusable = addressMemo.reusableBytes(held, usedMb)
        val roomMb = ceilingMb - usedMb
        val hardRoomMb = addressSpaceLimitMb() - ADDRESS_SPACE_HARD_SPARE_MB - usedMb
        val cap = minOf(held + reusable + roomMb * MB, held + hardRoomMb * MB)
            .coerceIn(minOf(budget, floorBytes), budget)
        val next = if (cap >= budget) -1L else cap
        if (next == roomCapBytes) return
        if (next >= 0L && roomCapBytes >= 0L && kotlin.math.abs(next - roomCapBytes) < ROOM_STEP_BYTES) return
        roomCapBytes = next
        applyTarget()
        val freed = if (next >= 0L && held > next) trimIdle(null) else 0L
        Log.i(TAG, "BUFFER_MEMORY: address space usedMb=$usedMb ceilingMb=$ceilingMb reusableMb=${reusable / MB} " +
            "roomCapMb=${if (next < 0L) "none" else (next / MB).toString()} budgetMb=${budget / MB} freedMb=${freed / MB}")
    }

    /**
     * A paused film keeps loading until the budget is full, and the next app started in front (a launcher, a
     * screensaver) needs room the buffer would take. While paused with less than [PAUSED_ROOM_MB] spare, loading
     * stops at what is held; playing again lifts that.
     */
    private fun tendPausedCap(playing: Boolean, free: BufferSizing.FreeMemory?) {
        if (playing) {
            if (pausedCapBytes >= 0L) {
                pausedCapBytes = -1L
                applyTarget()
                Log.i(TAG, "BUFFER_MEMORY: paused cap lifted capMb=${capOrBudgetMb()}")
            }
            return
        }
        if (!budgetManaged) return
        if (pausedCapBytes >= 0L || free == null || control.uncappedBudgetBytes <= 0L) return
        val roomMb = free.availMb - free.thresholdMb - BufferSizing.SYSTEM_MARGIN_MB
        if (roomMb >= PAUSED_ROOM_MB) return
        val budget = control.uncappedBudgetBytes
        val floor = minOf(budget, floorBytes)
        pausedCapBytes = control.bufferAllocator.totalBytesAllocated.toLong().coerceIn(floor, budget.coerceAtLeast(floor))
        applyTarget()
        trimIdle(null)
        Log.i(TAG, "BUFFER_MEMORY: paused with little room, loading stops capMb=${capOrBudgetMb()} " +
            "availMb=${free.availMb} thresholdMb=${free.thresholdMb}")
    }

    /**
     * Small boxes, paused with the same little room that stops loading: the speed-up pieces past the reader's next
     * one go, once a pause. Playing again fetches them anew. Stock buffers too, as this only lets go of memory.
     */
    private fun tendPausedPieces(playing: Boolean, freeNow: () -> BufferSizing.FreeMemory?) {
        if (!smallBox) return
        if (playing) {
            pausedPiecesDropped = false
            return
        }
        if (pausedPiecesDropped) return
        val free = freeNow() ?: return
        if (free.availMb - free.thresholdMb - BufferSizing.SYSTEM_MARGIN_MB >= PAUSED_ROOM_MB) return
        pausedPiecesDropped = true
        runCatching { onPausedPieces() }
        Log.i(TAG, "BUFFER_MEMORY: paused with little room, speed-up pieces let go " +
            "availMb=${free.availMb} thresholdMb=${free.thresholdMb}")
    }

    /** A hand-set size on Android 14 and later: lowMemory with swap used up for [ESCALATE_AFTER_MS] counts as critical. */
    private fun handSetShortLongEnough(now: Long, swapFreeMb: Long): Boolean {
        if (budgetManaged || !noForegroundWarnings || swapFreeMb !in 0 until WARNING_SWAP_MB) {
            handSetShortSinceMs = NOT_SHORT
            return false
        }
        if (handSetShortSinceMs == NOT_SHORT) handSetShortSinceMs = now
        return now - handSetShortSinceMs >= ESCALATE_AFTER_MS
    }

    /** Once when the box runs short, then again only every few minutes while it stays short, so scrubbing keeps its thumbnails. */
    private fun tellBoxPressure(now: Long, playing: Boolean, free: BufferSizing.FreeMemory, swapFreeMb: Long) {
        if (!smallBox) return
        boxShort = true
        if (boxShortTold && now - lastBoxPressureAtMs < BOX_PRESSURE_REPEAT_MS) return
        boxShortTold = true
        lastBoxPressureAtMs = now
        val trimmed = runCatching { onBoxPressure(playing) }.getOrDefault(false)
        Log.i(TAG, "BUFFER_MEMORY: box short of memory availMb=${free.availMb} thresholdMb=${free.thresholdMb} " +
            "swapFreeMb=$swapFreeMb level=$pressureLevel playing=$playing stock=$warningsOnly thumbnailsTrimmed=$trimmed")
    }

    /**
     * Stock buffers on a small box: the box's own numbers are read for the other holders and the paused film only.
     * The buffer itself is left to Android's warnings, as before.
     */
    private fun tendBoxShortStock(free: BufferSizing.FreeMemory?, swapFreeMb: Long, now: Long, playing: Boolean) {
        if (smallBox && free != null && (free.lowMemory || swapRunsOut(free, swapFreeMb))) {
            tellBoxPressure(now, playing, free, swapFreeMb)
            return
        }
        boxShortTold = false
        boxShort = false
    }

    private fun raise(level: Int, reason: String) {
        if (detached) return
        lastPressureAtMs = clock()
        if (grownBytes > 0L) {
            grownBytes = 0L
            control.setGrowthBytes(0L)
            Log.i(TAG, "BUFFER_MEMORY: growth given back reason=$reason budgetMb=${control.uncappedBudgetBytes / MB}")
        }
        val changed = level > pressureLevel && (budgetManaged || level == LEVEL_CRITICAL)
        if (changed) {
            pressureLevel = level
            levelSetAtMs = lastPressureAtMs
            applyTarget()
            tellCritical()
        }
        val freed = trimIdle(null)
        if (changed || freed > 0) {
            Log.i(TAG, "BUFFER_MEMORY: pressure level=$pressureLevel reason=$reason capMb=${capOrBudgetMb()} " +
                "uncappedMb=${control.uncappedBudgetBytes / MB} freedMb=${freed / MB} managed=$budgetManaged")
        }
    }

    internal fun capBytes(level: Int): Long {
        val budget = control.uncappedBudgetBytes
        if (budget <= 0L) return -1L
        val share = when (level) {
            LEVEL_LOW -> LOW_SHARE_PERCENT
            LEVEL_CRITICAL -> CRITICAL_SHARE_PERCENT
            else -> return budget
        }
        val floor = minOf(budget, floorBytes)
        val back = control.backBufferBytes.coerceIn(0L, budget.coerceAtLeast(0L))
        return (back + (budget - back) * share / 100).coerceAtLeast(floor)
    }

    private fun capOrBudgetMb(): Long =
        effectiveCapBytes().takeIf { it >= 0L }?.let { it / MB } ?: (control.uncappedBudgetBytes / MB)

    /** The pressure cap, lowered further by the paused cap and what the extra downloads hold; -1 when none applies. */
    internal fun effectiveCapBytes(): Long {
        val budget = control.uncappedBudgetBytes
        // No size yet (stock buffers before the first track selection): nothing to cap.
        if (budget <= 0L) return -1L
        val pressureCap = if (pressureLevel == LEVEL_NONE) -1L else capBytes(pressureLevel)
        val level = when {
            warningCapBytes < 0L -> pressureCap
            pressureCap < 0L -> warningCapBytes
            else -> minOf(pressureCap, warningCapBytes)
        }
        val paused = when {
            pausedCapBytes < 0L -> level
            level < 0L -> pausedCapBytes
            else -> minOf(level, pausedCapBytes)
        }
        val roomed = when {
            roomCapBytes < 0L -> paused
            paused < 0L -> roomCapBytes
            else -> minOf(paused, roomCapBytes)
        }
        val pressure = thumbReservedCap(budget, roomed, appliedThumbReserveMb * MB, floorBytes)
        if (lentBytes <= 0L || lendingHeld) return pressure
        val floor = minOf(budget, maxOf(floorBytes, lendFloorBytes))
        val lent = (budget - lentBytes).coerceAtLeast(floor)
        return if (pressure < 0L) lent else minOf(pressure, lent)
    }

    /** The cap with a thumbnail copy's reserve taken off the cap already in effect, never below the floor. */
    internal fun thumbReservedCap(budget: Long, cap: Long, reserve: Long, floor: Long): Long {
        if (reserve <= 0L) return cap
        val base = if (cap < 0L) budget else minOf(cap, budget)
        return (base - reserve).coerceAtLeast(minOf(budget, floor))
    }

    /** The thumbnail reserve in effect ([BufferSizing.thumbMemoryReserveMb]), applied when it changes. */
    @Volatile private var appliedThumbReserveMb = 0L

    private fun tendThumbReserve() {
        val reserve = BufferSizing.thumbMemoryReserveMb()
        if (reserve == appliedThumbReserveMb) return
        appliedThumbReserveMb = reserve
        applyTarget()
        BufferSizing.thumbMemoryReserveApplied = reserve > 0L
        val freed = if (reserve > 0L) trimIdle(null) else 0L
        Log.i(TAG, "BUFFER_MEMORY: thumbnail copy reserve ${if (reserve > 0L) "on ${reserve}MB" else "off"} " +
            "capMb=${capOrBudgetMb()} freedMb=${freed / MB}")
    }

    private fun applyTarget() {
        appliedBudgetBytes = control.uncappedBudgetBytes
        control.setPressureCapBytes(effectiveCapBytes())
        control.setAddressSpaceCapBytes(roomCapBytes)
        // A closing player's pool is freed by its background trim, not under the lock its release waits on.
        // Checked under the allocator's own lock, the one AllocatorStopTrim.holdForRelease takes.
        val allocator = control.bufferAllocator
        synchronized(allocator) {
            if (control.stopTrim.deferred) return
            allocator.setTargetBufferSize(control.allocatorTargetBytes())
        }
    }

    /** Frees idle allocations beyond [KEEP_IDLE_BYTES], a step at a time so the loader never waits long. */
    internal fun trimIdle(reason: String?): Long {
        if (detached || control.stopTrim.deferred) return 0L
        val allocator = control.bufferAllocator
        var freed = 0L
        for (step in 0 until MAX_TRIM_STEPS) {
            val dropped = synchronized(allocator) {
                if (control.stopTrim.deferred) return@synchronized 0
                val idle = allocator.availableBytes
                if (idle <= KEEP_IDLE_BYTES) return@synchronized 0
                val drop = minOf(idle - KEEP_IDLE_BYTES, TRIM_STEP_BYTES)
                val before = allocator.memoryFootprint
                allocator.setTargetBufferSize(allocator.totalBytesAllocated + idle - drop)
                allocator.trim()
                allocator.setTargetBufferSize(control.allocatorTargetBytes())
                before - allocator.memoryFootprint
            }
            if (dropped <= 0) break
            freed += dropped
        }
        if (reason != null && freed > 0) {
            Log.i(TAG, "BUFFER_MEMORY: gave back idle buffer reason=$reason freedMb=${freed / MB} " +
                "heldMb=${allocator.totalBytesAllocated / MB}")
        }
        return freed
    }

    private object SharedWorker : Worker {
        private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "buffer-memory").apply { isDaemon = true }
        }

        override fun run(task: () -> Unit) {
            executor.execute { runCatching(task) }
        }

        override fun runLater(delayMs: Long, task: () -> Unit) {
            executor.schedule({ runCatching(task) }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    companion object {
        /** Only a Target buffer size set by hand counts as unmanaged. */
        fun budgetManaged(customBuffers: Boolean, budgetManaged: Boolean): Boolean = !customBuffers || budgetManaged

        /** [LEND_FLOOR_SECONDS] of film at [bitrateBps] plus one piece; 0 while the bitrate is not known. */
        fun lendFloorBytes(bitrateBps: Long, pieceBytes: Long): Long =
            if (bitrateBps <= 0L) 0L else bitrateBps / 8L * LEND_FLOOR_SECONDS + pieceBytes.coerceAtLeast(0L)

        /** A heavy film's start waits for six seconds of buffer; the lending leaves two more. */
        const val LEND_FLOOR_SECONDS = 8L

        /**
         * Android's memory warning counts once the box's own numbers agree: past its low-memory line, within the
         * system margin of it, or nearly out of swap with memory close to the line too. Many boxes keep swap full
         * with hundreds of MB free, so swap alone does not count. A size the viewer set keeps only the margin.
         * Fire OS sends RUNNING_LOW and RUNNING_CRITICAL to every app with hundreds of MB free and closes idle apps
         * itself; the extra downloads already judge them this way.
         */
        fun warningStands(free: BufferSizing.FreeMemory, swapFreeMb: Long, budgetManaged: Boolean = true): Boolean {
            val roomMb = free.availMb - free.thresholdMb
            if (free.lowMemory || roomMb < BufferSizing.SYSTEM_MARGIN_MB) return true
            val swapRoomMb = BufferSizing.SYSTEM_MARGIN_MB + if (budgetManaged) GROW_RESERVE_MB else 0L
            return swapFreeMb in 0 until WARNING_SWAP_MB && roomMb < swapRoomMb
        }

        /**
         * Fire OS sends RUNNING_CRITICAL while a 4K film plays with 70 to 90 MB above the line, and the box plays on
         * with the film's downloads in full. Critical (two downloads) waits for the same last stretch the swap rule does.
         */
        fun fireCriticalHasRoom(free: BufferSizing.FreeMemory): Boolean =
            !free.lowMemory && free.availMb - free.thresholdMb >= SWAP_ESCALATE_ROOM_MB

        /** onLowMemory (level 80) on a 1 GB box: Android is about to close the app, whatever the free memory reads. */
        fun oneGbLastWarning(level: Int, oneGbBox: Boolean): Boolean =
            oneGbBox && level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE

        /** Background and above: Android has put the app on the list it closes first. UI hidden alone does not count. */
        fun countsAsWarning(level: Int): Boolean = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND

        /** A quarter off the current cap (the budget when none), never below the floor or above the budget. */
        fun warningStepDown(currentCapBytes: Long, budgetBytes: Long, floorBytes: Long): Long {
            val budget = budgetBytes.coerceAtLeast(0L)
            val base = if (currentCapBytes < 0L) budget else minOf(currentCapBytes, budget)
            return (base - base / 4).coerceAtLeast(minOf(budget, floorBytes.coerceAtLeast(0L)))
        }

        /** A quarter of the budget back; -1 once the whole budget is back. */
        fun warningStepUp(currentCapBytes: Long, budgetBytes: Long): Long {
            if (currentCapBytes < 0L) return -1L
            val next = currentCapBytes + budgetBytes.coerceAtLeast(0L) / 4
            return if (next >= budgetBytes) -1L else next
        }

        fun warningCoolDownOver(nowMs: Long, lastWarningAtMs: Long): Boolean =
            nowMs - lastWarningAtMs >= WARNING_COOL_DOWN_MS

        /**
         * Warnings that cut while a film plays in front: background and above, and RUNNING_CRITICAL, which is what a
         * foreground app gets. RUNNING_LOW stays with the box's numbers, and so does RUNNING_CRITICAL on Fire OS.
         */
        fun cutsOnWarning(level: Int, fireOs: Boolean): Boolean =
            countsAsWarning(level) ||
                (!fireOs && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL &&
                    level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)

        /**
         * Boxes from 1.8 to 2.3 GB, a film playing in front: Android's last warning lets go of the speed-up pieces
         * past the next one whatever the free memory reads, as Android closes the app next. Fire OS sends it loosely.
         */
        fun lastWarningDropsPieces(level: Int, twoGbBox: Boolean, fireOs: Boolean, playing: Boolean, inFront: Boolean) =
            twoGbBox && !fireOs && playing && inFront && level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE

        /** Android often sends 40, 60 and 80 within seconds of each other; a warning within 5 s of the last one counts as the same cut. */
        fun warningInBurst(nowMs: Long, lastWarningAtMs: Long): Boolean = nowMs - lastWarningAtMs < WARNING_BURST_MS

        /** [WARNING_FLOOR_SECONDS] of film at [bitrateBps], at least [MIN_WARNING_FLOOR_BYTES]. */
        fun warningFloorBytes(bitrateBps: Long): Long =
            maxOf(MIN_WARNING_FLOOR_BYTES, bitrateBps.coerceAtLeast(0L) / 8L * WARNING_FLOOR_SECONDS)

        const val WARNING_BURST_MS = 5_000L
        const val WARNING_FLOOR_SECONDS = 20L
        const val MIN_WARNING_FLOOR_BYTES = BufferSizing.MIN_SIZED_BUFFER_MB * 1024L * 1024L

        /** No growth and no lift of the warning cap this long after a background-level warning. */
        const val WARNING_COOL_DOWN_MS = 10 * 60_000L

        /** The same line as the extra downloads' swap rule. */
        const val WARNING_SWAP_MB = 50L

        /**
         * Swap nearly gone with little room above the low-memory line: the box's memory killer is about to act even
         * though Android has not called it low memory, and some boxes never send a warning. Read every tick.
         */
        fun swapRunsOut(free: BufferSizing.FreeMemory, swapFreeMb: Long): Boolean =
            swapFreeMb in 0 until WARNING_SWAP_MB &&
                free.availMb - free.thresholdMb < BufferSizing.SYSTEM_MARGIN_MB + GROW_RESERVE_MB

        private const val TAG = "BufferMemory"
        private const val MB = 1024L * 1024L
        const val LEVEL_NONE = 0
        const val LEVEL_LOW = 1
        const val LEVEL_CRITICAL = 2
        const val LOW_SHARE_PERCENT = 60L
        const val CRITICAL_SHARE_PERCENT = 35L
        const val SEEK_SETTLE_MS = 2_000L
        /** After a quiet minute pressure eases one level if the box has room, or straight off for a hand-set size. */
        const val RESTORE_QUIET_MS = 60_000L
        // One status line a minute, so the check can be seen in a log while the film is paused.
        const val CHECK_LOG_EVERY_MS = 60_000L
        /** Still short of memory this long after the first cut: cut further. */
        const val ESCALATE_AFTER_MS = 30_000L
        private const val NOT_SHORT = Long.MIN_VALUE
        const val BOX_PRESSURE_REPEAT_MS = 300_000L
        /** With swap gone, the cut steps up only this close to the low-memory line. */
        const val SWAP_ESCALATE_ROOM_MB = 60L
        /** One growth step per check (about every 10 s while playing). */
        const val GROW_STEP_MB = 32L
        /** Room the box keeps above its margin after a step, so a software thumbnail decode (25-35 MB) still fits. */
        const val GROW_RESERVE_MB = 64L
        /** No growth beside a nearly full swap unless RAM is plentiful: the box's memory killer watches swap too. */
        const val GROW_MIN_SWAP_MB = 96L
        const val GROW_ROOM_BESIDE_SWAP_MB = 300L
        /** Spare room a paused film leaves for the next app in front; a launcher with artwork takes about this much. */
        const val PAUSED_ROOM_MB = 300L
        /** Smaller changes of the address-space cap are left alone. */
        const val ROOM_STEP_BYTES = 16L * 1024 * 1024
        const val KEEP_IDLE_BYTES = 2 * 1024 * 1024
        /** 256 allocations of 64 KB per step. */
        const val TRIM_STEP_BYTES = 16 * 1024 * 1024
        private const val MAX_TRIM_STEPS = 256
        /**
         * Thread stacks and decoders always keep this much under the real limit, whatever the buffer gave back. A
         * hand-set size is trimmed only once the process comes this close to the limit.
         */
        internal const val ADDRESS_SPACE_HARD_SPARE_MB = 300L
    }
}

/**
 * Buffer memory given back to the allocator may keep its address range, so the address space does not shrink after a
 * seek. Remembers, for one player, the most the buffer held and the address space used then: what the buffer gave back
 * since is room it can fill again without the address space growing. Whatever the address space dropped by since the
 * peak was really returned, so it is never counted, and growth elsewhere after the peak cannot pass as kept room.
 */
class AddressSpaceMemo {
    private var peakHeldBytes = 0L
    private var usedAtPeakMb = 0L
    private var lowestUsedSincePeakMb = 0L

    @Synchronized
    fun reusableBytes(heldBytes: Long, usedMb: Long): Long {
        if (heldBytes >= peakHeldBytes) {
            peakHeldBytes = heldBytes
            usedAtPeakMb = usedMb
            lowestUsedSincePeakMb = usedMb
            return 0L
        }
        lowestUsedSincePeakMb = minOf(lowestUsedSincePeakMb, usedMb)
        val otherAtPeakMb = usedAtPeakMb - peakHeldBytes / MB
        val keptMb = usedMb - otherAtPeakMb - heldBytes / MB
        val returnedMb = usedAtPeakMb - lowestUsedSincePeakMb
        val stillKeptMb = (peakHeldBytes - heldBytes) / MB - returnedMb
        return (minOf(keptMb, stillKeptMb) * MB).coerceIn(0L, peakHeldBytes - heldBytes)
    }

    companion object {
        private const val MB = 1024L * 1024L

        /**
         * One memo for the process: the address range a closed player's buffer gave back stays with the allocator, and
         * the next player can fill it again.
         */
        val forProcess = AddressSpaceMemo()
    }
}
