package com.nuvio.tv.ui.screens.player

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.data.local.formatNightScheduleTime

/** Formats a minute of the day in the TV's 12 or 24 hour clock and the locale's own digits and AM/PM placement. */
@Composable
internal fun rememberNightScheduleTimeFormatter(): (Int) -> String {
    val context = LocalContext.current
    val is24Hour = remember(context) { DateFormat.is24HourFormat(context) }
    val locale = context.resources.configuration.locales[0]
    val pattern = remember(is24Hour, locale) {
        DateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hm")
    }
    return remember(pattern, locale) { { minute -> formatNightScheduleTime(minute, pattern, locale) } }
}
