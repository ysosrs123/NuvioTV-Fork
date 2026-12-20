package com.nuvio.tv.ui.screens.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.nuvio.tv.core.image.PictureMemoryRelease
import com.nuvio.tv.core.player.BufferBudgetControl
import com.nuvio.tv.core.player.BufferMemoryKeeper
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.DrawingMemory
import com.nuvio.tv.core.player.MemoryPressure
import com.nuvio.tv.core.player.PlaybackMemoryFacts

/** One keeper per load control; null (no player) detaches it. Stock buffers get one that acts on warnings only. */
@OptIn(UnstableApi::class)
internal fun PlayerRuntimeController.attachBufferMemoryKeeper(
    control: BufferBudgetControl?,
    budgetManaged: Boolean = true,
    /** The box's own budget in MB when the built one was sized down to the memory free at the start. */
    ceilingMb: Int = 0,
    /** The least a memory cut leaves; [BufferSizing.sizedFloorMb]. */
    floorMb: Int = BufferSizing.MIN_SIZED_BUFFER_MB,
    oneGbBox: Boolean = false,
    warningsOnly: Boolean = false,
) {
    val appContext = context.applicationContext
    pausedMemoryPlan.reset()
    val ramBytes = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(appContext)
    val capsPieces = BufferSizing.capsSpeedupPieces(ramBytes)
    ParallelRangeDataSource.pieceCapBytes = control?.takeIf { capsPieces }?.let { c -> { pieceCapBufferBytes(c, stock = warningsOnly) } }
    val current = bufferMemoryKeeper
    if (current != null && current.control === control && current.warningsOnly == warningsOnly) {
        current.setBudgetManaged(budgetManaged)
        current.setFloorBytes(floorMb.toLong() * 1024L * 1024L)
        current.onNewFilm()
        PlaybackMemoryFacts.onKeeper(current)
        return
    }
    current?.detach()
    bufferMemoryKeeper = control?.let { budgetControl ->
        MemoryPressure.register(appContext)
        BufferMemoryKeeper(
            budgetControl,
            { BufferSizing.read(appContext) },
            budgetManaged = budgetManaged,
            ceilingBytes = ceilingMb.toLong() * 1024L * 1024L,
            swapFreeMb = {
                com.nuvio.tv.core.player.thumbnail.MemoryGovernor.readMeminfo()
                    ?.takeIf { it.swapTotalMb > 0L }?.swapFreeMb ?: -1L
            },
            addressSpaceUsedMb = BufferSizing::addressSpaceUsedMbOn32Bit,
            addressMemo = com.nuvio.tv.core.player.AddressSpaceMemo.forProcess,
            floorBytes = floorMb.toLong() * 1024L * 1024L,
            oneGbBox = oneGbBox,
            onLastWarning = {
                PictureMemoryRelease.releaseOnLastWarning(appContext)
                DrawingMemory.releaseForFilm(
                    appContext, NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(appContext), "lowMemory"
                )
            },
            onCritical = { ParallelRangeDataSource.onMemoryCritical(it) },
            onMemoryWarning = {
                PictureMemoryRelease.releaseOnWarning(appContext)
                if (capsPieces) ParallelRangeDataSource.freeIdlePieces()
            },
            onWarningCut = { before, after -> com.nuvio.tv.data.repository.ArcHeartbeat.noteWarningCut(before, after) },
            onModerateWarning = if (capsPieces) { { ParallelRangeDataSource.freeIdlePieces() } } else null,
            fireOs = android.os.Build.MANUFACTURER.orEmpty().trim().equals("Amazon", ignoreCase = true),
            warningsOnly = warningsOnly,
            smallBox = ramBytes > 0L && BufferSizing.isSmallBox(ramBytes),
            pausedCutNeedsProof = ramBytes >= BufferSizing.PAUSED_CUT_PROOF_FROM_BYTES,
            onLastWarningPieces = { ParallelRangeDataSource.freePiecesPastNext() },
            onPausedPieces = { ParallelRangeDataSource.freePausedPieces() },
            // A paused film learns of the pressure from the keeper's boxShort on the next progress tick.
            onBoxPressure = { _ -> com.nuvio.tv.core.player.thumbnail.MemoryGovernor.trimForBoxPressure() },
            noForegroundWarnings = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
        ).also { it.attach() }
    }
    PlaybackMemoryFacts.onKeeper(bufferMemoryKeeper)
}

/**
 * What the speed-up pieces may hold on a box under 1.5 GB. Stock buffers stop at their time limit long before
 * Media3's byte target (about 138 MB for a film), so there the buffer's real holding counts, the smaller of the two.
 */
@OptIn(UnstableApi::class)
internal fun pieceCapBufferBytes(control: BufferBudgetControl, stock: Boolean): Long {
    val target = control.uncappedBudgetBytes
    if (!stock) return target
    val held = control.bufferAllocator.totalBytesAllocated.toLong()
    return when {
        target <= 0L -> held
        held <= 0L -> target
        else -> minOf(target, held)
    }
}
