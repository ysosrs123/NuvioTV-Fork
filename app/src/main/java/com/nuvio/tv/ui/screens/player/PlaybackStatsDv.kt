package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import androidx.media3.common.Format
import com.nuvio.tv.core.player.DoviBridge
import java.io.File
import java.util.Locale

/**
 * Dolby Vision and format rows of the playback stats HUD (formatting only; the RPU summaries come from
 * [com.nuvio.tv.core.player.DolbyVisionConversionStats], the HDMI output from amhdmitx sysfs).
 */
internal object PlaybackStatsDv {

    enum class Dv7Layers { RPU_BL_EL, BL_RPU, BL_ONLY }

    /** True when the last video decoder was the Amlogic dual-layer port (native FEL route), not a fallback. */
    fun isNativeFelDecoder(decoderName: String?): Boolean =
        decoderName?.startsWith(com.nuvio.tv.core.player.amlfel.AmlDvFelVideoRenderer.DECODER_NAME) == true

    /** Which layers of a Profile 7 stream reached the picture, or null when the playback does not say. */
    fun dv7LayersUsed(modeEffective: String?, decoderName: String?, converted: Boolean): Dv7Layers? = when {
        modeEffective == "NATIVE_FEL" && isNativeFelDecoder(decoderName) -> Dv7Layers.RPU_BL_EL
        modeEffective == "DV81_LIBDOVI" && converted -> Dv7Layers.BL_RPU
        modeEffective == "HDR10_BASE_LAYER" || modeEffective == "STRIP_DV" -> Dv7Layers.BL_ONLY
        else -> null
    }

    /** Level digits of a Dolby Vision codecs string ("dvhe.07.06" -> 6), or null. */
    fun levelFromCodecs(codecs: String?): Int? {
        val c = codecs?.lowercase(Locale.ROOT) ?: return null
        val m = Regex("(?:^|,)\\s*(?:dvhe|dvh1|dvav|dva1|dav1)\\.(\\d+)\\.(\\d+)").find(c) ?: return null
        return m.groupValues[2].toIntOrNull()
    }

    /**
     * The "DV" row text, without a health dot: "Profile 7.6 FEL - RPU + BL + EL" on the native dual-layer path,
     * "Profile 7.6 FEL -> 8.1" / "Profile 7.6 MEL -> 8.1" on the libdovi conversion path.
     */
    fun profileRowText(
        sourceProfile: String,
        elType: String?,
        modeEffective: String?,
        sourceCodecs: String?,
        converting: Boolean,
        elPresent: Boolean? = null,
        felModuleLoaded: Boolean = false
    ): String {
        val profile = sourceProfile.trim().toIntOrNull()
        val name = buildString {
            append("Profile ").append(profile ?: sourceProfile.trim())
            if (profile == 7) {
                levelFromCodecs(sourceCodecs)?.let { append('.').append(it) }
                if (elType == "FEL" || elType == "MEL") append(' ').append(elType)
            }
        }
        if (profile != null && profile != 7) {
            // Profile 5 is never stripped: its base layer is not HDR10.
            val stripped = profile != 5 && (modeEffective == "HDR10_BASE_LAYER" || modeEffective == "STRIP_DV")
            if (!stripped) return "$name · native"
        }
        return when (modeEffective) {
            "NATIVE_FEL" -> "$name · RPU + BL + EL"
            "DV81_LIBDOVI" -> if (converting) "$name → 8.1" else "$name → 8.1 (not converting)"
            "HDR10_BASE_LAYER" -> "$name → HDR10 base layer"
            "STRIP_DV" -> "$name → HDR10 (RPU stripped)"
            "OFF" -> offRowText(name, profile, elType, elPresent, felModuleLoaded)
            else -> name
        }
    }

    /**
     * Off (native) hands the stream over untouched, so the panel only claims what it can see: FEL in the RPU, the
     * EL in the stream, and a FEL module (such as a Zygisk dvfel module) loaded into this process.
     */
    private fun offRowText(name: String, profile: Int?, elType: String?, elPresent: Boolean?, felModuleLoaded: Boolean): String {
        if (profile != 7 || elType != "FEL") return "$name · MediaCodec"
        return when {
            elPresent == true && felModuleLoaded -> "$name · BL + EL · FEL via system module"
            elPresent == true -> "$name · BL + EL · EL decode not confirmed"
            else -> "$name · MediaCodec · EL decode not confirmed"
        }
    }

    /** The RPU probe also runs on Off (native), where nothing is converted, so its rows are filled there too. */
    fun showsDvDetail(sourceProfile: String?, modeEffective: String?): Boolean =
        sourceProfile?.trim() == "7" && (modeEffective == "NATIVE_FEL" || modeEffective == "OFF")

    /** Whether the Format row splits BL and EL: the native FEL route, or Off (native) with a FEL layer in the stream. */
    fun formatShowsLayers(modeEffective: String?, elType: String?, elPresent: Boolean?): Boolean =
        modeEffective == "NATIVE_FEL" || (modeEffective == "OFF" && elType == "FEL" && elPresent == true)

    /** The read-only Profile 7 probe runs on Off (native) only while the stream reaches the decoder as Dolby Vision. */
    fun probesNativeProfile7(modeEffective: String?, mappedToHevc: Boolean, rewritesAllowed: Boolean): Boolean =
        modeEffective == "OFF" && !mappedToHevc && rewritesAllowed

    fun cmText(dm: DoviBridge.RpuDmInfo): String? = when (dm.cmVersion) {
        40 -> "v4.0"
        29 -> "v2.9"
        else -> null
    }

    fun l1Text(dm: DoviBridge.RpuDmInfo): String? {
        val max = dm.l1MaxPq ?: return null
        val avg = dm.l1AvgPq ?: return null
        return "max ${nits(DoviBridge.pq12ToNits(max))} · avg ${nits(DoviBridge.pq12ToNits(avg))} nits"
    }

    /** Active picture area from L5 ("full frame", or "3840×1604 · 2.39:1") against the BL size. */
    fun l5Text(dm: DoviBridge.RpuDmInfo, width: Int, height: Int): String? {
        val l = dm.l5Left ?: return null
        val r = dm.l5Right ?: return null
        val t = dm.l5Top ?: return null
        val b = dm.l5Bottom ?: return null
        if (l == 0 && r == 0 && t == 0 && b == 0) return "full frame"
        if (width <= 0 || height <= 0) return "L $l · R $r · T $t · B $b"
        val w = width - l - r
        val h = height - t - b
        if (w <= 0 || h <= 0) return "L $l · R $r · T $t · B $b"
        return String.format(Locale.ROOT, "%d×%d · %.2f:1", w, h, w.toDouble() / h)
    }

    private fun nits(v: Double): String = when {
        v < 10.0 -> String.format(Locale.ROOT, "%.2f", v)
        v < 100.0 -> String.format(Locale.ROOT, "%.1f", v)
        else -> String.format(Locale.ROOT, "%.0f", v)
    }

    /**
     * One compact format row: "BL 10-bit 4:2:0 · EL 10-bit 1920×1080 · HDMI DV std RGB 8-bit" (native FEL) or
     * "10-bit 4:2:0 · HDMI HDR10 YCbCr 4:2:2 12-bit". Parts that cannot be determined are left out. Standard
     * Dolby Vision is tunnelled in an 8-bit RGB container by design (the 12-bit 4:2:2 signal rides inside it).
     */
    fun formatRowText(format: Format, dm: DoviBridge.RpuDmInfo?, nativeFel: Boolean): String? {
        val parts = ArrayList<String>(3)
        val depth = format.colorInfo?.lumaBitdepth?.takeIf { it > 0 } ?: dm?.blBitDepth ?: bitDepthFromCodecs(format)
        val chroma = chromaFromCodecs(format)
        val video = listOfNotNull(depth?.let { "$it-bit" }, chroma).joinToString(" ")
        if (nativeFel && dm != null) {
            if (video.isNotEmpty()) parts += "BL $video"
            val elSize = if (format.width > 0 && format.height > 0 && dm.elHalfResolution != null) {
                if (dm.elHalfResolution == true) "${format.width / 2}×${format.height / 2}" else "${format.width}×${format.height}"
            } else null
            val el = listOfNotNull(dm.elBitDepth?.let { "$it-bit" }, elSize).joinToString(" ")
            if (el.isNotEmpty()) parts += "EL $el"
        } else if (video.isNotEmpty()) {
            parts += video
        }
        HdmiOutput.describe()?.let { parts += "HDMI $it" }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun bitDepthFromCodecs(format: Format): Int? {
        val c = format.codecs?.lowercase(Locale.ROOT) ?: return null
        return when {
            c.startsWith("dvhe") || c.startsWith("dvh1") -> 10
            c.startsWith("hvc1.2.") || c.startsWith("hev1.2.") -> 10
            c.startsWith("hvc1.1.") || c.startsWith("hev1.1.") -> 8
            c.startsWith("avc1") || c.startsWith("avc3") -> {
                // avc1.PPCCLL: profile_idc 110 (High 10), 122 (High 4:2:2), 244 (High 4:4:4) may be > 8 bit.
                val p = c.substringAfter('.', "").take(2).toIntOrNull(16)
                if (p == null || p == 110 || p == 122 || p == 244) null else 8
            }
            c.startsWith("av01") -> c.split('.').getOrNull(3)?.toIntOrNull()
            else -> null
        }
    }

    private fun chromaFromCodecs(format: Format): String? {
        val c = format.codecs?.lowercase(Locale.ROOT) ?: return null
        return when {
            c.startsWith("dvhe") || c.startsWith("dvh1") -> "4:2:0"
            c.startsWith("hvc1.1.") || c.startsWith("hev1.1.") || c.startsWith("hvc1.2.") || c.startsWith("hev1.2.") -> "4:2:0"
            c.startsWith("avc1") || c.startsWith("avc3") -> {
                val p = c.substringAfter('.', "").take(2).toIntOrNull(16)
                if (p != null && p < 122) "4:2:0" else null
            }
            c.startsWith("av01.0") -> "4:2:0"
            else -> null
        }
    }

    /** The recorder's HDMI_TX line from a fresh read. Blocking: call it off the main and playback threads. */
    fun hdmiTxEventDetail(): String? = HdmiOutput.eventDetail()

    /** HDMI output from amhdmitx sysfs (read at most every [CACHE_MS]; the HUD samples on the main thread). */
    private object HdmiOutput {
        private const val DIR = "/sys/class/amhdmitx/amhdmitx0"
        private const val CACHE_MS = 2_000L
        @Volatile private var cachedAtMs = 0L
        @Volatile private var cached: String? = null
        private val reading = java.util.concurrent.atomic.AtomicBoolean(false)
        private val reader = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
            Thread(task, "dv-hdmi-stats").apply { isDaemon = true }
        }

        fun describe(): String? {
            val now = SystemClock.elapsedRealtime()
            if (cachedAtMs != 0L && now - cachedAtMs < CACHE_MS) return cached
            if (reading.compareAndSet(false, true)) reader.execute {
                try {
                    cached = runCatching { read() }.getOrNull()
                    cachedAtMs = SystemClock.elapsedRealtime()
                } finally { reading.set(false) }
            }
            return cached
        }

        private val present by lazy { File(DIR).isDirectory }

        /** A fresh read for the recorder, blocking; null when this box has no amhdmitx node. */
        fun eventDetail(): String? {
            if (!present) return null
            val reading = runCatching { HdmiTx.resolve(::readNode) }.getOrNull() ?: HdmiTxReading(null, null, off = false)
            return listOfNotNull(HdmiTx.eventDetail(reading), HdmiTx.vrrDetail(readNode("vrr_mode"))).joinToString(" ")
        }

        private fun read(): String? = if (present) HdmiTx.panelText(HdmiTx.resolve(::readNode).status) else null

        private fun readNode(name: String): String? =
            readText("$DIR/$name", if (name == HdmiTx.BASIC_CONFIG) 16 * 1024 else 4096)

        private fun readText(path: String, limit: Int): String? = runCatching {
            File(path).inputStream().use { input ->
                val bytes = ByteArray(limit)
                var total = 0
                while (total < limit) {
                    val n = input.read(bytes, total, limit - total)
                    if (n <= 0) break
                    total += n
                }
                if (total <= 0) null else String(bytes, 0, total)
            }
        }.getOrNull()
    }
}
