package com.nuvio.tv.ui.screens.search

import java.util.Locale

/** How far one voice search got, for one log line. Never the words. */
internal class VoiceTry {
    private var startedAtMs = 0L
    private var ready = false
    private var speech = false
    private var peakRmsDb = Float.NaN
    private var partials = 0

    fun start(nowMs: Long) {
        startedAtMs = nowMs
        ready = false
        speech = false
        peakRmsDb = Float.NaN
        partials = 0
    }

    fun ready() {
        ready = true
    }

    fun speech() {
        speech = true
    }

    fun rms(db: Float) {
        if (peakRmsDb.isNaN() || db > peakRmsDb) peakRmsDb = db
    }

    fun partial() {
        partials++
    }

    fun line(outcome: String, nowMs: Long): String {
        val after = if (startedAtMs > 0L) "${nowMs - startedAtMs} ms" else "unknown time"
        val peak = if (peakRmsDb.isNaN()) "none" else String.format(Locale.ROOT, "%.1f dB", peakRmsDb)
        return "Voice try: $outcome after $after, ready ${yesNo(ready)}, speech heard ${yesNo(speech)}, " +
            "peak level $peak, partial results $partials"
    }

    private fun yesNo(value: Boolean) = if (value) "yes" else "no"
}
