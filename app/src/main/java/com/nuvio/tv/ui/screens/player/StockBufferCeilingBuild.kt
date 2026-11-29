package com.nuvio.tv.ui.screens.player

import android.content.Context
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.StockBufferCeiling

/**
 * The ceiling for a stock buffer built now; see [StockBufferCeiling]. [heldBufferMb] (the last film's buffer still
 * being given back) counts only at the first read; later reads see it freed.
 */
internal fun stockBufferCeiling(
    context: Context,
    heldBufferMb: Int,
    fourKInAppMemory: Boolean,
    floorMb: Int,
): StockBufferCeiling {
    val app = context.applicationContext
    val ram = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(app)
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
