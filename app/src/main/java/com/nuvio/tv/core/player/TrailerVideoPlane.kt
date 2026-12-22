package com.nuvio.tv.core.player

import java.util.Locale

/**
 * Where Home and details trailers are drawn. TEXTURE copies every frame into the interface; SURFACE gives the
 * trailer its own hardware video plane under the interface, the way the main player does.
 */
enum class TrailerVideoPlane(val logName: String) {
    TEXTURE("texture"),
    SURFACE("surface");

    /** A video plane is shown fully or not at all: a fading layer would hide it instead of fading it. */
    fun shownAlpha(alpha: Float): Float = if (this == SURFACE) (if (alpha > 0f) 1f else 0f) else alpha

    companion object {
        const val PROPERTY = "debug.arc.trailer.plane"

        /** Box testing only: `adb shell setprop debug.arc.trailer.plane surface`; read again for every trailer. */
        fun current(): TrailerVideoPlane = fromProperty(read())

        internal fun fromProperty(value: String?): TrailerVideoPlane =
            when (value?.trim()?.lowercase(Locale.ROOT)) {
                "surface", "1" -> SURFACE
                else -> TEXTURE
            }

        private fun read(): String? = runCatching {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java, String::class.java)
                .invoke(null, PROPERTY, "") as? String
        }.getOrNull()
    }
}
