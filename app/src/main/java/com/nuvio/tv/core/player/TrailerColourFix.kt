package com.nuvio.tv.core.player

import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Build
import java.util.Locale

/**
 * A Fire OS update for the Fire TV Stick 4K Max (1st gen) swaps the two colour channels of video that is drawn as part
 * of the interface, as trailers are, so skin turns blue. Films have a video plane of their own and are not affected.
 * This swaps them back, on the builds known to do it.
 */
object TrailerColourFix {
    private const val PROPERTY = "debug.arc.trailer.colours"
    private val SWAPPED_BUILDS = listOf("PS7713.5462N", "PS7713.5463N")

    /** The paint that puts a trailer's colours right, or null where they already are. */
    val paint: Paint? by lazy(LazyThreadSafetyMode.NONE) {
        if (swapped(Build.FINGERPRINT.orEmpty(), testSwitch())) {
            Paint().apply { colorFilter = ColorMatrixColorFilter(SWAP_CHROMA) }
        } else {
            null
        }
    }

    /** [switch] is for testing: "swap" and "normal" decide on any box. */
    internal fun swapped(fingerprint: String, switch: String?): Boolean =
        when (switch?.trim()?.lowercase(Locale.ROOT)) {
            "swap" -> true
            "normal" -> false
            else -> fingerprint.startsWith("Amazon/kara/") && SWAPPED_BUILDS.any { "/$it/" in fingerprint }
        }

    // Exchanges Cb and Cr of BT.709 video in one step on the RGB it was turned into; brightness stays as it is.
    internal val SWAP_CHROMA: FloatArray = run {
        val (kr, kg, kb) = Triple(0.2126f, 0.7152f, 0.0722f)
        val blueToRed = (1f - kr) / (1f - kb)
        val redToBlue = (1f - kb) / (1f - kr)
        val red = floatArrayOf(kr * (1f - blueToRed), kg * (1f - blueToRed), kb * (1f - blueToRed) + blueToRed)
        val blue = floatArrayOf(kr * (1f - redToBlue) + redToBlue, kg * (1f - redToBlue), kb * (1f - redToBlue))
        val luma = floatArrayOf(kr, kg, kb)
        val green = FloatArray(3) { (luma[it] - kr * red[it] - kb * blue[it]) / kg }
        floatArrayOf(
            red[0], red[1], red[2], 0f, 0f,
            green[0], green[1], green[2], 0f, 0f,
            blue[0], blue[1], blue[2], 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    }

    private fun testSwitch(): String? = runCatching {
        Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java, String::class.java)
            .invoke(null, PROPERTY, "") as? String
    }.getOrNull()
}
