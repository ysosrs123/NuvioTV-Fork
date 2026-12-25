package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import com.nuvio.tv.core.player.AudioPassthroughPolicy
import com.nuvio.tv.core.player.dvmkv.DtsStreamType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class PlaybackSpeedAwareAudioSinkHbrTunnelGuardTest {

    @Test
    fun everyHbrFormat_demandsNonTunnelledVideo() {
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink())
        for (mime in HBR_MIMES) {
            assertTrue(mime, sink.hbrDemandsNonTunnelledVideo(format(mime)))
        }
    }

    @Test
    fun otherFormats_keepTheirTunnel() {
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink())
        for (mime in NON_HBR_MIMES) {
            assertFalse(mime, sink.hbrDemandsNonTunnelledVideo(format(mime)))
        }
        assertFalse(sink.hbrDemandsNonTunnelledVideo(Format.Builder().build()))
    }

    @Test
    fun stillDemandsIt_whileTheFormatIsBeingDecodedToPcm() {
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink())
        sink.setPlaybackParameters(PlaybackParameters(1.25f))
        assertTrue(sink.shouldForcePcmForFormat(format(MimeTypes.AUDIO_TRUEHD)))
        assertTrue(sink.hbrDemandsNonTunnelledVideo(format(MimeTypes.AUDIO_TRUEHD)))
    }

    @Test
    fun stillDemandsIt_whileThePolicyDeniesTheFormat() {
        val denyAll = AudioPassthroughPolicy(
            allowAc3 = false, allowEac3 = false, allowTrueHd = false, allowDts = false, allowDtsHd = false
        )
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink(), passthroughPolicy = denyAll)
        val trueHd = format(MimeTypes.AUDIO_TRUEHD)
        assertEquals(AudioSink.SINK_FORMAT_UNSUPPORTED, sink.getFormatSupport(trueHd))
        assertTrue(sink.hbrDemandsNonTunnelledVideo(trueHd))
        assertTrue(sink.setPassthroughPolicy(AudioPassthroughPolicy.ALLOW_ALL))
        assertTrue(sink.hbrDemandsNonTunnelledVideo(trueHd))
    }

    @Test
    fun iecRule_isUnchanged() {
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink())
        assertFalse(sink.demandsNonTunnelledVideo(format(MimeTypes.AUDIO_TRUEHD)))
        assertFalse(sink.demandsNonTunnelledVideo(format(MimeTypes.AUDIO_AC3)))
    }

    @Test
    fun tunnelAudioClass_isPcm_whenSpeedForcesDecode() {
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink())
        sink.setPlaybackParameters(PlaybackParameters(1.25f))
        sink.configure(format(MimeTypes.AUDIO_TRUEHD), 0, null)
        assertEquals(PlaybackSpeedAwareAudioSink.TUNNEL_AUDIO_CLASS_PCM, sink.currentTunnelAudioClass)
        assertEquals(
            PlaybackSpeedAwareAudioSink.TUNNEL_AUDIO_CLASS_PCM,
            sink.tunnelAudioClass(format(MimeTypes.AUDIO_TRUEHD))
        )
    }

    @Test
    fun tunnelAudioClass_isBitstream_whenPassthroughIsLive() {
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink())
        sink.configure(format(MimeTypes.AUDIO_AC3), 0, null)
        assertEquals(MimeTypes.AUDIO_AC3, sink.currentTunnelAudioClass)
    }

    @Test
    fun dtsExpress_isDecoded() {
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink())
        val express = dtsHd(DtsStreamType.EXPRESS)
        assertTrue(sink.isPolicyDeniedPassthrough(express))
        assertTrue(sink.shouldForcePcmForFormat(express))
        assertEquals(AudioSink.SINK_FORMAT_UNSUPPORTED, sink.getFormatSupport(express))
    }

    @Test
    fun otherDtsTypes_stayPassthrough() {
        val sink = PlaybackSpeedAwareAudioSink(sink = PlainSink())
        for (type in listOf(DtsStreamType.MASTER_AUDIO, DtsStreamType.DTS_X, DtsStreamType.HIGH_RESOLUTION)) {
            assertFalse(type.name, sink.isPolicyDeniedPassthrough(dtsHd(type)))
        }
        assertFalse(sink.isPolicyDeniedPassthrough(format(MimeTypes.AUDIO_DTS_HD)))
        assertFalse(sink.isPolicyDeniedPassthrough(format(MimeTypes.AUDIO_DTS)))
    }

    @Test
    fun dtsExpress_staysPassthrough_withoutSoftwareDecoders() {
        val sink = PlaybackSpeedAwareAudioSink(
            sink = PlainSink(),
            passthroughPolicy = AudioPassthroughPolicy(softwareDecodersAvailable = false)
        )
        assertFalse(sink.isPolicyDeniedPassthrough(dtsHd(DtsStreamType.EXPRESS)))
    }

    @Test
    fun dtsHdRefusedButDtsAllowed_goesAsTheCoreWhereTheOwnTrackTakesIt() {
        val manual = AudioPassthroughPolicy(allowDtsHd = false)
        val ma = dtsHd(DtsStreamType.MASTER_AUDIO)
        assertFalse(coreSink(manual, takesCore = true).isPolicyDeniedPassthrough(ma))
        assertTrue(coreSink(manual, takesCore = false).isPolicyDeniedPassthrough(ma))
        assertTrue(coreSink(manual.copy(allowDts = false), takesCore = true).isPolicyDeniedPassthrough(ma))
        assertTrue(coreSink(manual, takesCore = true).isPolicyDeniedPassthrough(dtsHd(DtsStreamType.EXPRESS)))
    }

    @Test
    fun tvSoundbarOnAuto_sendsTheDtsCore_andConvertsOnlyWhereTheOwnTrackCannot() {
        val auto = autoWithSoundbar(dts = true)
        val ma = dtsHd(DtsStreamType.MASTER_AUDIO)
        assertFalse(coreSink(auto.policy, takesCore = true).isPolicyDeniedPassthrough(ma))
        assertTrue(coreSink(auto.policy, takesCore = false).isPolicyDeniedPassthrough(ma))
        assertTrue(auto.transcodePreferred)
    }

    @Test
    fun tvSoundbarOnAuto_convertsDtsHdWhereTheOutputListsNoDts() {
        val auto = autoWithSoundbar(dts = false)
        assertTrue(coreSink(auto.policy, takesCore = true).isPolicyDeniedPassthrough(dtsHd(DtsStreamType.MASTER_AUDIO)))
        assertTrue(auto.transcodePreferred)
    }

    private fun autoWithSoundbar(dts: Boolean) = com.nuvio.tv.core.player.SurroundFormatResolver.resolve(
        manualMode = false, allowAc3 = true, allowEac3 = true, allowTrueHd = true, allowDts = true, allowDtsHd = true,
        manualTranscodePreferred = false, manualChannelTargetChannels = null,
        direct = com.nuvio.tv.core.player.SurroundFormatResolver.DirectSupport(
            ac3 = true, eac3 = true, trueHd = true, dts = dts, dtsHd = dts
        ),
        rawMaxPcmChannels = 8, routeIsBluetooth = false, routeIsHdmiArc = false, softwareDecodersAvailable = true,
        forceOpticalActive = false, learnedDeniedGroups = emptySet(), tvArcSoundbar = true
    )

    private fun coreSink(policy: AudioPassthroughPolicy, takesCore: Boolean) = PlaybackSpeedAwareAudioSink(
        sink = com.nuvio.tv.ui.screens.player.iec.IecPassthroughAudioSink(
            sink = PlainSink(),
            trackFactory = object : com.nuvio.tv.ui.screens.player.iec.IecAudioTrackFactory {
                override fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int):
                    com.nuvio.tv.ui.screens.player.iec.IecAudioTrack? = null
                override fun iec61937Ready(): Boolean = true
            },
            dtsHdAsCore = { takesCore },
            keepAliveThreadEnabled = false
        ),
        passthroughPolicy = policy
    )

    private fun dtsHd(type: DtsStreamType): Format = format(MimeTypes.AUDIO_DTS_HD)
        .buildUpon()
        .setMetadata(Metadata(type))
        .build()

    private fun format(mime: String): Format = Format.Builder()
        .setSampleMimeType(mime)
        .setChannelCount(6)
        .setSampleRate(48_000)
        .build()

    private class PlainSink : AudioSink {
        override fun setListener(listener: AudioSink.Listener) = Unit
        override fun supportsFormat(format: Format): Boolean = true
        override fun getFormatSupport(format: Format): Int = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
            AudioOffloadSupport.DEFAULT_UNSUPPORTED
        override fun getCurrentPositionUs(sourceEnded: Boolean): Long = 0L
        override fun getAudioTrackBufferSizeUs(): Long = C.TIME_UNSET
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) = Unit
        override fun play() = Unit
        override fun handleDiscontinuity() = Unit
        override fun handleBuffer(
            buffer: ByteBuffer,
            presentationTimeUs: Long,
            encodedAccessUnitCount: Int
        ): Boolean {
            buffer.position(buffer.limit())
            return true
        }
        override fun playToEndOfStream() = Unit
        override fun isEnded(): Boolean = false
        override fun hasPendingData(): Boolean = false
        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) = Unit
        override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
        override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) = Unit
        override fun getSkipSilenceEnabled(): Boolean = false
        override fun setAudioAttributes(audioAttributes: androidx.media3.common.AudioAttributes) = Unit
        override fun getAudioAttributes(): androidx.media3.common.AudioAttributes? = null
        override fun setAudioSessionId(audioSessionId: Int) = Unit
        override fun setAuxEffectInfo(auxEffectInfo: androidx.media3.common.AuxEffectInfo) = Unit
        override fun enableTunnelingV21() = Unit
        override fun disableTunneling() = Unit
        override fun setVolume(volume: Float) = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun reset() = Unit
        override fun release() = Unit
    }

    private companion object {
        val HBR_MIMES = listOf(
            MimeTypes.AUDIO_TRUEHD,
            MimeTypes.AUDIO_DTS_HD,
            MimeTypes.AUDIO_DTS_X,
            MimeTypes.AUDIO_DTS_EXPRESS,
            "audio/vnd.dts.hd",
            "audio/vnd.dts.uhd"
        )
        val NON_HBR_MIMES = listOf(
            MimeTypes.AUDIO_AC3,
            MimeTypes.AUDIO_E_AC3,
            MimeTypes.AUDIO_E_AC3_JOC,
            MimeTypes.AUDIO_AC4,
            MimeTypes.AUDIO_DTS,
            MimeTypes.AUDIO_AAC,
            MimeTypes.AUDIO_RAW
        )
    }
}
