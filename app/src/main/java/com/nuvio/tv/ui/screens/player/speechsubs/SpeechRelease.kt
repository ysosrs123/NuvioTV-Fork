package com.nuvio.tv.ui.screens.player.speechsubs

/**
 * Whether this build has subtitles from speech at all. While it does not, there are no settings rows, no search
 * results, no subtitle panel row and no credit, and the model is never downloaded or loaded.
 */
internal object SpeechRelease {
    const val RELEASED = false

    /** Box testing only: `adb shell setprop debug.arc.speechsubs 1`, then start the app again. */
    const val PROPERTY = "debug.arc.speechsubs"

    val available: Boolean by lazy { availableWith(RELEASED, readProperty()) }

    fun availableWith(released: Boolean, property: String?): Boolean = released || property?.trim() == "1"

    private fun readProperty(): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, PROPERTY) as? String
    }.getOrNull()
}
