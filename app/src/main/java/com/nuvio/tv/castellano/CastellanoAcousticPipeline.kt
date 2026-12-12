package com.nuvio.tv.castellano

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Capa forense 2 (Zero-TTFF):
 * Captura PCM desde [TeeAudioProcessor.AudioBufferSink] sin bloquear el arranque,
 * acumula 3,5-5,0 s de voz activa (Silero VAD v5) y ejecuta el clasificador dialectal
 * (Whisper INT8 vía ONNX Runtime). Si detecta prosodia/seseo latinoamericano con alta
 * confianza, conmuta a la segunda pista `spa` o dispara [onSaltoFuente].
 */
@OptIn(UnstableApi::class)
class CastellanoAcousticPipeline(
    private val player: Player,
    private val vadDetector: SileroVadDetector = NoOpSileroVadDetector,
    private val dialectClassifier: WhisperDialectClassifier = NoOpWhisperDialectClassifier,
    private val onSaltoFuente: () -> Unit = {}
) : TeeAudioProcessor.AudioBufferSink {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val active = AtomicBoolean(true)
    private val evaluating = AtomicBoolean(false)

    private var sampleRateHz: Int = 16_000
    private var channelCount: Int = 1

    // Acumulador de voz activa (máximo 5 segundos a 16 kHz mono = 80.000 muestras)
    private val maxSamples = 16_000 * 5
    private val minSamplesForInference = (16_000 * 3.5).toInt()
    private val speechBuffer = FloatArray(maxSamples)
    private var speechSampleCount = 0

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.sampleRateHz = sampleRateHz.coerceAtLeast(8_000)
        this.channelCount = channelCount.coerceAtLeast(1)
        speechSampleCount = 0
        evaluating.set(false)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (!active.get() || evaluating.get()) return
        if (!buffer.hasRemaining()) return

        // Lectura sin mutar la posición del buffer original del AudioSink
        val duplicate = buffer.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
        val totalShorts = duplicate.remaining() / 2
        if (totalShorts <= 0) return

        val step = (sampleRateHz / 16_000).coerceAtLeast(1) * channelCount
        var i = 0
        val frameSamples = FloatArray(512)
        var frameIdx = 0

        while (i < totalShorts && speechSampleCount < maxSamples) {
            val sample = duplicate.getShort(duplicate.position() + i * 2) / 32768f
            frameSamples[frameIdx++] = sample
            if (frameIdx == frameSamples.size) {
                if (vadDetector.isSpeech(frameSamples)) {
                    val toCopy = minOf(frameIdx, maxSamples - speechSampleCount)
                    System.arraycopy(frameSamples, 0, speechBuffer, speechSampleCount, toCopy)
                    speechSampleCount += toCopy
                }
                frameIdx = 0
            }
            i += step
        }

        if (speechSampleCount >= minSamplesForInference && evaluating.compareAndSet(false, true)) {
            val snapshot = speechBuffer.copyOf(speechSampleCount)
            active.set(false)
            scope.launch {
                evaluarMuestraAcustica(snapshot)
            }
        }
    }

    private fun evaluarMuestraAcustica(pcm16k: FloatArray) {
        val result = dialectClassifier.classify(pcm16k)
        Log.d(TAG, "Resultado acústico: isLatino=${result.isLatino} conf=${result.confidence}")
        if (result.isLatino && result.confidence >= CONFIDENCE_THRESHOLD) {
            conmutarOSaltar()
        }
    }

    private fun conmutarOSaltar() {
        val tracks = player.currentTracks
        val spanishTracks = mutableListOf<Pair<androidx.media3.common.Tracks.Group, Int>>()
        var currentSelectedIndex = -1

        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                if (AudioCastellano.esCodigoEspanol(fmt.language)) {
                    if (group.isTrackSelected(i)) {
                        currentSelectedIndex = spanishTracks.size
                    }
                    spanishTracks.add(group to i)
                }
            }
        }

        val nextTrack = spanishTracks.firstOrNull { pair ->
            spanishTracks.indexOf(pair) != currentSelectedIndex &&
                !AudioCastellano.esPistaLatina(pair.first.getTrackFormat(pair.second))
        }

        if (nextTrack != null) {
            val (group, index) = nextTrack
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .addOverride(TrackSelectionOverride(group.mediaTrackGroup, index))
                .build()
        } else {
            onSaltoFuente()
        }
    }

    interface SileroVadDetector {
        fun isSpeech(pcm16kFrame: FloatArray): Boolean
    }

    interface WhisperDialectClassifier {
        fun classify(pcm16k: FloatArray): DialectPrediction
    }

    data class DialectPrediction(
        val isLatino: Boolean,
        val confidence: Float
    )

    private object NoOpSileroVadDetector : SileroVadDetector {
        override fun isSpeech(pcm16kFrame: FloatArray): Boolean = false
    }

    private object NoOpWhisperDialectClassifier : WhisperDialectClassifier {
        override fun classify(pcm16k: FloatArray): DialectPrediction =
            DialectPrediction(isLatino = false, confidence = 0f)
    }

    companion object {
        private const val TAG = "CastellanoAcoustic"
        private const val CONFIDENCE_THRESHOLD = 0.85f
    }
}
