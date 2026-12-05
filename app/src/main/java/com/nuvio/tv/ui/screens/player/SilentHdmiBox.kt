package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.SurroundFormatMode
import com.nuvio.tv.ui.screens.player.iec.IecOutputRoutePolicy

/**
 * Some HDMI boxes (Zidoo Z9S on Android 7) name their only output a built-in speaker and list no bitstream
 * formats at all, so Dolby Digital always decodes. In Manual mode, on a box that tells HDMI-CEC it is a playback
 * device and not a TV (or, on Android 9 and older, gives no HDMI-CEC type at all), with nothing listed: the switches
 * that are on count as taken by the output, and the IEC check may run on that output (it opens the output without
 * sending sound; a receiver can still re-lock). Automatic mode,
 * an output that lists any format, TVs, tablets and Fire TV (whose speaker route means HDMI sound is off) stay as
 * they are. A refused format then ends in PCM through the audio init recovery.
 */
@OptIn(UnstableApi::class)
internal object SilentHdmiBox {
    private const val HDMI_DEVICE_TYPE_TV = "0"
    private const val HDMI_DEVICE_TYPE_PLAYBACK = "4"

    data class Decision(val added: Set<Int>, val probeIec: Boolean, val line: String?)

    private val NONE = Decision(emptySet(), false, null)

    /**
     * A box with no HDMI-CEC type at all (Android 9 and older firmware that drives HDMI through its own HAL) counts as
     * a box: there Android cannot tell Arc what the receiver takes, and the viewer switched the formats on in Manual.
     */
    internal fun isPlaybackBox(
        leanback: Boolean,
        manufacturer: String?,
        hdmiDeviceType: String?,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean {
        if (!leanback || manufacturer.equals("Amazon", ignoreCase = true)) return false
        val types = hdmiDeviceType?.split(',')?.map { it.trim() }
            ?: return sdkInt < Build.VERSION_CODES.Q
        return HDMI_DEVICE_TYPE_PLAYBACK in types && HDMI_DEVICE_TYPE_TV !in types
    }

    fun speakerLabelled(routeKey: String?): Boolean = IecOutputRoutePolicy.routeType(routeKey) == "built_in_speaker"

    /** What the Manual switches add for this start. Nothing everywhere the rule does not apply. */
    fun decide(context: Context, settings: PlayerSettings, routeKey: String?, bluetooth: Boolean): Decision {
        if (bluetooth || settings.surroundFormatMode != SurroundFormatMode.MANUAL || !speakerLabelled(routeKey)) {
            return NONE
        }
        return decide(
            manualMode = true,
            bluetooth = false,
            routeKey = routeKey,
            reported = PassthroughOutputReturn.liveEncodings(context),
            leanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
            manufacturer = Build.MANUFACTURER,
            hdmiDeviceType = TvArcAudioOutput.hdmiDeviceType(),
            allowAc3 = settings.allowAc3Passthrough,
            allowEac3 = settings.allowEac3Passthrough,
            allowTrueHd = settings.allowTruehdPassthrough,
            allowDts = settings.allowDtsPassthrough,
            allowDtsHd = settings.allowDtshdPassthrough
        )
    }

    internal fun decide(
        manualMode: Boolean,
        bluetooth: Boolean,
        routeKey: String?,
        reported: Set<Int>,
        leanback: Boolean,
        manufacturer: String?,
        hdmiDeviceType: String?,
        allowAc3: Boolean,
        allowEac3: Boolean,
        allowTrueHd: Boolean,
        allowDts: Boolean,
        allowDtsHd: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Decision {
        if (!manualMode || bluetooth || !speakerLabelled(routeKey) || reported.isNotEmpty() || !leanback) return NONE
        val box = isPlaybackBox(leanback, manufacturer, hdmiDeviceType, sdkInt)
        val route = IecOutputRoutePolicy.routeType(routeKey)
        if (!box) {
            return Decision(emptySet(), false, "audio_manual_formats held hdmiType=${hdmiDeviceType ?: "none"} route=$route")
        }
        val added = manualEncodings(allowAc3, allowEac3, allowDts, allowDtsHd, reported, playbackBox = true, sdkInt = sdkInt)
        val probeIec = allowTrueHd || allowDtsHd
        val line = "audio_manual_formats added=${added.sorted().joinToString(",")} iecCheck=$probeIec " +
            "hdmiType=${hdmiDeviceType ?: "none"} route=$route"
        return Decision(added, probeIec, line)
    }

    internal fun manualEncodings(
        allowAc3: Boolean,
        allowEac3: Boolean,
        allowDts: Boolean,
        allowDtsHd: Boolean,
        reported: Set<Int>,
        playbackBox: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Set<Int> {
        if (!playbackBox || reported.isNotEmpty()) return emptySet()
        val out = linkedSetOf<Int>()
        if (allowAc3) out += C.ENCODING_AC3
        if (allowEac3) {
            out += C.ENCODING_E_AC3
            // An AudioTrack can only open E-AC-3 JOC from Android 9; listing it below that makes Media3 pick it
            // for an Atmos track and the open fails, where plain E-AC-3 would have played.
            if (sdkInt >= Build.VERSION_CODES.P) out += C.ENCODING_E_AC3_JOC
        }
        if (allowDts || allowDtsHd) out += C.ENCODING_DTS
        if (allowDtsHd) out += C.ENCODING_DTS_HD
        return out
    }

    fun widen(capabilities: AudioCapabilities, added: Set<Int>): AudioCapabilities {
        if (added.isEmpty()) return capabilities
        return AudioCapabilities(
            widenedEncodings(PassthroughOutputReturn.encodingsOf(capabilities), added),
            widenedChannels(capabilities.maxChannelCount)
        )
    }

    internal fun widenedEncodings(listed: Set<Int>, added: Set<Int>): IntArray =
        (linkedSetOf(C.ENCODING_PCM_16BIT) + listed + added).toIntArray()

    internal fun widenedChannels(listed: Int): Int = maxOf(listed, 8)
}
