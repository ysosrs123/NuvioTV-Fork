package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HdmiTxStatusTest {
    private val am9BasicConfig = """
        display_mode in:2160p60hz
        display_mode out:2160p60hz
        attr in:422,12bit
        attr out:422,12bit
        hdr_status:SDR
        cur_VIC: 97
        format_para: name 2160p60hz frac 1
        format_para: colorspace: 422, colordepth: 12bit
        format_para: frl_rate 0, dsc_en: 0
        ******dv_vsif_info******
        type: 0, tunnel: 0, sigsdr: 1
        ll: 0 dvsig: 0
        ***drm_config_data***
        tf=1, cf=1, colormetry=0
    """.trimIndent()

    @Test fun `basic config from the AM9 gives every field`() {
        val status = HdmiTx.parseBasicConfig(am9BasicConfig)!!
        assertEquals("2160p60hz", status.mode)
        assertEquals(97, status.vic)
        assertEquals(1, status.frac)
        assertEquals("422", status.colourspace)
        assertEquals(12, status.bitDepth)
        assertEquals("SDR", status.hdrStatus)
        assertEquals(false, status.dvLowLatency)
        assertEquals(0, status.frlRate)
        assertEquals(false, status.dsc)
    }

    @Test fun `basic config with Windows line ends and odd spacing still parses`() {
        val text = am9BasicConfig.replace("\n", "\r\n").replace("cur_VIC: 97", "cur_VIC:97  ").replace("hdr_status:SDR", "hdr_status:  SDR ")
        val status = HdmiTx.parseBasicConfig(text)!!
        assertEquals(97, status.vic)
        assertEquals("SDR", status.hdrStatus)
        assertEquals("2160p60hz", status.mode)
        assertEquals(12, status.bitDepth)
    }

    @Test fun `basic config falls back to format lines when attr and mode lines are missing`() {
        val text = am9BasicConfig.lines().filterNot { it.startsWith("attr") || it.startsWith("display_mode") }.joinToString("\n")
        val status = HdmiTx.parseBasicConfig(text)!!
        assertEquals("2160p60hz", status.mode)
        assertEquals("422", status.colourspace)
        assertEquals(12, status.bitDepth)
    }

    @Test fun `low latency Dolby Vision flag is read from the VSIF block`() {
        val text = am9BasicConfig.replace("ll: 0 dvsig: 0", "ll: 1 dvsig: 1").replace("hdr_status:SDR", "hdr_status:DolbyVision-Lowlatency")
        val status = HdmiTx.parseBasicConfig(text)!!
        assertEquals(true, status.dvLowLatency)
        assertEquals("DV LL YCbCr 4:2:2 12-bit", HdmiTx.panelText(status))
    }

    @Test fun `no VSIF block leaves the low latency flag unknown`() {
        val text = am9BasicConfig.lines().takeWhile { !it.contains("dv_vsif_info") }.joinToString("\n")
        assertNull(HdmiTx.parseBasicConfig(text)!!.dvLowLatency)
    }

    @Test fun `basic config with vic 0 means no output`() {
        val text = am9BasicConfig.replace("cur_VIC: 97", "cur_VIC: 0")
        assertNull(HdmiTx.parseBasicConfig(text))
        assertTrue(HdmiTx.outputOff(text))
        assertFalse(HdmiTx.outputOff(am9BasicConfig))
    }

    @Test fun `attr forms seen on Amlogic`() {
        assertEquals(HdmiTxStatus(colourspace = "422", bitDepth = 12), HdmiTx.parseAttr("422,12bit\n"))
        assertEquals(HdmiTxStatus(colourspace = "420", bitDepth = 10), HdmiTx.parseAttr("420,10bit"))
        assertEquals(HdmiTxStatus(colourspace = "444", bitDepth = 8), HdmiTx.parseAttr(" 444,8bit\r\n"))
        assertEquals(HdmiTxStatus(colourspace = "rgb", bitDepth = 8), HdmiTx.parseAttr("rgb,8bit"))
    }

    @Test fun `legacy config keeps the old reading`() {
        val text = "VIC: 16\nColourspace: YUV422\nColour depth: 12-bit\n"
        assertEquals(HdmiTxStatus(vic = 16, colourspace = "422", bitDepth = 12), HdmiTx.parseLegacyConfig(text))
        assertEquals(
            HdmiTxStatus(vic = 97, colourspace = "rgb", bitDepth = 8),
            HdmiTx.parseLegacyConfig("VIC: 97\r\nColourspace: RGB\r\nColour depth: 8-bit\r\n")
        )
        assertNull(HdmiTx.parseLegacyConfig("VIC: 0\nColourspace: RGB\nColour depth: 8-bit\n"))
    }

    @Test fun `empty and junk input give null and never throw`() {
        listOf(null, "", "   ", "\n\n", "hello world", "\u0000\u0001\u0002", "cur_VIC: abc", ",,,,").forEach { input ->
            assertNull(input, HdmiTx.parseBasicConfig(input))
            assertNull(input, HdmiTx.parseAttr(input))
            assertNull(input, HdmiTx.parseLegacyConfig(input))
        }
    }

    @Test fun `panel text for the AM9 sample keeps the stats format`() {
        val status = HdmiTx.parseBasicConfig(am9BasicConfig)
        assertEquals("SDR YCbCr 4:2:2 12-bit", HdmiTx.panelText(status))
        assertEquals("DV std RGB 8-bit", HdmiTx.panelText(HdmiTxStatus(colourspace = "rgb", bitDepth = 8, hdrStatus = "DolbyVision-Std")))
        assertEquals("HDR10 YCbCr 4:2:0 10-bit", HdmiTx.panelText(HdmiTxStatus(colourspace = "420", bitDepth = 10, hdrStatus = "HDR10-GAMMA_ST2084")))
        assertNull(HdmiTx.panelText(null))
    }

    @Test fun `the HDR status node replaces a run-together word from basic config`() {
        val basic = am9BasicConfig.replace("hdr_status:SDR", "hdr_status:DolbyVision-LowlatencySDR")
        val nodes = mapOf(HdmiTx.BASIC_CONFIG to basic, HdmiTx.HDR_STATUS to "DolbyVision-Lowlatency\n")
        val reading = HdmiTx.resolve { nodes[it] }
        assertEquals(HdmiTx.BASIC_CONFIG, reading.source)
        assertEquals("DolbyVision-Lowlatency", reading.status?.hdrStatus)
        assertEquals("DolbyVision-LowlatencySDR", HdmiTx.resolve { if (it == HdmiTx.BASIC_CONFIG) basic else null }.status?.hdrStatus)
    }

    @Test fun `basic config is preferred and the older nodes are only read when it fails`() {
        val read = mutableListOf<String>()
        val first = HdmiTx.resolve { name -> read += name; if (name == HdmiTx.BASIC_CONFIG) am9BasicConfig else null }
        assertEquals(HdmiTx.BASIC_CONFIG, first.source)
        assertEquals(listOf(HdmiTx.BASIC_CONFIG, HdmiTx.HDR_STATUS), read)
        assertEquals("SDR", first.status?.hdrStatus)

        val nodes = mapOf(HdmiTx.ATTR to "422,12bit", HdmiTx.HDR_STATUS to "SDR\n")
        val attr = HdmiTx.resolve { nodes[it] }
        assertEquals(HdmiTx.ATTR, attr.source)
        assertEquals("SDR YCbCr 4:2:2 12-bit", HdmiTx.panelText(attr.status))

        val legacy = HdmiTx.resolve { name ->
            when (name) {
                HdmiTx.CONFIG -> "VIC: 97\nColourspace: YUV420\nColour depth: 10-bit"
                HdmiTx.HDR_STATUS -> "HDR10-GAMMA_ST2084"
                else -> null
            }
        }
        assertEquals(HdmiTx.CONFIG, legacy.source)
        assertEquals("HDR10 YCbCr 4:2:0 10-bit", HdmiTx.panelText(legacy.status))
    }

    @Test fun `recorder line is short and says when nothing could be read`() {
        assertEquals(
            "mode=2160p60hz cs=422 depth=12 hdr=SDR dvLL=false src=hdmitx_basic_config",
            HdmiTx.eventDetail(HdmiTx.resolve { if (it == HdmiTx.BASIC_CONFIG) am9BasicConfig else null })
        )
        assertEquals("unreadable", HdmiTx.eventDetail(HdmiTx.resolve { null }))
        assertEquals(
            "off src=hdmitx_basic_config",
            HdmiTx.eventDetail(HdmiTx.resolve { if (it == HdmiTx.BASIC_CONFIG) am9BasicConfig.replace("cur_VIC: 97", "cur_VIC: 0") else null })
        )
        assertEquals("unparsed src=attr", HdmiTx.eventDetail(HdmiTx.resolve { if (it == HdmiTx.ATTR) "junk" else null }))
    }
}
