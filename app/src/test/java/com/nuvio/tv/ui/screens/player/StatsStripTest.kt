package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsStripTest {

    private fun section(group: StatsGroup, vararg rows: Pair<String, String>) =
        StatsSection(group, rows.map { StatsRow(it.first, it.second) })

    private val am9 = listOf(
        section(StatsGroup.PLAYBACK, "Position" to "1:02:14 / 1:54:31"),
        section(
            StatsGroup.SOURCE,
            "Add-on" to "AIOStreams", "Provider" to "TorBox",
            "File" to "Tears.of.Steel.2012.2160p.UHD.BluRay.REMUX.DV.HDR.HEVC.Atmos.mkv",
            "Size" to "18.4 GB", "File bitrate" to "62.1 Mbit/s average"
        ),
        section(
            StatsGroup.VIDEO,
            "Video" to "3832×1632 · 23.976 fps · dolby-vision", "HDR" to "Dolby Vision", "DV" to "Profile 8 · native",
            "Format" to "10-bit 4:2:0 · HDMI DV LL YCbCr 4:2:2 12-bit",
            "Decoder" to "c2.amlogic.dolby-vision.dvhe.decoder", "Dropped" to "0", "Frame lead" to "41 ms",
            "Display" to "3840×2160 · 23.976 Hz"
        ),
        section(
            StatsGroup.AUDIO,
            "Audio" to "E-AC3 JOC · 6ch · 48 kHz · passthrough (direct)", "Underruns" to "0",
            "Route" to "HDMI · 0 changes", "A jitter" to "drift avg 23 ms/s · max 75 · 2 ev"
        ),
        section(
            StatsGroup.NETWORK,
            "Buffer" to "42.1 s ahead", "Back buffer" to "30 s kept", "Speed" to "148.0 Mbit/s",
            "Connections" to "4 × 16 MB · auto", "Requests" to "1 of 8 · 67.1 Mbit/s each · first byte 151 ms"
        ),
        section(
            StatsGroup.SYSTEM,
            "App CPU" to "7 %", "Memory" to "Java 89/384 MB · native 1005 MB", "CPU clock" to "1.80 GHz · cap 2.21 GHz"
        )
    )

    @Test
    fun `every AM9 row fits one line in a strip column`() {
        val rows = stripStatsSections(am9).flatMap { it.rows }.filterNot { it.label == STRIP_FILE_LABEL }
        rows.forEach { assertTrue("${it.label}: ${it.value}", it.value.length <= 32) }
    }

    @Test
    fun `the strip keeps the short wording`() {
        val byLabel = stripStatsSections(am9).flatMap { it.rows }.associate { it.label to it.value }
        assertEquals("3832×1632 · 23.976 fps", byLabel["Video"])
        assertEquals("Dolby Vision · P8 · native", byLabel["HDR"])
        assertEquals("10-bit 4:2:0 → DV LL 12-bit", byLabel["Format"])
        assertEquals("Amlogic DV · hardware", byLabel["Decoder"])
        assertEquals("2160p · 23.976 Hz", byLabel["Display"])
        assertEquals("E-AC3 JOC 5.1 · passthrough", byLabel["Audio"])
        assertEquals("0 · jitter 23/75 ms", byLabel["Underruns"])
        assertEquals("1/8 · 67 Mbit/s · 151 ms", byLabel["Requests"])
        assertEquals("Java 89/384 MB · native 1005 MB", byLabel["Memory"])
        assertEquals("148.0 Mbit/s · 4 × 16 MB", byLabel["Speed"])
        assertEquals("AIOStreams · TorBox", byLabel["Add-on"])
        assertTrue("DV" !in byLabel && "Connections" !in byLabel && "A jitter" !in byLabel)
    }

    @Test
    fun `the corner panels keep their own wording`() {
        val dense = denseStatsSections(am9).flatMap { it.rows }.associate { it.label to it.value }
        assertEquals("c2.amlogic.dolby-vision.dvhe.decoder", dense["Decoder"])
        assertEquals("E-AC3 JOC · 6ch · 48 kHz · passthrough (direct)", dense["Audio"])
    }

    @Test
    fun `decoder names read as vendor, format and hardware or software`() {
        assertEquals("MediaTek DV · hardware", stripDecoderText("OMX.MTK.VIDEO.DECODER.DVHE.STN"))
        assertEquals("MediaTek HEVC · hardware", stripDecoderText("c2.mtk.hevc.decoder"))
        assertEquals("Amlogic HEVC · hardware", stripDecoderText("OMX.amlogic.hevc.decoder.awesome2"))
        assertEquals("Qualcomm H.264 · hardware", stripDecoderText("OMX.qcom.video.decoder.avc"))
        assertEquals("NVIDIA HEVC · hardware", stripDecoderText("OMX.Nvidia.h265.decode"))
        assertEquals("Realtek VC-1 · hardware", stripDecoderText("OMX.realtek.video.decoder.vc1"))
        assertEquals("HEVC · software", stripDecoderText("c2.android.hevc.decoder"))
        assertEquals("dav1d AV1 · software", stripDecoderText("libdav1d"))
        assertEquals("FFmpeg HEVC · software", stripDecoderText("ffmpegHevc"))
        assertEquals("OMX.somebox.video.dec", stripDecoderText("OMX.somebox.video.dec"))
    }

    @Test
    fun `format keeps the source and names the HDMI output briefly`() {
        assertEquals("10-bit 4:2:0 → HDR10 12-bit", stripFormatText("10-bit 4:2:0 · HDMI HDR10 YCbCr 4:2:2 12-bit"))
        assertEquals("10-bit 4:2:0 → SDR 4:4:4 8-bit", stripFormatText("10-bit 4:2:0 · HDMI SDR YCbCr 4:4:4 8-bit"))
        assertEquals(
            "BL+EL 10-bit 4:2:0 → DV std RGB 8-bit",
            stripFormatText("BL 10-bit 4:2:0 · EL 10-bit 1920×1080 · HDMI DV std RGB 8-bit")
        )
        assertEquals("10-bit 4:2:0", stripFormatText("10-bit 4:2:0"))
    }

    @Test
    fun `audio names the layout and how it leaves the box`() {
        assertEquals("TrueHD Atmos 7.1 · IEC", stripAudioText("TrueHD Atmos · 8ch · 48 kHz · passthrough · IEC"))
        assertEquals("TrueHD Atmos 7.1 · MAT", stripAudioText("TrueHD Atmos · 8ch · 48 kHz · passthrough · MAT"))
        assertEquals("AAC 5.1→2.0 · PCM 2.0", stripAudioText("AAC · 6ch→2ch · 48 kHz · PCM 2.0"))
        assertEquals("DTS-HD MA 7.1 · IEC", stripAudioText("DTS-HD MA · 8ch · 48 kHz · passthrough (IEC)"))
        assertEquals("AC3", stripAudioText("AC3"))
    }

    @Test
    fun `the device temperature keeps the reading and says only whether it is over the limit`() {
        assertEquals("≈ 53 °C · over limit", stripThermalText("≈ 53 °C · over 50 °C limit"))
        assertEquals("≈ 45 °C", stripThermalText("≈ 45 °C · limit 50 °C"))
        assertEquals("≤ 40 °C", stripThermalText("≤ 40 °C · limit 50 °C"))
        assertEquals("≈ 50 °C · at limit", stripThermalText("≈ 50 °C · at limit"))
        assertEquals("3 °C over limit", stripThermalText("3 °C over limit"))
        assertEquals("12 °C below limit", stripThermalText("12 °C below limit"))
    }

    @Test
    fun `the Fire rows that took two lines now fit one`() {
        val cpu = stripStatsSections(
            listOf(
                StatsSection(
                    StatsGroup.SYSTEM,
                    listOf(
                        StatsRow("App CPU", "27 %", StatsDot.GOOD),
                        StatsRow(DEVICE_TEMP_LABEL, "≈ 52 °C · over 50 °C limit", StatsDot.BAD)
                    )
                )
            )
        ).single().rows.single { it.label == STATS_CPU_LABEL }.value
        assertEquals("27 % · device ≈ 52 °C · over limit", cpu)
        assertTrue(cpu.length <= 34)
        assertEquals("TrueHD Atmos 7.1 · IEC", stripValue("Audio", "TrueHD Atmos · 8ch · 48 kHz · passthrough · IEC"))
    }

    @Test
    fun `audio keeps the output short when the row names the carrier, depth and core frames`() {
        assertEquals(
            "DTS-HD MA 7.1 · IEC",
            stripAudioText("DTS-HD MA · 8ch · 48 kHz · passthrough · IEC · 8ch carrier")
        )
        assertEquals(
            "DTS-HD MA 7.1 · IEC core ×12",
            stripAudioText("DTS-HD MA · 8ch · 48 kHz · passthrough · IEC · 2ch carrier · core only ×12")
        )
        assertEquals("TrueHD Atmos 7.1→5.1 · PCM 5.1", stripAudioText("TrueHD Atmos · 8ch→6ch · 96→48 kHz · PCM 5.1 · 24-bit"))
        assertEquals("AAC 2.0 · PCM 2.0 (fallback)", stripAudioText("AAC · 2ch · 44.1 kHz · PCM 2.0 (fallback) · 16-bit"))
        assertEquals("E-AC3 5.1 · PCM 5.1", stripAudioText("E-AC3 · 6ch · 48 kHz · PCM 5.1 (tunnelled) · float"))
    }

    @Test
    fun `a long Dolby Vision mode drops the long name`() {
        assertEquals("DV P7.6 FEL · RPU+BL+EL", stripDolbyVisionText("Dolby Vision", "Profile 7.6 FEL · RPU + BL + EL"))
        assertEquals("Dolby Vision · P5 · native", stripDolbyVisionText("Dolby Vision", "Profile 5 · native"))
    }

    @Test
    fun `network rows shorten only their known shapes`() {
        assertEquals("1/4 · 188 ms", stripRequestsText("1 of 4 · first byte 188 ms"))
        assertEquals("odd text", stripRequestsText("odd text"))
        assertEquals("1 stream", stripConnectionsText("1 · single stream"))
        assertEquals("Unavailable", stripSpeedText("Unavailable · route not instrumented"))
        assertEquals("1080p · 50 Hz · tunnelled", stripDisplayText("1920×1080 · 50 Hz · tunnelled"))
        assertEquals("23.976 Hz", stripDisplayText("23.976 Hz"))
    }

    @Test
    fun `a measured mux rate stays marked as measured`() {
        val rows = listOf(section(StatsGroup.NETWORK, "Mux estimate" to "about 62.1 Mbit/s, measured · now 58.3", "Speed" to "92.3 Mbit/s · 3 reads"))
        val byLabel = stripStatsSections(rows).flatMap { it.rows }.associate { it.label to it.value }
        assertEquals("~62.1 Mbit/s measured · now 58.3", byLabel["Mux estimate"])
        assertEquals("92.3 Mbit/s", byLabel["Speed"])
    }

    @Test
    fun `the label column is sized from every label the strip can show`() {
        val shown = stripStatsSections(am9).flatMap { it.rows }.map { it.label }
        assertTrue(shown.filterNot { it in STRIP_KNOWN_LABELS }.toString(), STRIP_KNOWN_LABELS.containsAll(shown))
    }

    @Test
    fun `sections keep fixed columns and an absent section leaves its column empty`() {
        val groups = listOf(StatsGroup.PLAYBACK, StatsGroup.SOURCE, StatsGroup.VIDEO, StatsGroup.NETWORK, StatsGroup.SYSTEM, null)
        val blocks = groups.mapIndexed { i, g -> StatsBlockHeights(g?.name ?: "footer", if (g == null) null else 10, listOf(10, 10)) }
        val columns = stripFixedColumns(groups, blocks)
        assertEquals(listOf(listOf(0, 1), listOf(2), emptyList(), listOf(3, 4, 5)), columns.map { c -> c.map { it.block } })
    }
}
