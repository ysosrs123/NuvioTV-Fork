package com.nuvio.tv.core.player

import android.os.Build

/** Native playback memory needs Android 8. */
internal object NativeMemorySupport {
    @Volatile
    var sdkInt: Int = Build.VERSION.SDK_INT

    val available: Boolean get() = sdkInt >= Build.VERSION_CODES.O
}
