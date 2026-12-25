package com.nuvio.tv.core.player

import androidx.media3.common.MimeTypes
import com.nuvio.tv.core.player.AudioPassthroughPolicy.Group
import com.nuvio.tv.core.player.SurroundFormatResolver.DirectSupport
import com.nuvio.tv.core.player.SurroundFormatResolver.Resolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurroundFormatResolverTest {

    private val allClaimed = DirectSupport(ac3 = true, eac3 = true, trueHd = true, dts = true, dtsHd = true)
    private val nothingClaimed = DirectSupport(ac3 = false, eac3 = false, trueHd = false, dts = false, dtsHd = false)

    private fun resolve(
        manualMode: Boolean = false,
        allowAc3: Boolean = true,
        allowEac3: Boolean = true,
        allowTrueHd: Boolean = true,
        allowDts: Boolean = true,
        allowDtsHd: Boolean = true,
        manualTranscodePreferred: Boolean = false,
        manualChannelTargetChannels: Int? = null,
        direct: DirectSupport? = allClaimed,
        rawMaxPcmChannels: Int? = 8,
        routeIsBluetooth: Boolean = false,
        routeIsHdmiArc: Boolean = false,
        softwareDecodersAvailable: Boolean = true,
        forceOpticalActive: Boolean = false,
        learnedDeniedGroups: Set<Group> = emptySet(),
        tvArcSoundbar: Boolean = false,
        downmixChosen: Boolean = false
    ): Resolution = SurroundFormatResolver.resolve(
        manualMode = manualMode,
        allowAc3 = allowAc3,
        allowEac3 = allowEac3,
        allowTrueHd = allowTrueHd,
        allowDts = allowDts,
        allowDtsHd = allowDtsHd,
        manualTranscodePreferred = manualTranscodePreferred,
        manualChannelTargetChannels = manualChannelTargetChannels,
        direct = direct,
        rawMaxPcmChannels = rawMaxPcmChannels,
        routeIsBluetooth = routeIsBluetooth,
        routeIsHdmiArc = routeIsHdmiArc,
        softwareDecodersAvailable = softwareDecodersAvailable,
        forceOpticalActive = forceOpticalActive,
        learnedDeniedGroups = learnedDeniedGroups,
        tvArcSoundbar = tvArcSoundbar,
        downmixChosen = downmixChosen
    )

    @Test
    fun bluetoothRoute_isFullyInert_inBothModes() {
        assertEquals(Resolution.INERT, resolve(routeIsBluetooth = true, direct = nothingClaimed))
        assertEquals(
            Resolution.INERT,
            resolve(manualMode = true, routeIsBluetooth = true, allowDts = false, manualTranscodePreferred = true)
        )
    }

    @Test
    fun forceOptical_makesAutoInert() {
        assertEquals(Resolution.INERT, resolve(forceOpticalActive = true, direct = nothingClaimed))
    }

    @Test
    fun forceOptical_doesNotSuppressManualSwitches() {
        val r = resolve(manualMode = true, forceOpticalActive = true, allowDts = false)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
    }

    @Test
    fun auto_probeNull_deniesNothing() {
        val r = resolve(direct = null)
        assertTrue(r.policy.allowsEverything())
        assertFalse(r.transcodePreferred)
        assertNull(r.inferredChannelTarget)
    }

    @Test
    fun auto_probeNull_learnedDenialsStillApply() {
        val r = resolve(direct = null, learnedDeniedGroups = setOf(Group.DTS_HD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
    }

    @Test
    fun auto_claimedFormatsPassThrough_unclaimedAreDenied() {
        val direct = DirectSupport(ac3 = true, eac3 = true, trueHd = false, dts = false, dtsHd = false)
        val r = resolve(direct = direct)
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_AC3))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_E_AC3))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_E_AC3_JOC))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
    }

    @Test
    fun auto_learnedDenial_overridesAClaimedFormat() {
        val r = resolve(direct = allClaimed, learnedDeniedGroups = setOf(Group.TRUEHD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
    }

    @Test
    fun auto_deviceOnlyDecoders_denyNothing() {
        val r = resolve(direct = nothingClaimed, softwareDecodersAvailable = false)
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertFalse(r.transcodePreferred)
        assertNull(r.inferredChannelTarget)
    }

    @Test
    fun dtsCoreKeep_dtsHdUnclaimedWithDtsClaimed_staysAllowed_onTwoChannelChain() {
        val direct = allClaimed.copy(dtsHd = false)
        val r = resolve(direct = direct, rawMaxPcmChannels = 2)
        assertFalse("core-keep: DTS-HD must stay allowed", r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
    }

    @Test
    fun dtsCoreKeep_staysAllowed_whenPcmCountUnreadable() {
        val direct = allClaimed.copy(dtsHd = false)
        val r = resolve(direct = direct, rawMaxPcmChannels = null)
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
    }

    @Test
    fun dtsCoreKeep_yieldsToLosslessDecode_onProvenMultichannelChain() {
        val direct = allClaimed.copy(dtsHd = false)
        val r = resolve(direct = direct, rawMaxPcmChannels = 6)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
    }

    @Test
    fun dtsHdUnclaimed_withDtsAlsoUnclaimed_isDeniedOutright() {
        val direct = allClaimed.copy(dts = false, dtsHd = false)
        val r = resolve(direct = direct, rawMaxPcmChannels = 2)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
    }

    @Test
    fun deniedHandling_multichannelPcmChain_prefersLosslessDecode() {
        val r = resolve(direct = allClaimed.copy(trueHd = false), rawMaxPcmChannels = 6)
        assertFalse(r.transcodePreferred)
    }

    @Test
    fun deniedHandling_twoChannelChain_prefersAc3Transcode_whenAc3Claimed() {
        val r = resolve(direct = allClaimed.copy(trueHd = false, dtsHd = false, dts = false), rawMaxPcmChannels = 2)
        assertTrue(r.transcodePreferred)
    }

    @Test
    fun deniedHandling_twoChannelChain_fallsBackToDecode_whenAc3Unclaimed() {
        val direct = DirectSupport(ac3 = false, eac3 = true, trueHd = false, dts = false, dtsHd = false)
        val r = resolve(direct = direct, rawMaxPcmChannels = 2)
        assertFalse(r.transcodePreferred)
    }

    @Test
    fun deniedHandling_arcRouteWithUnreadablePcm_infersTwoChannel_andPrefersTranscode() {
        val r = resolve(
            direct = allClaimed.copy(trueHd = false),
            rawMaxPcmChannels = null,
            routeIsHdmiArc = true
        )
        assertTrue(r.transcodePreferred)
    }

    @Test
    fun deniedHandling_unreadablePcmOffArc_staysConservativeDecode() {
        val r = resolve(direct = allClaimed.copy(trueHd = false), rawMaxPcmChannels = null)
        assertFalse(r.transcodePreferred)
    }

    @Test
    fun deniedHandling_nothingDenied_neverPrefersTranscode() {
        val r = resolve(direct = allClaimed, rawMaxPcmChannels = 2)
        assertFalse(r.transcodePreferred)
    }

    @Test
    fun deniedHandling_manualMode_passesTheUserChoiceThrough() {
        val on = resolve(manualMode = true, allowDts = false, manualTranscodePreferred = true)
        val off = resolve(manualMode = true, allowDts = false, manualTranscodePreferred = false)
        assertTrue(on.transcodePreferred)
        assertFalse(off.transcodePreferred)
    }

    @Test
    fun deniedHandling_manualChoiceIsMoot_whenNothingIsDenied() {
        val r = resolve(manualMode = true, manualTranscodePreferred = true)
        assertFalse(r.transcodePreferred)
    }

    @Test
    fun channelTarget_snapsToProvenTiersOnly() {
        val denied = allClaimed.copy(trueHd = false)
        assertEquals(8, resolve(direct = denied, rawMaxPcmChannels = 8).inferredChannelTarget)
        assertEquals(6, resolve(direct = denied, rawMaxPcmChannels = 7).inferredChannelTarget)
        assertEquals(6, resolve(direct = denied, rawMaxPcmChannels = 6).inferredChannelTarget)
        assertEquals(2, resolve(direct = denied, rawMaxPcmChannels = 5).inferredChannelTarget)
        assertEquals(2, resolve(direct = denied, rawMaxPcmChannels = 4).inferredChannelTarget)
        assertEquals(2, resolve(direct = denied, rawMaxPcmChannels = 3).inferredChannelTarget)
        assertEquals(2, resolve(direct = denied, rawMaxPcmChannels = 2).inferredChannelTarget)
    }

    @Test
    fun channelTarget_nothingDenied_leavesSettingsUntouched() {
        assertNull(resolve(direct = allClaimed, rawMaxPcmChannels = 6).inferredChannelTarget)
    }

    @Test
    fun routeKey_isArcOnlyForTheArcType() {
        assertTrue(SurroundFormatResolver.routeKeyIsHdmiArc("type:hdmi_arc|name:soundbar"))
        assertTrue(SurroundFormatResolver.routeKeyIsHdmiArc("type:hdmi_arc"))
        assertFalse(SurroundFormatResolver.routeKeyIsHdmiArc("type:hdmi_earc|name:soundbar"))
        assertFalse(SurroundFormatResolver.routeKeyIsHdmiArc("type:hdmi_earc"))
        assertFalse(SurroundFormatResolver.routeKeyIsHdmiArc("type:hdmi|name:tv"))
        assertFalse(SurroundFormatResolver.routeKeyIsHdmiArc("type:hdmi_arc_extra|name:x"))
        assertFalse(SurroundFormatResolver.routeKeyIsHdmiArc(null))
        assertFalse(SurroundFormatResolver.routeKeyIsHdmiArc("hdmi_arc"))
    }

    @Test
    fun earcRoute_withUnreadablePcm_doesNotInferStereoOrAc3() {
        val earc = SurroundFormatResolver.routeKeyIsHdmiArc("type:hdmi_earc|name:living_room")
        val r = resolve(
            direct = allClaimed.copy(trueHd = false, dtsHd = false),
            rawMaxPcmChannels = null,
            routeIsHdmiArc = earc
        )
        assertFalse(r.transcodePreferred)
        assertNull(r.inferredChannelTarget)
    }

    @Test
    fun arcRouteKey_withUnreadablePcm_stillInfersStereoAndAc3() {
        val arc = SurroundFormatResolver.routeKeyIsHdmiArc("type:hdmi_arc|name:soundbar")
        val r = resolve(
            direct = allClaimed.copy(trueHd = false, dtsHd = false),
            rawMaxPcmChannels = null,
            routeIsHdmiArc = arc
        )
        assertTrue(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun measuredChannels_winOnEarcEvenWhenTheRouteIsNotArc() {
        val denied = allClaimed.copy(trueHd = false)
        val stereo = resolve(direct = denied, rawMaxPcmChannels = 2, routeIsHdmiArc = false)
        assertTrue(stereo.transcodePreferred)
        assertEquals(2, stereo.inferredChannelTarget)
        val sevenOne = resolve(direct = denied, rawMaxPcmChannels = 8, routeIsHdmiArc = false)
        assertFalse(sevenOne.transcodePreferred)
        assertEquals(8, sevenOne.inferredChannelTarget)
    }

    @Test
    fun arcRoute_capsPcmToStereoAndDeniesLossless_evenWhenTheHalClaimsMultichannel() {
        val r = resolve(
            direct = allClaimed.copy(trueHd = false),
            rawMaxPcmChannels = 8,
            routeIsHdmiArc = true
        )
        assertTrue(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_E_AC3))
    }

    @Test
    fun tvRunningNuvioOverArc_reportFromTheUser_convertsInsteadOfSixChannelPcm() {
        val r = resolve(direct = tvReportOverArc, rawMaxPcmChannels = 6, routeIsHdmiArc = true)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_AC3))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_E_AC3))
        assertTrue(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun earcRoute_isNotTreatedAsArc() {
        val r = resolve(direct = allClaimed, rawMaxPcmChannels = 8, routeIsHdmiArc = false)
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertFalse(r.transcodePreferred)
        assertEquals(null, r.inferredChannelTarget)
    }

    @Test
    fun channelTarget_arcRouteWithUnreadablePcm_infersStereo() {
        val r = resolve(direct = allClaimed.copy(trueHd = false), rawMaxPcmChannels = null, routeIsHdmiArc = true)
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun channelTarget_unreadablePcmOffArc_leavesSettingsUntouched() {
        val r = resolve(direct = allClaimed.copy(trueHd = false), rawMaxPcmChannels = null)
        assertNull(r.inferredChannelTarget)
    }

    @Test
    fun channelTarget_explicitManualValue_winsInBothModes() {
        assertEquals(
            3,
            resolve(manualMode = true, allowDts = false, manualChannelTargetChannels = 3).inferredChannelTarget
        )
        assertEquals(
            6,
            resolve(direct = allClaimed.copy(trueHd = false), manualChannelTargetChannels = 6).inferredChannelTarget
        )
    }

    @Test
    fun channelTarget_manualModeWithAutoTarget_stillInfersFromTheSink() {
        val r = resolve(manualMode = true, allowTrueHd = false, rawMaxPcmChannels = 6)
        assertEquals(6, r.inferredChannelTarget)
    }

    @Test
    fun channelTarget_stereoTarget_disablesTranscodingInManualMode() {
        val r = resolve(
            manualMode = true,
            allowTrueHd = false,
            manualTranscodePreferred = true,
            manualChannelTargetChannels = 2
        )
        assertFalse(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
    }

    @Test
    fun channelTarget_stereoTarget_decodesToPcmInAuto_onAnAc3CapableStereoChain() {
        val denied = allClaimed.copy(trueHd = false, dtsHd = false, dts = false)
        val r = resolve(direct = denied, rawMaxPcmChannels = 2, manualChannelTargetChannels = 2)
        assertFalse(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
        assertTrue(planned(r).isEmpty())
    }

    @Test
    fun channelTarget_stereoTarget_decodesToPcm_onAnArcSoundbar() {
        val r = resolve(
            direct = tvReportOverArc,
            rawMaxPcmChannels = 6,
            manualChannelTargetChannels = 2,
            tvArcSoundbar = true
        )
        assertFalse(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
        assertFalse(r.surroundAacToAc3)
    }

    @Test
    fun channelTarget_surroundTarget_keepsTheTranscode_onAStereoChain() {
        val denied = allClaimed.copy(trueHd = false, dtsHd = false, dts = false)
        val r = resolve(direct = denied, rawMaxPcmChannels = 2, manualChannelTargetChannels = 6)
        assertTrue(r.transcodePreferred)
    }

    @Test
    fun downmixChosen_stopsAutoTranscode_onAStereoChain() {
        val denied = allClaimed.copy(trueHd = false, dtsHd = false, dts = false)
        val r = resolve(direct = denied, rawMaxPcmChannels = 2, downmixChosen = true)
        assertFalse(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertTrue(planned(r).isEmpty())
    }

    @Test
    fun downmixChosen_stopsAutoTranscode_onAnArcSoundbar() {
        val r = resolve(direct = tvReportOverArc, rawMaxPcmChannels = 6, tvArcSoundbar = true, downmixChosen = true)
        assertFalse(r.transcodePreferred)
        assertFalse(r.surroundAacToAc3)
        assertEquals(2, r.inferredChannelTarget)
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_AC3))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_E_AC3))
    }

    @Test
    fun downmixChosen_stopsAutoTranscode_onAnArcRouteWithUnreadablePcm() {
        val r = resolve(
            direct = allClaimed.copy(trueHd = false),
            rawMaxPcmChannels = null,
            routeIsHdmiArc = true,
            downmixChosen = true
        )
        assertFalse(r.transcodePreferred)
    }

    @Test
    fun downmixChosen_keepsTheManualTranscodeChoice() {
        val r = resolve(
            manualMode = true,
            allowDts = false,
            manualTranscodePreferred = true,
            rawMaxPcmChannels = 2,
            downmixChosen = true
        )
        assertTrue(r.transcodePreferred)
        assertTrue(MimeTypes.AUDIO_DTS in planned(r))
    }

    @Test
    fun downmixChosen_leavesPassthroughPolicyUnchanged() {
        val denied = allClaimed.copy(trueHd = false, dtsHd = false, dts = false)
        val off = resolve(direct = denied, rawMaxPcmChannels = 2)
        val on = resolve(direct = denied, rawMaxPcmChannels = 2, downmixChosen = true)
        assertEquals(off.policy, on.policy)
        assertEquals(off.inferredChannelTarget, on.inferredChannelTarget)
    }

    private val tvReportOverArc = DirectSupport(ac3 = true, eac3 = true, trueHd = true, dts = false, dtsHd = false)

    private fun planned(r: Resolution): Set<String> = DeniedTranscodePlanner.effectiveTranscodeMimes(
        policy = r.policy,
        transcodeDeniedToAc3 = r.transcodePreferred,
        forcePassthroughActive = false
    )

    @Test
    fun tvArcSoundbar_auto_convertsDtsAndTrueHdToAc3_andDecodesToStereo() {
        val r = resolve(direct = tvReportOverArc, rawMaxPcmChannels = 6, tvArcSoundbar = true)
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_AC3))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_E_AC3))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_E_AC3_JOC))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
        assertTrue(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
        val mimes = planned(r)
        assertTrue(MimeTypes.AUDIO_TRUEHD in mimes)
        assertTrue(MimeTypes.AUDIO_DTS in mimes)
        assertTrue(MimeTypes.AUDIO_DTS_HD in mimes)
        assertFalse(MimeTypes.AUDIO_AC3 in mimes)
        assertFalse(MimeTypes.AUDIO_E_AC3 in mimes)
        assertFalse(MimeTypes.AUDIO_E_AC3_JOC in mimes)
    }

    @Test
    fun tvArcSoundbar_auto_keepsDtsCorePassthrough_whenTheProbeAllowsIt() {
        val r = resolve(direct = tvReportOverArc.copy(dts = true), rawMaxPcmChannels = 6, tvArcSoundbar = true)
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertTrue(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
        assertFalse(MimeTypes.AUDIO_DTS in planned(r))
    }

    @Test
    fun tvArcSoundbar_auto_deniesLosslessEvenWhenTheProbeClaimsIt() {
        val r = resolve(direct = allClaimed, rawMaxPcmChannels = 8, tvArcSoundbar = true)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertTrue(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_auto_sendsDtsHdAsItsCore() {
        fun core(manual: Boolean, dts: Boolean = true, dtsHd: Boolean = true, soundbar: Boolean = true, decoders: Boolean = true) =
            SurroundFormatResolver.dtsHdAsCoreByChoice(manual, dts, dtsHd, soundbar, decoders)
        assertTrue(core(manual = false))
        assertFalse(core(manual = false, soundbar = false))
        assertFalse(core(manual = false, decoders = false))
        assertTrue(core(manual = true, dtsHd = false, soundbar = false))
        assertFalse(core(manual = true))
        assertFalse(core(manual = true, dts = false, dtsHd = false))
    }

    @Test
    fun tvArcSoundbar_auto_decodesWhenAc3IsNotClaimed() {
        val direct = DirectSupport(ac3 = false, eac3 = false, trueHd = true, dts = false, dtsHd = false)
        val r = resolve(direct = direct, rawMaxPcmChannels = 6, tvArcSoundbar = true)
        assertFalse(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_auto_manualChannelTargetStillWins() {
        val r = resolve(
            direct = tvReportOverArc,
            rawMaxPcmChannels = 6,
            manualChannelTargetChannels = 6,
            tvArcSoundbar = true
        )
        assertTrue(r.transcodePreferred)
        assertEquals(6, r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_auto_probeNull_deniesOnlyLossless() {
        val r = resolve(direct = null, rawMaxPcmChannels = 6, tvArcSoundbar = true)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_AC3))
        assertTrue(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_off_auto_matchesTodaysDecisions() {
        val r = resolve(direct = tvReportOverArc, rawMaxPcmChannels = 6)
        assertFalse(r.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS_HD))
        assertFalse(r.transcodePreferred)
        assertEquals(6, r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_manual_sendsDeniedDtsAsAc3_insteadOfMultichannelPcm() {
        val r = resolve(manualMode = true, allowDts = false, direct = tvReportOverArc, rawMaxPcmChannels = 8, tvArcSoundbar = true)
        assertTrue(r.policy.deniesPassthrough(MimeTypes.AUDIO_DTS))
        assertTrue(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
        assertTrue(MimeTypes.AUDIO_DTS in planned(r))
    }

    @Test
    fun tvArcSoundbar_manual_keepsTheViewersPassthroughList() {
        for (direct in listOf(null, allClaimed, nothingClaimed, tvReportOverArc)) {
            val off = resolve(manualMode = true, allowTrueHd = true, allowDts = false, direct = direct)
            val on = resolve(manualMode = true, allowTrueHd = true, allowDts = false, direct = direct, tvArcSoundbar = true)
            assertEquals(off.policy, on.policy)
            assertFalse(on.policy.deniesPassthrough(MimeTypes.AUDIO_TRUEHD))
        }
    }

    @Test
    fun tvArcSoundbar_manual_decodesToStereo_whenAc3IsNotAllowed() {
        val r = resolve(manualMode = true, allowAc3 = false, allowDts = false, rawMaxPcmChannels = 8, tvArcSoundbar = true)
        assertFalse(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_manual_leavesChannelsAlone_whenNothingIsDenied() {
        val r = resolve(manualMode = true, rawMaxPcmChannels = 8, tvArcSoundbar = true)
        assertFalse(r.transcodePreferred)
        assertNull(r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_manual_downmixChosen_decodesToStereoInsteadOfAc3() {
        val r = resolve(manualMode = true, allowDts = false, rawMaxPcmChannels = 8, tvArcSoundbar = true, downmixChosen = true)
        assertFalse(r.transcodePreferred)
        assertFalse(r.surroundAacToAc3)
        assertFalse(MimeTypes.AUDIO_DTS in planned(r))
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_manual_stereoChannelTarget_decodesToStereoInsteadOfAc3() {
        val r = resolve(manualMode = true, allowDts = false, manualChannelTargetChannels = 2, tvArcSoundbar = true)
        assertFalse(r.transcodePreferred)
        assertEquals(2, r.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_manual_channelTargetStillWins() {
        val r = resolve(manualMode = true, allowDts = false, manualChannelTargetChannels = 6, tvArcSoundbar = true)
        assertTrue(r.transcodePreferred)
        assertEquals(6, r.inferredChannelTarget)
    }

    @Test
    fun manual_withoutTheTick_ignoresAnArcRoute() {
        for (direct in listOf(null, allClaimed, tvReportOverArc)) for (maxPcm in listOf(null, 2, 6, 8)) {
            for (transcode in listOf(false, true)) {
                val plain = resolve(
                    manualMode = true, allowDts = false, direct = direct, rawMaxPcmChannels = maxPcm,
                    manualTranscodePreferred = transcode
                )
                val arc = resolve(
                    manualMode = true, allowDts = false, direct = direct, rawMaxPcmChannels = maxPcm,
                    manualTranscodePreferred = transcode, routeIsHdmiArc = true
                )
                if (maxPcm != null) {
                    assertEquals(plain, arc)
                } else {
                    // Without a reported PCM limit an ARC route still infers a stereo target, as before.
                    assertEquals(plain.copy(inferredChannelTarget = null), arc.copy(inferredChannelTarget = null))
                }
            }
        }
        val untouched = resolve(manualMode = true, direct = tvReportOverArc, rawMaxPcmChannels = 6)
        assertNull(untouched.inferredChannelTarget)
    }

    @Test
    fun tvArcSoundbar_bluetoothAndForceOptical_stayInert() {
        assertEquals(Resolution.INERT, resolve(routeIsBluetooth = true, tvArcSoundbar = true))
        assertEquals(Resolution.INERT, resolve(forceOpticalActive = true, tvArcSoundbar = true))
    }
}
