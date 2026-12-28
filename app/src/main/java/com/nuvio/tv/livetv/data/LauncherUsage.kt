package com.nuvio.tv.livetv.data

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.launcher.flag
import java.util.Calendar
import kotlinx.coroutines.delay

private const val SAMPLE_MS = 5 * 60_000L
private const val HOUR_MS = 60 * 60_000L

/** At most 168 local-time buckets. Age each bucket after four full hours of observations. */
internal data class UsageHour(val samples: Int = 0, val busy: Int = 0) {
    fun record(active: Boolean): UsageHour {
        val divisor = if (samples >= 48) 2 else 1
        return UsageHour(samples / divisor + 1, busy / divisor + if (active) 1 else 0)
    }

    val usuallyBusy get() = samples >= 3 && busy * 2 >= samples
    val usuallyQuiet get() = samples >= 3 && busy * 4 <= samples
}

internal fun usageHourKey(time: Calendar): Int =
    (time.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY) * 24 + time.get(Calendar.HOUR_OF_DAY)

internal fun preferEarlierGuide(
    now: Long,
    due: Long,
    interval: Long,
    usage: (Long) -> UsageHour
): Boolean = due - now in 1..minOf(interval / 6, 2 * HOUR_MS) &&
    usage(now).usuallyQuiet && usage(due).usuallyBusy

/** Sample only while the TV activity is resumed. An autoplay trailer isn't evidence of user input. */
internal object LauncherUsage {
    @Volatile private var resumed = false
    @Volatile private var lastInput = 0L

    fun onInput() {
        lastInput = System.nanoTime()
    }

    private fun active() = System.nanoTime() - lastInput < SAMPLE_MS * 1_000_000L ||
        PlayerSessionTracker.hasBulkPlayback

    private fun history(context: Context) =
        context.getSharedPreferences("launcher_usage_hours", Context.MODE_PRIVATE)

    private fun key(at: Long) = usageHourKey(Calendar.getInstance().apply { timeInMillis = at })

    private fun SharedPreferences.hour(slot: Int) =
        UsageHour(getInt("samples.$slot", 0), getInt("busy.$slot", 0))

    suspend fun observe(context: Context) {
        // A return from another app should get the same quiet time as a remote press.
        onInput()
        resumed = true
        try {
            while (true) {
                val now = System.currentTimeMillis()
                if (context.flag("home")) record(history(context), now)
                delay(SAMPLE_MS - now % SAMPLE_MS)
            }
        } finally {
            resumed = false
        }
    }

    private fun record(prefs: SharedPreferences, now: Long) {
        val period = now / SAMPLE_MS
        if (prefs.getLong("period", -1) == period) return
        val slot = key(now)
        val next = prefs.hour(slot).record(active())
        prefs.edit().putLong("period", period)
            .putInt("samples.$slot", next.samples).putInt("busy.$slot", next.busy).apply()
    }

    fun earlyGuide(context: Context, now: Long, due: Long, interval: Long): Boolean {
        if (!resumed || active() || PlayerSessionTracker.hasOpenTrailer ||
            BackgroundWork.heavyJobs.value > 0 || !context.flag("home")) return false
        return preferEarlierGuide(now, due, interval) { history(context).hour(key(it)) }
    }

    fun busyPeriod(context: Context, now: Long): Boolean =
        resumed && context.flag("home") && (active() || history(context).hour(key(now)).usuallyBusy)
}
