package com.nuvio.tv.ui.screens.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import com.nuvio.tv.core.player.SurroundFormatResolver.DirectSupport
import com.nuvio.tv.ui.screens.player.iec.IecOutputRoutePolicy

object AudioChainProbe {

    data class ChainSnapshot(
        val direct: DirectSupport?,
        val maxPcmChannels: Int?
    ) {
        fun deniesEveryEncoding(): Boolean {
            val d = direct ?: return false
            return !d.ac3 && !d.eac3 && !d.trueHd && !d.dts && !d.dtsHd
        }
    }

    @Volatile
    private var cached: Pair<String, ChainSnapshot>? = null

    fun snapshot(context: Context, routeKey: String?): ChainSnapshot {
        if (routeKey != null) {
            cached?.let { (key, snap) -> if (key == routeKey) return snap }
        }
        val fresh = ChainSnapshot(
            direct = probeDirectSupport(context),
            maxPcmChannels = readMaxPcmChannelCount(context)
        )
        if (routeKey != null && !fresh.deniesEveryEncoding()) {
            cached = routeKey to fresh
        }
        return fresh
    }

    fun invalidate() {
        cached = null
    }

    fun probeDirectSupport(context: Context): DirectSupport? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return readHdmiPlugReport(context)
        return runCatching {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            DirectSupport(
                ac3 = probeDirect(AudioFormat.ENCODING_AC3, attributes),
                eac3 = probeDirect(AudioFormat.ENCODING_E_AC3, attributes),
                trueHd = probeDirect(AudioFormat.ENCODING_DOLBY_TRUEHD, attributes),
                dts = probeDirect(AudioFormat.ENCODING_DTS, attributes),
                dtsHd = probeDirect(AudioFormat.ENCODING_DTS_HD, attributes)
            )
        }.getOrNull()
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun readHdmiPlugReport(context: Context): DirectSupport? {
        val report = runCatching {
            context.registerReceiver(null, IntentFilter(AudioManager.ACTION_HDMI_AUDIO_PLUG))
        }.getOrNull() ?: return null
        return directSupportFromHdmiPlugReport(
            plugState = report.getIntExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, -1),
            encodings = report.getIntArrayExtra(AudioManager.EXTRA_ENCODINGS)
        )
    }

    @SuppressLint("InlinedApi")
    internal fun directSupportFromHdmiPlugReport(plugState: Int, encodings: IntArray?): DirectSupport? {
        return when {
            plugState == 0 ->
                DirectSupport(ac3 = false, eac3 = false, trueHd = false, dts = false, dtsHd = false)
            plugState != 1 || encodings == null || encodings.isEmpty() -> null
            else -> DirectSupport(
                ac3 = AudioFormat.ENCODING_AC3 in encodings,
                eac3 = AudioFormat.ENCODING_E_AC3 in encodings ||
                    AudioFormat.ENCODING_E_AC3_JOC in encodings,
                trueHd = AudioFormat.ENCODING_DOLBY_TRUEHD in encodings,
                dts = AudioFormat.ENCODING_DTS in encodings,
                dtsHd = AudioFormat.ENCODING_DTS_HD in encodings
            )
        }
    }

    private fun probeDirect(encoding: Int, attributes: AudioAttributes): Boolean {
        val format = AudioFormat.Builder()
            .setEncoding(encoding)
            .setSampleRate(48_000)
            .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1)
            .build()
        return runCatching {
            AudioTrack.isDirectPlaybackSupported(format, attributes)
        }.getOrDefault(false)
    }

    private val HDMI_OUTPUT_TYPES = setOf(
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        AudioDeviceInfo.TYPE_HDMI_EARC
    )

    /**
     * The HDMI output the box is plugged into. Some boxes also list ARC / eARC outputs with
     * fixed capabilities next to the real port; mixing those in adds formats and PCM channel
     * counts the connected TV never reported. They are used only when no HDMI port is listed.
     */
    internal fun <T> preferHdmiPort(devices: List<T>, typeOf: (T) -> Int): List<T> {
        val hdmi = devices.filter { typeOf(it) == AudioDeviceInfo.TYPE_HDMI }
        return hdmi.ifEmpty { devices.filter { typeOf(it) in HDMI_OUTPUT_TYPES } }
    }

    fun hdmiOutputDevices(audioManager: AudioManager): List<AudioDeviceInfo> =
        preferHdmiPort(audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).asList()) { it.type }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun readHdmiPlugEncodings(context: Context): IntArray? {
        val report = runCatching {
            context.registerReceiver(null, IntentFilter(AudioManager.ACTION_HDMI_AUDIO_PLUG))
        }.getOrNull() ?: return null
        if (report.getIntExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, -1) != 1) return null
        return report.getIntArrayExtra(AudioManager.EXTRA_ENCODINGS)
    }

    data class HdmiPlugSnapshot(val unplugged: Boolean, val encodings: Set<Int>?)

    /**
     * Some boxes say they play every bitstream whatever is connected, so their answer says nothing about the screen.
     * Where such a box sits on a screen that lists nothing but PCM over HDMI, the sound is decoded. A box that claims
     * only some formats, or a screen that lists one bitstream, goes by the box's answer.
     */
    internal fun screenTakesOnlyPcm(direct: DirectSupport?, routeKey: String?, plug: HdmiPlugSnapshot): Boolean =
        direct == EVERYTHING_DIRECT && IecOutputRoutePolicy.routeType(routeKey) == "hdmi" &&
            !plug.unplugged && SurroundRecheckGuard.listsOnlyPcm(plug.encodings)

    private val EVERYTHING_DIRECT =
        DirectSupport(ac3 = true, eac3 = true, trueHd = true, dts = true, dtsHd = true)
    internal val NOTHING_DIRECT =
        DirectSupport(ac3 = false, eac3 = false, trueHd = false, dts = false, dtsHd = false)

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun hdmiPlugSnapshot(context: Context): HdmiPlugSnapshot {
        val report = runCatching {
            context.registerReceiver(null, IntentFilter(AudioManager.ACTION_HDMI_AUDIO_PLUG))
        }.getOrNull()
        val state = report?.getIntExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, -1) ?: -1
        val encodings = if (state == 1) {
            report?.getIntArrayExtra(AudioManager.EXTRA_ENCODINGS)?.toSet()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val listed = state == 0 || state == 1 || run {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager == null ||
                runCatching { hdmiOutputDevices(audioManager).isNotEmpty() }.getOrDefault(true)
        }
        return HdmiPlugSnapshot(SurroundRecheckGuard.hdmiUnplugged(state, listed), encodings)
    }

    @SuppressLint("NewApi", "InlinedApi")
    fun readMaxPcmChannelCount(context: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val audioManager =
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val pcmEncodings = setOf(
            AudioFormat.ENCODING_PCM_8BIT,
            AudioFormat.ENCODING_PCM_16BIT,
            AudioFormat.ENCODING_PCM_24BIT_PACKED,
            AudioFormat.ENCODING_PCM_32BIT,
            AudioFormat.ENCODING_PCM_FLOAT
        )
        return runCatching {
            hdmiOutputDevices(audioManager)
                .flatMap { it.audioProfiles }
                .filter { it.format in pcmEncodings }
                .flatMap { profile ->
                    (profile.channelMasks.asList() + profile.channelIndexMasks.asList())
                        .map { mask -> Integer.bitCount(mask) }
                }
                .filter { it > 0 }
                .maxOrNull()
        }.getOrNull()
    }
}
