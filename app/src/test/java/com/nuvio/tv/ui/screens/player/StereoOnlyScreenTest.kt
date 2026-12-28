package com.nuvio.tv.ui.screens.player

import android.media.AudioFormat
import com.nuvio.tv.core.player.SurroundFormatResolver
import com.nuvio.tv.core.player.SurroundFormatResolver.DirectSupport
import com.nuvio.tv.ui.screens.player.AudioChainProbe.HdmiPlugSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StereoOnlyScreenTest {

    private val everything = DirectSupport(ac3 = true, eac3 = true, trueHd = true, dts = true, dtsHd = true)
    private val nothing = DirectSupport(ac3 = false, eac3 = false, trueHd = false, dts = false, dtsHd = false)
    private val stereoScreen = plug(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_IEC61937)

    private fun plug(vararg encodings: Int, unplugged: Boolean = false) =
        HdmiPlugSnapshot(unplugged, encodings.toSet().takeIf { it.isNotEmpty() })

    @Test
    fun aBoxThatClaimsEverything_onAStereoScreen_decodes() {
        assertTrue(AudioChainProbe.screenTakesOnlyPcm(everything, HDMI, stereoScreen))
    }

    @Test
    fun aBoxThatClaimsOnlySome_isBelieved() {
        listOf(
            everything.copy(dts = false, dtsHd = false),
            everything.copy(trueHd = false),
            nothing.copy(dts = true, dtsHd = true),
            nothing,
            null
        ).forEach { assertFalse("$it", AudioChainProbe.screenTakesOnlyPcm(it, HDMI, stereoScreen)) }
    }

    @Test
    fun oneListedBitstream_goesByTheBox() {
        listOf(AudioFormat.ENCODING_AC3, AudioFormat.ENCODING_DTS, AudioFormat.ENCODING_DOLBY_MAT).forEach {
            assertFalse(
                AudioChainProbe.screenTakesOnlyPcm(everything, HDMI, plug(AudioFormat.ENCODING_PCM_16BIT, it))
            )
        }
    }

    @Test
    fun noListOrNothingPluggedIn_goesByTheBox() {
        assertFalse(AudioChainProbe.screenTakesOnlyPcm(everything, HDMI, plug()))
        assertFalse(
            AudioChainProbe.screenTakesOnlyPcm(
                everything, HDMI, plug(AudioFormat.ENCODING_PCM_16BIT, unplugged = true)
            )
        )
    }

    @Test
    fun otherOutputs_areNotJudgedByTheScreen() {
        listOf("type:hdmi_arc|name:x", "type:hdmi_earc|name:x", "type:usb_device|name:x", "type:built_in_speaker", null)
            .forEach { assertFalse("$it", AudioChainProbe.screenTakesOnlyPcm(everything, it, stereoScreen)) }
    }

    @Test
    fun everyPcmKind_countsAsPcm() {
        assertTrue(
            SurroundRecheckGuard.listsOnlyPcm(
                setOf(
                    AudioFormat.ENCODING_PCM_16BIT,
                    AudioFormat.ENCODING_PCM_FLOAT,
                    AudioFormat.ENCODING_PCM_24BIT_PACKED,
                    AudioFormat.ENCODING_PCM_32BIT
                )
            )
        )
        assertFalse(SurroundRecheckGuard.listsOnlyPcm(null))
        assertFalse(SurroundRecheckGuard.listsOnlyPcm(emptySet()))
    }

    @Test
    fun theStereoScreen_getsStereoPcm_andNoDolbyDigitalMadeByArc() {
        val resolution = resolve()
        listOf("audio/ac3", "audio/eac3", "audio/eac3-joc", "audio/true-hd", "audio/vnd.dts", "audio/vnd.dts.hd")
            .forEach { assertTrue(it, resolution.policy.deniesPassthrough(it)) }
        assertFalse(resolution.transcodePreferred)
        assertFalse(resolution.surroundAacToAc3)
        assertEquals(2, resolution.inferredChannelTarget)
    }

    private fun resolve() = SurroundFormatResolver.resolve(
        manualMode = false,
        allowAc3 = true,
        allowEac3 = true,
        allowTrueHd = true,
        allowDts = true,
        allowDtsHd = true,
        manualTranscodePreferred = false,
        manualChannelTargetChannels = null,
        direct = AudioChainProbe.NOTHING_DIRECT,
        rawMaxPcmChannels = 2,
        routeIsBluetooth = false,
        routeIsHdmiArc = false,
        softwareDecodersAvailable = true,
        forceOpticalActive = false,
        learnedDeniedGroups = emptySet()
    )

    private companion object {
        const val HDMI = "type:hdmi|name:x"
    }
}
