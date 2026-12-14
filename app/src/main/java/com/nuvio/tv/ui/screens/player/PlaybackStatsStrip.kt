package com.nuvio.tv.ui.screens.player

/** The strip across the top shows each section in a fixed column, so nothing moves between boxes or films. */
internal val STRIP_COLUMN_GROUPS: List<Set<StatsGroup>> = listOf(
    setOf(StatsGroup.PLAYBACK, StatsGroup.SOURCE),
    setOf(StatsGroup.VIDEO),
    setOf(StatsGroup.AUDIO),
    setOf(StatsGroup.NETWORK, StatsGroup.SYSTEM)
)

internal const val STRIP_FILE_LABEL = "File"

private fun Map<String, StatsRow>.v(label: String): String = getValue(label).value

internal val STRIP_LINE_MERGES: List<StatsLineMerge> =
    STATS_LINE_MERGES.filterNot { it.label == "Video" } +
        StatsLineMerge("HDR", listOf("HDR", "DV")) { stripDolbyVisionText(it.v("HDR"), it.v("DV")) }

/** The strip's own view: shorter wording, then the denser merges, so each row fits one line in a quarter of the screen. */
internal fun stripStatsSections(sections: List<StatsSection>): List<StatsSection> =
    denseStatsSections(
        sections.map { section ->
            section.copy(rows = section.rows.map { row -> row.copy(value = stripValue(row.label, row.value)) })
        },
        STRIP_LINE_MERGES
    )

internal fun stripValue(label: String, value: String): String = when (label) {
    "Video" -> stripVideoText(value)
    "Format" -> stripFormatText(value)
    "Decoder" -> stripDecoderText(value)
    "Display" -> stripDisplayText(value)
    "Audio" -> stripAudioText(value)
    "Speed" -> stripSpeedText(value)
    "Connections" -> stripConnectionsText(value)
    "Requests" -> stripRequestsText(value)
    DEVICE_TEMP_LABEL -> stripThermalText(value)
    "Mux estimate" -> value.replaceFirst("about ", "~").replaceFirst(", measured", " measured")
    else -> value
}

/** Source size and frame rate; the codec is already in the HDR and Decoder rows. */
internal fun stripVideoText(value: String): String =
    value.split(" · ").filter { '×' in it || it.endsWith(" fps") }.joinToString(" · ").ifEmpty { value }

internal fun stripDolbyVisionText(hdr: String, dv: String): String {
    val profile = dv.replace("Profile ", "P").replace(" + ", "+").replace(" (RPU stripped)", "")
    val long = "$hdr · $profile"
    return if (long.length <= STRIP_COMFORTABLE_LENGTH) long else "DV $profile"
}

private const val STRIP_COMFORTABLE_LENGTH = 30

/** "10-bit 4:2:0 · HDMI DV LL YCbCr 4:2:2 12-bit" becomes "10-bit 4:2:0 → DV LL 12-bit"; 4:2:2 is the usual HDMI output. */
internal fun stripFormatText(value: String): String {
    val parts = value.split(" · ")
    val hdmi = parts.lastOrNull()?.takeIf { it.startsWith("HDMI ") } ?: return value
    val source = parts.dropLast(1)
    val out = hdmi.removePrefix("HDMI ").replace("YCbCr 4:2:2 ", "").replace("YCbCr ", "")
    val video = when (source.size) {
        0 -> return "HDMI $out"
        1 -> source[0]
        else -> {
            val bl = source.firstOrNull { it.startsWith("BL ") }?.removePrefix("BL ")
            if (bl != null && source.any { it.startsWith("EL ") }) "BL+EL $bl" else source.joinToString(" · ")
        }
    }
    return "$video → $out"
}

private val DECODER_VENDORS = listOf(
    "amlogic" to "Amlogic",
    "mtk" to "MediaTek",
    "mediatek" to "MediaTek",
    "qcom" to "Qualcomm",
    "qti" to "Qualcomm",
    "exynos" to "Exynos",
    "realtek" to "Realtek",
    "rtk" to "Realtek",
    "nvidia" to "NVIDIA",
    "hisi" to "HiSilicon",
    "rk" to "Rockchip",
    "allwinner" to "Allwinner",
    "brcm" to "Broadcom",
    "broadcom" to "Broadcom",
    "sec" to "Samsung",
    "ms" to "MStar",
    "mstar" to "MStar",
    "sprd" to "Unisoc",
    "imgtec" to "PowerVR"
)

private val DECODER_KINDS = listOf(
    listOf("dolby-vision", "dolbyvision", "dvhe", "dvav", "dvh1", "dovi") to "DV",
    listOf("hevc", "h265", "hvc") to "HEVC",
    listOf("av1", "av01") to "AV1",
    listOf("vp9") to "VP9",
    listOf("avc", "h264") to "H.264",
    listOf("mpeg2", "mpeg-2", "m2v") to "MPEG-2",
    listOf("vc1", "wmv") to "VC-1",
    listOf("mpeg4", "divx", "xvid") to "MPEG-4",
    listOf("vp8") to "VP8"
)

/** "c2.amlogic.dolby-vision.dvhe.decoder" becomes "Amlogic DV · hardware"; an unknown name is kept as it is. */
internal fun stripDecoderText(name: String): String {
    val lower = name.lowercase()
    val tokens = lower.split('.', '-', '_').filter { it.isNotEmpty() }
    val kind = DECODER_KINDS.firstOrNull { (keys, _) ->
        keys.any { key -> if ('-' in key) key in lower else tokens.any { key in it } }
    }?.second
    val software = isSoftwareVideoDecoderName(lower, emptySet())
    if (software) {
        val engine = when {
            "ffmpeg" in lower -> "FFmpeg "
            lower.startsWith("libdav1d") || lower.contains("dav1d") -> "dav1d "
            lower.startsWith("libgav1") -> "libgav1 "
            else -> ""
        }
        return listOfNotNull("$engine${kind.orEmpty()}".trim().ifEmpty { null }, "software").joinToString(" · ")
    }
    val vendorToken = tokens.firstOrNull { it != "c2" && it != "omx" } ?: return name
    val vendor = DECODER_VENDORS.firstOrNull { (key, _) -> vendorToken == key }?.second ?: return name
    return listOfNotNull(listOfNotNull(vendor, kind).joinToString(" "), "hardware").joinToString(" · ")
}

private val MODE_SIZE = Regex("""^(\d+)×(\d+)""")

/** "3840×2160 · 23.976 Hz" becomes "2160p · 23.976 Hz". */
internal fun stripDisplayText(value: String): String =
    MODE_SIZE.find(value)?.let { m -> "${m.groupValues[2]}p" + value.substring(m.range.last + 1) } ?: value

private val CHANNEL_LAYOUTS = mapOf("1" to "mono", "2" to "2.0", "6" to "5.1", "8" to "7.1")
private val CHANNELS = Regex("""^(\d+)ch(?:→(\d+)ch)?$""")

private val CARRIER = Regex("""^\d+ch carrier$""")
private val SAMPLE_DEPTH = Regex("""^(?:\d+-bit|float)$""")
private val CORE_ONLY = Regex("""^core only ×(\d+)$""")

private fun channelLayout(count: String): String = CHANNEL_LAYOUTS[count] ?: "${count}ch"

/**
 * "E-AC3 JOC · 6ch · 48 kHz · passthrough (direct)" becomes "E-AC3 JOC 5.1 · passthrough"; a packed passthrough
 * says only how it is packed ("IEC", "MAT"), which already means the receiver decodes it.
 */
internal fun stripAudioText(value: String): String {
    val parts = value.split(" · ").toMutableList()
    if (parts.size < 2) return value
    val codec = parts.removeAt(0)
    var channels: String? = null
    val rest = ArrayList<String>(parts.size)
    var i = 0
    while (i < parts.size) {
        val part = parts[i]
        val match = CHANNELS.matchEntire(part)
        when {
            match != null && channels == null -> {
                val from = channelLayout(match.groupValues[1])
                channels = match.groupValues[2].takeIf { it.isNotEmpty() }?.let { "$from→${channelLayout(it)}" } ?: from
            }
            part.endsWith(" kHz") || CARRIER.matches(part) || SAMPLE_DEPTH.matches(part) -> Unit
            CORE_ONLY.matches(part) -> {
                val core = "core ×" + CORE_ONLY.matchEntire(part)!!.groupValues[1]
                val iec = rest.indexOf("IEC")
                if (iec >= 0) rest[iec] = "IEC $core" else rest += core
            }
            part.endsWith(" (tunnelled)") -> rest += part.removeSuffix(" (tunnelled)")
            part == "passthrough (direct)" -> rest += "passthrough"
            part == "passthrough (IEC)" -> rest += "IEC"
            part == "passthrough" && parts.getOrNull(i + 1).let { it == "IEC" || it == "MAT" } -> {
                rest += parts[i + 1]
                i++
            }
            else -> rest += part
        }
        i++
    }
    return (listOf(listOfNotNull(codec, channels).joinToString(" ")) + rest).joinToString(" · ")
}

internal fun stripSpeedText(value: String): String = value.substringBefore(" · ")

private val OVER_NAMED_LIMIT = Regex("""over \d+ °C limit$""")
private val UNDER_NAMED_LIMIT = Regex(""" · limit \d+ °C$""")

/** "≈ 53 °C · over 50 °C limit" becomes "≈ 53 °C · over limit" and "≈ 45 °C · limit 50 °C" becomes "≈ 45 °C"; the dot shows how close it is. */
internal fun stripThermalText(value: String): String =
    value.replace(OVER_NAMED_LIMIT, "over limit").replace(UNDER_NAMED_LIMIT, "")

/** "4 × 16 MB · auto" becomes "4 × 16 MB"; a single stream says so in two words. */
internal fun stripConnectionsText(value: String): String =
    if (value.startsWith("1 · single")) "1 stream" else value.removeSuffix(" · auto")

private val REQUESTS = Regex("""^(\d+) of (\d+)(?: · ([\d.]+) Mbit/s each)?(?: · first byte (\d+) ms)?$""")

/** "1 of 8 · 67.1 Mbit/s each · first byte 151 ms" becomes "1/8 · 67 Mbit/s · 151 ms". */
internal fun stripRequestsText(value: String): String {
    val m = REQUESTS.matchEntire(value) ?: return value
    val (running, budget, each, firstByte) = m.destructured
    return listOfNotNull(
        "$running/$budget",
        each.toDoubleOrNull()?.let { "${Math.round(it)} Mbit/s" },
        firstByte.takeIf { it.isNotEmpty() }?.let { "$it ms" }
    ).joinToString(" · ")
}

/**
 * Each column holds its fixed sections, in order; a column whose sections are absent stays empty so the others keep
 * their place. A footer block goes under the last column.
 */
internal fun stripFixedColumns(
    groups: List<StatsGroup?>,
    blocks: List<StatsBlockHeights>,
    columns: List<Set<StatsGroup>> = STRIP_COLUMN_GROUPS
): List<List<StatsChunk>> {
    val out = List(columns.size) { mutableListOf<StatsChunk>() }
    blocks.forEachIndexed { index, block ->
        val group = groups.getOrNull(index)
        val column = if (group == null) columns.lastIndex else columns.indexOfFirst { group in it }.takeIf { it >= 0 } ?: columns.lastIndex
        out[column] += StatsChunk(index, 0, block.rows.size)
    }
    return out
}
