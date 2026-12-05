package com.nuvio.tv.ui.components

import kotlin.math.round

/** The number on the size badge and whether it is in GB: units of 1024, or of 1000 when the source writes sizes that way. */
internal fun fileSizeBadgeNumber(bytes: Long, decimal: Boolean = false): Pair<String, Boolean> {
    val unit = if (decimal) 1000.0 else 1024.0
    val gb = bytes.toDouble() / (unit * unit * unit)
    return if (gb >= 1.0) {
        (round(gb * 10.0) / 10.0).toString() to true
    } else {
        round(bytes.toDouble() / (unit * unit)).toInt().toString() to false
    }
}
