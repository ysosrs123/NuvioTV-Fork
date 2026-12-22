package com.nuvio.tv.ui.screens.player

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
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
        tvBox: Boolean,
        manufacturer: String?,
        hdmiDeviceType: String?,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean {
        if (!tvBox || manufacturer.equals("Amazon", ignoreCase = true)) return false
        val types = hdmiDeviceType?.split(',')?.map { it.trim() }
            ?: return sdkInt < Build.VERSION_CODES.Q
        return HDMI_DEVICE_TYPE_PLAYBACK in types && HDMI_DEVICE_TYPE_TV !in types
    }

    /**
     * Media-player firmware (Zidoo, Realtek builds with their own launcher) often does not declare leanback. A phone
     * or tablet always has a touchscreen, so on Android 9 and older a device without one counts as a TV box. Some of
     * that firmware declares a touchscreen anyway; a device that tells HDMI-CEC it is a playback device is a box.
     */
    internal fun isTvBox(
        leanback: Boolean,
        uiModeTelevision: Boolean,
        televisionFeature: Boolean,
        touchscreen: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
        hdmiDeviceType: String? = null
    ): Boolean = leanback || uiModeTelevision || televisionFeature ||
        (sdkInt <= Build.VERSION_CODES.P && !touchscreen) || hdmiPlaybackOnly(hdmiDeviceType)

    private fun hdmiPlaybackOnly(hdmiDeviceType: String?): Boolean {
        val types = hdmiDeviceType?.split(',')?.map { it.trim() } ?: return false
        return HDMI_DEVICE_TYPE_PLAYBACK in types && HDMI_DEVICE_TYPE_TV !in types
    }

    @Suppress("DEPRECATION")
    fun isTvBox(context: Context): Boolean {
        val pm = context.packageManager
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return isTvBox(
            leanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
            uiModeTelevision = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION,
            televisionFeature = pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION),
            touchscreen = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN),
            hdmiDeviceType = TvArcAudioOutput.hdmiDeviceType()
        )
    }

    /** The IEC check on a speaker-named output only runs on a TV box, never on a phone or tablet. */
    internal fun probeOnSpeakerRoute(iecCheck: Boolean, tvBox: Boolean): Boolean = iecCheck && tvBox

    enum class SinkPath { BLUETOOTH_PCM, FORCE_AC3, PINNED, LIVE }

    /** Manual formats on a recognised TV box are pinned even where the box does not declare leanback. */
    internal fun sinkPath(
        bluetooth: Boolean,
        forceOptical: Boolean,
        leanback: Boolean,
        manualAdded: Set<Int>
    ): SinkPath = when {
        bluetooth -> SinkPath.BLUETOOTH_PCM
        forceOptical -> SinkPath.FORCE_AC3
        manualAdded.isNotEmpty() || leanback -> SinkPath.PINNED
        else -> SinkPath.LIVE
    }

    fun speakerLabelled(routeKey: String?): Boolean = IecOutputRoutePolicy.routeType(routeKey) == "built_in_speaker"

    /** What the Manual switches add for this start. Nothing everywhere the rule does not apply. */
    fun decide(context: Context, settings: PlayerSettings, routeKey: String?, bluetooth: Boolean): Decision {
        if (settings.surroundFormatMode != SurroundFormatMode.MANUAL) return NONE
        val probe = !bluetooth && speakerLabelled(routeKey)
        return decide(
            manualMode = true,
            bluetooth = bluetooth,
            routeKey = routeKey,
            reported = if (probe) PassthroughOutputReturn.liveEncodings(context) else emptySet(),
            tvBox = probe && isTvBox(context),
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
        tvBox: Boolean,
        manufacturer: String?,
        hdmiDeviceType: String?,
        allowAc3: Boolean,
        allowEac3: Boolean,
        allowTrueHd: Boolean,
        allowDts: Boolean,
        allowDtsHd: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Decision {
        if (!manualMode) return NONE
        val route = IecOutputRoutePolicy.routeType(routeKey)
        val skip = when {
            bluetooth -> "bluetooth"
            !speakerLabelled(routeKey) -> "route"
            reported.isNotEmpty() -> "listed"
            !tvBox -> "not_tv"
            !isPlaybackBox(tvBox, manufacturer, hdmiDeviceType, sdkInt) -> "held_tv_type"
            else -> null
        }
        if (skip != null) {
            return Decision(
                emptySet(),
                false,
                "audio_manual_formats skipped reason=$skip sdk=$sdkInt hdmiType=${hdmiDeviceType ?: "none"} " +
                    "route=$route listed=[${reported.sorted().joinToString(",")}]"
            )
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
