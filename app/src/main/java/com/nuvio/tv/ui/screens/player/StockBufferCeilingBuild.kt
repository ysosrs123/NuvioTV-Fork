package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.StockBufferCeiling
import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent

/**
 * The ceiling for a stock buffer built now; see [StockBufferCeiling]. [heldBufferMb] (the last film's buffer still
 * being given back) counts only at the first read; later reads see it freed. [engineMb] is asked only on a box that
 * sizes the film's start.
 */
internal fun stockBufferCeiling(
    context: Context,
    heldBufferMb: Int,
    fourKInAppMemory: Boolean,
    floorMb: Int,
    bitrateBps: Long,
    engineMb: () -> Int,
): StockBufferCeiling {
    val app = context.applicationContext
    val ram = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(app)
    if (StockBufferCeiling.sizesStart(ram)) {
        val free = BufferSizing.readForSizing(app)
        val engine = engineMb()
        val size = StockBufferCeiling.startSize(ram, free, engine, heldBufferMb, fourKInAppMemory, bitrateBps)
        val line = startSizeLine(size, free, engine, heldBufferMb)
        Log.i(PlayerRuntimeController.TAG, "BUFFER_GATE: $line")
        PlaybackRecorder.event(RecorderEvent.MARK, line)
        return StockBufferCeiling(startCapBytes = size.capBytes)
    }
    if (ram !in 1 until BufferSizing.PIECE_CAP_RAM_BYTES) return StockBufferCeiling()
    var first = true
    return StockBufferCeiling(
        boxCap = { footprint ->
            val previous = if (first) heldBufferMb else 0
            first = false
            StockBufferCeiling.boxCapBytes(
                ram, BufferSizing.read(app), (footprint / (1024L * 1024L)).toInt() + previous, fourKInAppMemory, floorMb,
            )
        },
    )
}

internal fun startSizeLine(
    size: StockBufferCeiling.Companion.StartSize,
    free: BufferSizing.FreeMemory?,
    engineMb: Int,
    heldBufferMb: Int,
): String = "buffer_start fromMb=${size.stockMb} toMb=${size.sizedMb} why=${size.why} " +
    "availMb=${free?.availMb ?: -1} lineMb=${free?.thresholdMb ?: -1} swapFreeMb=${free?.swapFreeMb ?: -1} " +
    "engineMb=$engineMb heldMb=$heldBufferMb"
