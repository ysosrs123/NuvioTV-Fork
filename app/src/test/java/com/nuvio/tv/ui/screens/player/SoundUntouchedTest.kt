package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.nuvio.tv.data.local.NightModeLevel
import com.nuvio.tv.data.local.PlayerSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Random

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class SoundUntouchedTest {

    private val chunkFrames = intArrayOf(4_096, 1, 777)

    private val encodings = intArrayOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)

    private fun format(channels: Int, encoding: Int = C.ENCODING_PCM_16BIT) =
        AudioProcessor.AudioFormat(SAMPLE_RATE, channels, encoding)

    private fun sampleBytes(encoding: Int) = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2

    private fun pcm(channels: Int, encoding: Int, seconds: Int = 1): ByteArray =
        if (encoding == C.ENCODING_PCM_FLOAT) pcmFloat(channels, seconds) else pcm16(channels, seconds)

    private fun pcmFloat(channels: Int, seconds: Int = 1): ByteArray {
        val random = Random(SEED + 31 * channels)
        val edges = floatArrayOf(0f, 1f, -1f, 1.5f, -1.5f, Float.MIN_VALUE)
        val samples = SAMPLE_RATE * channels * seconds
        val buffer = ByteBuffer.allocate(samples * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until samples) {
            buffer.putFloat(if (i < edges.size * channels) edges[i / channels] else random.nextFloat() * 2f - 1f)
        }
        return buffer.array()
    }

    private fun pcm16(channels: Int, seconds: Int = 1): ByteArray {
        val random = Random(SEED + channels)
        val edges = shortArrayOf(0, Short.MAX_VALUE, Short.MIN_VALUE, -1, 1)
        val samples = SAMPLE_RATE * channels * seconds
        val buffer = ByteBuffer.allocate(samples * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until samples) {
            val value = if (i < edges.size * channels) edges[i / channels] else (random.nextInt(65_536) - 32_768).toShort()
            buffer.putShort(value)
        }
        return buffer.array()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun direct(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): ByteBuffer =
        ByteBuffer.allocateDirect(length).order(ByteOrder.nativeOrder()).apply {
            put(bytes, offset, length)
            flip()
        }

    private fun AudioProcessor.drainTo(sink: ByteArrayOutputStream) {
        while (true) {
            val out = getOutput()
            if (!out.hasRemaining()) return
            val copy = ByteArray(out.remaining())
            out.get(copy)
            sink.write(copy)
        }
    }

    private fun AudioProcessor.feed(bytes: ByteArray): ByteArray {
        val sink = ByteArrayOutputStream()
        if (bytes.isEmpty()) return bytes
        val input = direct(bytes)
        var guard = 0
        while (input.hasRemaining()) {
            queueInput(input)
            drainTo(sink)
            assertTrue("input not consumed", ++guard < 1_000)
        }
        return sink.toByteArray()
    }

    private fun AudioProcessor.finish(tail: ByteArray): ByteArray {
        val sink = ByteArrayOutputStream()
        sink.write(feed(tail))
        queueEndOfStream()
        drainTo(sink)
        assertTrue(isEnded())
        return sink.toByteArray()
    }

    /** Sends [input] through [stages] in uneven chunks, the way the sink hands buffers on, then ends the stream. */
    private fun runThrough(
        stages: List<AudioProcessor>,
        input: ByteArray,
        channels: Int,
        encoding: Int = C.ENCODING_PCM_16BIT
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(feedChunked(stages, input, channels, encoding))
        var tail = ByteArray(0)
        for (stage in stages) tail = stage.finish(tail)
        out.write(tail)
        return out.toByteArray()
    }

    private fun feedChunked(stages: List<AudioProcessor>, input: ByteArray, channels: Int, encoding: Int): ByteArray {
        val frameBytes = channels * sampleBytes(encoding)
        val out = ByteArrayOutputStream()
        var position = 0
        var chunk = 0
        while (position < input.size) {
            val length = minOf(chunkFrames[chunk++ % chunkFrames.size] * frameBytes, input.size - position)
            var bytes = input.copyOfRange(position, position + length)
            for (stage in stages) bytes = stage.feed(bytes)
            out.write(bytes)
            position += length
        }
        return out.toByteArray()
    }

    /** Configures every processor in order and keeps the active ones, as Media3's processing pipeline does. */
    private fun activeStages(
        processors: List<AudioProcessor>,
        channels: Int,
        encoding: Int = C.ENCODING_PCM_16BIT
    ): List<AudioProcessor> {
        var current = format(channels, encoding)
        val active = mutableListOf<AudioProcessor>()
        for (processor in processors) {
            val output = processor.configure(current)
            processor.flush()
            if (processor.isActive()) {
                active += processor
                current = output
            }
        }
        return active
    }

    private fun gainFrom(settings: PlayerSettings) = GainAudioProcessor().apply {
        setGainDb(settings.audioAmplificationDb)
        setNightMode(settings.nightMode)
        setCenterGainDb(settings.centerMixLevelDb)
    }

    // Same order as setAudioProcessors in SubtitleOffsetRenderersFactory.buildAudioSink.
    private fun appChain(gain: GainAudioProcessor): List<AudioProcessor> = listOf(gain)

    private fun assertUntouched(input: ByteArray, output: ByteArray) {
        assertEquals(input.size, output.size)
        assertEquals(sha256(input), sha256(output))
    }

    @Test
    fun `default settings leave every sound adjustment off`() {
        val settings = PlayerSettings()
        assertEquals(AUDIO_AMPLIFICATION_MIN_DB, settings.audioAmplificationDb)
        assertEquals(NightModeLevel.OFF, settings.nightMode)
        assertEquals(DIALOGUE_BOOST_MIN_DB, settings.centerMixLevelDb)
        assertFalse(settings.downmixEnabled)
        assertFalse(settings.effectiveDownmixEnabled)
        assertFalse(settings.skipSilence)
        val state = PlayerUiState()
        assertEquals(1f, state.playbackSpeed, 0f)
        assertEquals(0, state.audioDelayMs)
        assertEquals(0, state.audioAmplificationDb)
        assertEquals(0, state.centerMixLevelDb)
    }

    @Test
    fun `with everything off each app processor drops out of the chain`() {
        for (encoding in encodings) for (channels in listOf(2, 6)) {
            for (processor in appChain(gainFrom(PlayerSettings()))) {
                processor.configure(format(channels, encoding))
                processor.flush()
                assertFalse("${processor::class.simpleName} ch=$channels enc=$encoding", processor.isActive())
            }
        }
    }

    @Test
    fun `with everything off each app processor passes samples through unchanged even when run`() {
        for (encoding in encodings) for (channels in listOf(2, 6)) {
            val input = pcm(channels, encoding)
            for (processor in appChain(gainFrom(PlayerSettings()))) {
                processor.configure(format(channels, encoding))
                processor.flush()
                assertUntouched(input, runThrough(listOf(processor), input, channels, encoding))
            }
        }
    }

    @Test
    fun `with everything off the whole app chain leaves the samples untouched`() {
        for (encoding in encodings) for (channels in listOf(2, 6)) {
            val input = pcm(channels, encoding)
            val stages = activeStages(appChain(gainFrom(PlayerSettings())), channels, encoding)
            assertTrue(stages.isEmpty())
            assertUntouched(input, runThrough(stages, input, channels, encoding))

            val forced = appChain(gainFrom(PlayerSettings())).onEach {
                it.configure(format(channels, encoding))
                it.flush()
            }
            assertUntouched(input, runThrough(forced, input, channels, encoding))
        }
    }

    @Test
    fun `an adjustment switched off during playback settles back to untouched samples`() {
        val off = PlayerSettings()
        val on = listOf(
            Triple("amplification", PlayerSettings(audioAmplificationDb = 6), 2),
            Triple("night mode", PlayerSettings(nightMode = NightModeLevel.LIGHT), 2),
            Triple("dialogue boost", PlayerSettings(centerMixLevelDb = 6), 6)
        )
        for (encoding in encodings) for ((label, settings, channels) in on) {
            val name = "$label enc=$encoding"
            val gain = gainFrom(settings)
            val stages = activeStages(appChain(gain), channels, encoding)
            assertFalse(name, stages.isEmpty())

            val before = pcm(channels, encoding)
            assertNotEquals(name, sha256(before), sha256(feedChunked(stages, before, channels, encoding)))

            gain.setGainDb(off.audioAmplificationDb)
            gain.setNightMode(off.nightMode)
            gain.setCenterGainDb(off.centerMixLevelDb)

            val after = pcm(channels, encoding, seconds = SETTLE_SECONDS + 1)
            val output = feedChunked(stages, after, channels, encoding)
            assertEquals(name, after.size, output.size)
            val lastSecond = SAMPLE_RATE * channels * sampleBytes(encoding)
            assertEquals(
                name,
                sha256(after.copyOfRange(after.size - lastSecond, after.size)),
                sha256(output.copyOfRange(output.size - lastSecond, output.size))
            )

            gain.flush()
            assertFalse(name, gain.isActive())
        }
    }

    @Test
    fun `a sound adjustment switched on does change the samples`() {
        val on = listOf(
            Triple("amplification", PlayerSettings(audioAmplificationDb = 6), 2),
            Triple("night mode", PlayerSettings(nightMode = NightModeLevel.LIGHT), 2),
            Triple("dialogue boost", PlayerSettings(centerMixLevelDb = 6), 6)
        )
        for ((label, settings, channels) in on) {
            val input = pcm16(channels)
            val stages = activeStages(appChain(gainFrom(settings)), channels)
            assertFalse(label, stages.isEmpty())
            val output = runThrough(stages, input, channels)
            assertEquals(label, input.size, output.size)
            assertNotEquals(label, sha256(input), sha256(output))
        }
    }

    @Test
    fun `the player hands the sound output the processors this test covers and no others`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val calls = File(root, "com/nuvio/tv").walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .flatMap { file -> file.readLines().filter { "setAudioProcessors(" in it }.map { it.trim() } }
            .toList()
        assertEquals(listOf(".setAudioProcessors(arrayOf(gainAudioProcessor))"), calls)
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
        const val SEED = 0x5EED_0001L
        const val SETTLE_SECONDS = 5
    }
}
