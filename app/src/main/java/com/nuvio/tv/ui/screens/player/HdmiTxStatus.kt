package com.nuvio.tv.ui.screens.player

import java.util.Locale

/** What the Amlogic HDMI transmitter says it sends. Colourspace is "422", "420", "444" or "rgb" when recognised. */
internal data class HdmiTxStatus(
    val mode: String? = null,
    val vic: Int? = null,
    val frac: Int? = null,
    val colourspace: String? = null,
    val bitDepth: Int? = null,
    val hdrStatus: String? = null,
    val dvLowLatency: Boolean? = null,
    val frlRate: Int? = null,
    val dsc: Boolean? = null
) {
    val hasSignalFacts: Boolean
        get() = mode != null || colourspace != null || bitDepth != null || hdrStatus != null
}

/** [source] names the node the facts came from, or the first one read when none gave facts; null when nothing was readable. */
internal class HdmiTxReading(val source: String?, val status: HdmiTxStatus?, val off: Boolean)

internal object HdmiTx {
    const val BASIC_CONFIG = "hdmitx_basic_config"
    const val ATTR = "attr"
    const val CONFIG = "config"
    const val HDR_STATUS = "hdmi_hdr_status"

    private val DISPLAY_MODE_OUT = Regex("(?m)^\\s*display_mode\\s+out\\s*:\\s*(\\S+)")
    private val ATTR_OUT = Regex("(?m)^\\s*attr\\s+out\\s*:\\s*(\\S+)")
    private val HDR_STATUS_LINE = Regex("(?m)^\\s*hdr_status\\s*:[ \\t]*(\\S[^\\r\\n]*?)?[ \\t]*$")
    private val CUR_VIC = Regex("(?mi)^\\s*cur_vic\\s*:\\s*(\\d+)")
    private val FORMAT_NAME = Regex("(?m)^\\s*format_para\\s*:\\s*name\\s+(\\S+)(?:\\s+frac\\s+(\\d+))?")
    private val FORMAT_COLOUR =
        Regex("(?mi)^\\s*format_para\\s*:\\s*colorspace\\s*:\\s*([A-Za-z0-9]+)\\s*,\\s*colordepth\\s*:\\s*(\\d+)\\s*-?\\s*bit")
    private val FRL_RATE = Regex("(?i)\\bfrl_rate\\s*:?\\s*(\\d+)")
    private val DSC = Regex("(?i)\\bdsc_en\\s*:?\\s*(\\d+)")
    private val DV_LL = Regex("(?i)\\bll\\s*:\\s*(\\d+)")
    private val LEGACY_VIC = Regex("VIC:\\s*(\\d+)")
    private val LEGACY_SPACE = Regex("Colourspace:\\s*(\\S+)")
    private val LEGACY_DEPTH = Regex("Colour depth:\\s*(\\d+)\\s*-?\\s*bit")
    private val DEPTH = Regex("(?i)(\\d+)\\s*-?\\s*bit")
    private val OFF_VIC = Regex("(?mi)^\\s*(?:cur_)?vic\\s*:\\s*0\\s*$")

    fun parseBasicConfig(text: String?): HdmiTxStatus? = runCatching {
        if (text.isNullOrBlank()) return@runCatching null
        val vic = CUR_VIC.find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (vic == 0) return@runCatching null
        val name = FORMAT_NAME.find(text)
        val attr = ATTR_OUT.find(text)?.groupValues?.get(1)?.let { parseAttr(it) }
        val colour = FORMAT_COLOUR.find(text)
        val dvBlock = text.indexOf("dv_vsif_info").takeIf { it >= 0 }?.let { start ->
            val end = text.indexOf("***", text.indexOf('\n', start).takeIf { it >= 0 } ?: text.length)
            text.substring(start, if (end > start) end else text.length)
        }
        HdmiTxStatus(
            mode = DISPLAY_MODE_OUT.find(text)?.groupValues?.get(1) ?: name?.groupValues?.get(1),
            vic = vic,
            frac = name?.groupValues?.get(2)?.toIntOrNull(),
            colourspace = attr?.colourspace ?: colour?.groupValues?.get(1)?.let { normaliseColourspace(it) },
            bitDepth = attr?.bitDepth ?: colour?.groupValues?.get(2)?.toIntOrNull(),
            hdrStatus = HDR_STATUS_LINE.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() },
            dvLowLatency = dvBlock?.let { DV_LL.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.let { it != 0 },
            frlRate = FRL_RATE.find(text)?.groupValues?.get(1)?.toIntOrNull(),
            dsc = DSC.find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { it != 0 }
        ).takeIf { it.hasSignalFacts }
    }.getOrNull()

    /** The attr node: "422,12bit", "420,10bit", "444,8bit", "rgb,8bit". */
    fun parseAttr(text: String?): HdmiTxStatus? = runCatching {
        val line = text?.trim()?.lineSequence()?.firstOrNull()?.trim()
        if (line.isNullOrEmpty()) return@runCatching null
        val parts = line.split(',', ' ', '\t').map { it.trim() }.filter { it.isNotEmpty() }
        val depth = parts.firstNotNullOfOrNull { DEPTH.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
        val space = parts.firstOrNull { DEPTH.matchEntire(it) == null }?.let { knownColourspace(it) }
        HdmiTxStatus(colourspace = space, bitDepth = depth).takeIf { it.hasSignalFacts }
    }.getOrNull()

    /** The older config node: "VIC: 97", "Colourspace: YUV422", "Colour depth: 12-bit". */
    fun parseLegacyConfig(text: String?): HdmiTxStatus? = runCatching {
        if (text.isNullOrBlank()) return@runCatching null
        val vic = LEGACY_VIC.find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (vic == 0) return@runCatching null
        HdmiTxStatus(
            vic = vic,
            colourspace = LEGACY_SPACE.find(text)?.groupValues?.get(1)?.let { normaliseColourspace(it) },
            bitDepth = LEGACY_DEPTH.find(text)?.groupValues?.get(1)?.toIntOrNull()
        ).takeIf { it.hasSignalFacts }
    }.getOrNull()

    fun outputOff(text: String?): Boolean = text != null && OFF_VIC.containsMatchIn(text)

    /**
     * Sources in order: basic config, then the older config node, then attr. The HDR status node wins where it can be
     * read: basic config can run its own HDR word into the next one ("DolbyVision-LowlatencySDR").
     */
    fun resolve(read: (String) -> String?): HdmiTxReading {
        var firstRead: String? = null
        val hdr by lazy { read(HDR_STATUS)?.trim()?.takeIf { it.isNotEmpty() } }
        val basic = read(BASIC_CONFIG)
        if (basic != null) {
            firstRead = BASIC_CONFIG
            parseBasicConfig(basic)?.let {
                return HdmiTxReading(BASIC_CONFIG, it.copy(hdrStatus = hdr ?: it.hdrStatus), off = false)
            }
            if (outputOff(basic)) return HdmiTxReading(BASIC_CONFIG, null, off = true)
        }
        val config = read(CONFIG)
        if (config != null) {
            if (firstRead == null) firstRead = CONFIG
            parseLegacyConfig(config)?.let { return HdmiTxReading(CONFIG, it.copy(hdrStatus = hdr), off = false) }
            if (outputOff(config)) return HdmiTxReading(CONFIG, null, off = true)
        }
        val attr = read(ATTR)
        if (attr != null) {
            if (firstRead == null) firstRead = ATTR
            parseAttr(attr)?.let { return HdmiTxReading(ATTR, it.copy(hdrStatus = hdr), off = false) }
        }
        return HdmiTxReading(firstRead, null, off = false)
    }

    /** Stats panel text, e.g. "SDR YCbCr 4:2:2 12-bit" or "DV std RGB 8-bit". */
    fun panelText(status: HdmiTxStatus?): String? {
        status ?: return null
        val signal = status.hdrStatus?.let { hdrLabel(it.trim()) }
        val colour = when (status.colourspace) {
            null -> null
            "rgb" -> "RGB"
            "444" -> "YCbCr 4:4:4"
            "422" -> "YCbCr 4:2:2"
            "420" -> "YCbCr 4:2:0"
            else -> status.colourspace
        }
        return listOfNotNull(signal, colour, status.bitDepth?.let { "$it-bit" }).joinToString(" ").takeIf { it.isNotEmpty() }
    }

    /** One recorder line: "mode=2160p60hz cs=422 depth=12 hdr=SDR dvLL=false src=hdmitx_basic_config", or "unreadable". */
    fun eventDetail(reading: HdmiTxReading): String {
        val source = reading.source ?: return "unreadable"
        val status = reading.status ?: return (if (reading.off) "off" else "unparsed") + " src=$source"
        val parts = ArrayList<String>(6)
        status.mode?.let { parts += "mode=${token(it)}" }
        status.colourspace?.let { parts += "cs=${token(it)}" }
        status.bitDepth?.let { parts += "depth=$it" }
        status.hdrStatus?.let { parts += "hdr=${token(it)}" }
        status.dvLowLatency?.let { parts += "dvLL=$it" }
        parts += "src=$source"
        return parts.joinToString(" ")
    }

    /** The transmitter's variable rate state, "qms-vrr" for a switch without a blank screen; null when it can't be read. */
    fun vrrDetail(text: String?): String? =
        text?.trim()?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { "vrr=${token(it).take(24)}" }

    fun hdrLabel(s: String): String = when {
        s.contains("DolbyVision", ignoreCase = true) && s.contains("Low", ignoreCase = true) -> "DV LL"
        s.contains("DolbyVision", ignoreCase = true) -> "DV std"
        s.contains("HLG", ignoreCase = true) -> "HLG"
        s.contains("Plus", ignoreCase = true) -> "HDR10+"
        s.contains("ST2084", ignoreCase = true) || s.contains("HDR10", ignoreCase = true) -> "HDR10"
        s.equals("SDR", ignoreCase = true) -> "SDR"
        else -> s
    }

    private fun normaliseColourspace(raw: String): String = knownColourspace(raw) ?: raw.trim()

    private fun knownColourspace(raw: String): String? {
        val s = raw.trim().lowercase(Locale.ROOT)
        val bare = s.removePrefix("ycbcr").removePrefix("yuv").removePrefix("ycc").trim()
        return when {
            s.contains("rgb") -> "rgb"
            bare == "444" || bare == "4:4:4" -> "444"
            bare == "422" || bare == "4:2:2" -> "422"
            bare == "420" || bare == "4:2:0" -> "420"
            else -> null
        }
    }

    private fun token(value: String): String = value.trim().replace(Regex("\\s+"), "_").take(32)
}
