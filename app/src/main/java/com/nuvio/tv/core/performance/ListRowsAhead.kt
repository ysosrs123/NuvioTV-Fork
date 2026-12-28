package com.nuvio.tv.core.performance

import android.util.Log
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi

/**
 * Lists prepare the next row ahead in slices. A row that has just left can still count as present while its place
 * holds an unfinished one; focus moving straight back to it then closes the app ("Key ... was used multiple times").
 * Preparing a row in one go leaves no such gap.
 */
object ListRowsAhead {
    const val PROPERTY = "debug.arc.listrows"

    /** `adb shell setprop debug.arc.listrows whole`, then start the app again. Anything else keeps the library's way. */
    fun applySwitch() = apply(read())

    @OptIn(ExperimentalFoundationApi::class)
    internal fun apply(value: String?) {
        if (value?.trim()?.lowercase() != "whole") return
        ComposeFoundationFlags.isPausableCompositionInPrefetchEnabled = false
        Log.i("ListRowsAhead", "rows ahead: whole")
    }

    private fun read(): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, PROPERTY) as? String
    }.getOrNull()
}
