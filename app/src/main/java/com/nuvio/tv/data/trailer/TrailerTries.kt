package com.nuvio.tv.data.trailer

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** The last trailer look-ups that found nothing on YouTube, and what stood in, for problem reports. No titles. */
internal object TrailerTries {
    private const val KEPT = 8

    private class Entry(val text: String, var wallMs: Long, var times: Int = 1)

    private val tries = ArrayDeque<Entry>(KEPT)

    fun note(text: String, wallMs: Long = System.currentTimeMillis()) {
        synchronized(tries) {
            val last = tries.peekLast()
            if (last?.text == text) {
                last.times++
                last.wallMs = wallMs
                return
            }
            if (tries.size == KEPT) tries.removeFirst()
            tries.addLast(Entry(text, wallMs))
        }
    }

    fun line(): String? {
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        return synchronized(tries) {
            tries.takeIf { it.isNotEmpty() }?.joinToString("; ") {
                "${clock.format(Date(it.wallMs))} ${it.text}" + if (it.times > 1) " x${it.times}" else ""
            }
        }
    }

    fun missed(lookup: TrailerLookupResult): String = "no trailer, " + when {
        lookup.signInDemanded -> "YouTube asks for a sign-in"
        lookup.youTubeBlocked -> "YouTube is not asked for now"
        lookup.refused -> "YouTube refused the videos"
        lookup.definiteMiss -> "none listed"
        else -> "look-up failed"
    }

    internal fun clear() = synchronized(tries) { tries.clear() }
}
