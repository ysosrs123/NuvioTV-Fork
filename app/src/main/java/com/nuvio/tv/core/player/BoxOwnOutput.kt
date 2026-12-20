package com.nuvio.tv.core.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.util.Log
import android.view.Display

/**
 * Boxes that drive the TV's output themselves and describe only their menu layer to Android: Realtek boxes such as
 * the Zidoo. There the display size is the menu's (1920x1080 on a 4K TV), the HDR list is empty though the TV may
 * show HDR and Dolby Vision, and app frame-rate requests are ignored. Only a Realtek video decoder together with an
 * empty HDR list counts; an empty list elsewhere usually means a TV without HDR, so nothing else changes.
 */
object BoxOwnOutput {
    private const val TAG = "BoxOwnOutput"
    private const val HEVC = "video/hevc"

    @Volatile
    private var hevcDecoders: List<String>? = null

    @Volatile
    private var afrSkipLogged = false

    internal fun decide(hevcDecoderNames: List<String>, hdrTypes: IntArray?): Boolean {
        if (hdrTypes == null || hdrTypes.isNotEmpty()) return false
        if (hevcDecoderNames.any(::isAmlogic)) return false
        return hevcDecoderNames.any { it.startsWith("OMX.realtek.", ignoreCase = true) }
    }

    private fun isAmlogic(name: String): Boolean =
        name.startsWith("OMX.amlogic", ignoreCase = true) || name.startsWith("c2.amlogic", ignoreCase = true)

    @Volatile
    private var warming = false

    /**
     * Whether this box sets its own output, read from its HEVC decoders and the display's HDR list now. Never builds
     * the decoder list itself (a few hundred ms on some boxes): until [warm] has it, the answer is false.
     */
    fun on(context: Context): Boolean = runCatching {
        val names = hevcDecoders ?: return false.also { warm() }
        decide(names, currentHdrTypes(context))
    }.getOrDefault(false)

    /** Builds the decoder list once on a background thread; called at app start. */
    fun warm() {
        if (hevcDecoders != null || warming) return
        warming = true
        Thread({ hevcDecoderNames() }, "arc-box-output").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    fun hevcDecoderNames(): List<String> = hevcDecoders ?: runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && it.supportedTypes.any { type -> type.equals(HEVC, ignoreCase = true) } }
            .map { it.name }
    }.getOrDefault(emptyList()).also { hevcDecoders = it }

    @Suppress("DEPRECATION")
    private fun currentHdrTypes(context: Context): IntArray? =
        context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?.hdrCapabilities?.supportedHdrTypes

    /** Logged once a run: frame-rate matching asks nothing of a box that ignores it. */
    internal fun logAfrSkip() {
        if (afrSkipLogged) return
        afrSkipLogged = true
        Log.i(TAG, "AFR_SKIPPED box sets its own output (Realtek decoder, no HDR list): no display-mode request")
    }
}

/** The stats Display row's words for such a box: the size is its menu's, and the box sets the output. */
internal fun boxOwnOutputNotes(boxSetsOwnOutput: Boolean): List<String> =
    if (boxSetsOwnOutput) listOf("menu size the box reports", "box sets the output") else emptyList()
