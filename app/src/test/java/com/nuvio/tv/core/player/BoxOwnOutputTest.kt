package com.nuvio.tv.core.player

import android.view.Display
import com.nuvio.tv.core.player.DolbyVisionBaseLayerPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoxOwnOutputTest {

    private val realtek = listOf("OMX.realtek.video.dec.hevc", "c2.android.hevc.decoder")
    private val amlogic = listOf("OMX.amlogic.hevc.decoder.awesome2", "c2.android.hevc.decoder")
    private val mediatek = listOf("c2.mtk.hevc.decoder", "c2.android.hevc.decoder")
    private val empty = IntArray(0)
    private val hdr10 = intArrayOf(Display.HdrCapabilities.HDR_TYPE_HDR10)

    @Test
    fun `a Realtek box with no HDR list sets its own output`() {
        assertTrue(BoxOwnOutput.decide(realtek, empty))
    }

    @Test
    fun `a Realtek box that lists HDR keeps today's handling`() {
        assertFalse(BoxOwnOutput.decide(realtek, hdr10))
    }

    @Test
    fun `an Amlogic box with no HDR list keeps today's handling`() {
        assertFalse(BoxOwnOutput.decide(amlogic, empty))
        assertFalse(BoxOwnOutput.decide(realtek + amlogic, empty))
        assertFalse(BoxOwnOutput.decide(listOf("c2.amlogic.hevc.decoder"), empty))
    }

    @Test
    fun `any other chip with no HDR list keeps today's handling`() {
        assertFalse(BoxOwnOutput.decide(mediatek, empty))
        assertFalse(BoxOwnOutput.decide(emptyList(), empty))
    }

    @Test
    fun `an HDR list Android could not read keeps today's handling`() {
        assertFalse(BoxOwnOutput.decide(realtek, null))
    }

    @Test
    fun `the stats row names the menu size and who sets the output only on such a box`() {
        assertEquals(listOf("menu size the box reports", "box sets the output"), boxOwnOutputNotes(true))
        assertEquals(emptyList<String>(), boxOwnOutputNotes(false))
    }

    private fun autoOnEmptyList(boxSetsOwnOutput: Boolean, bridgeReady: Boolean = true) =
        DolbyVisionBaseLayerPolicy.resolveFromCapabilities(
            hdrCapsKnown = true, displayDv = false, displayHdr10 = false, displayHdr10Plus = false, displayHlg = false,
            codecSupportsDvheDtb = false, codecSupportsDvheStn = false, codecSupportsDvheSt = false,
            isAmazonFireTv = false, isSamsung = false, isXiaomi = false, bridgeReady = bridgeReady, apiLevel = 30,
            boxSetsOwnOutput = boxSetsOwnOutput
        ).decision

    @Test
    fun `Dolby Vision Profile 7 on such a box is converted to 8_1 in Auto`() {
        assertEquals(Decision.CONVERT_TO_DV81, autoOnEmptyList(boxSetsOwnOutput = BoxOwnOutput.decide(realtek, empty)))
    }

    @Test
    fun `Profile 7 on an Amlogic or other box with an empty list is still stripped`() {
        assertEquals(Decision.STRIP_AND_TONEMAP, autoOnEmptyList(boxSetsOwnOutput = BoxOwnOutput.decide(amlogic, empty)))
        assertEquals(Decision.STRIP_AND_TONEMAP, autoOnEmptyList(boxSetsOwnOutput = BoxOwnOutput.decide(mediatek, empty)))
    }

    @Test
    fun `without the conversion bridge such a box keeps today's decision`() {
        assertEquals(Decision.STRIP_AND_TONEMAP, autoOnEmptyList(boxSetsOwnOutput = true, bridgeReady = false))
    }
}
