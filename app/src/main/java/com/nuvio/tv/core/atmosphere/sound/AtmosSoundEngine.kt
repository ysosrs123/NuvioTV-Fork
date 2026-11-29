package com.nuvio.tv.core.atmosphere.sound

import android.content.Context
import android.media.AudioManager
import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.media3.extractor.OpusUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

/** Ogg Opus to PCM: Media3 reads the Ogg, Android's own Opus decoder (there since Android 5) does the rest. */
internal object AtmosSoundDecoder {
    private const val TAG = "AtmosphereSound"
    private const val STEP_US = 10_000L
    private const val LIMIT_MS = 15_000L

    fun decode(assets: AssetManager, path: String, makeRoom: (Long) -> Unit = {}): AtmosPcm? = runCatching {
        val file = assets.open(path).use { it.readBytes() }
        val info = OggOpusInfo.read(file) ?: return@runCatching null
        makeRoom(info.frames * 4L)
        val ogg = OggOpusPackets.read(file) ?: return@runCatching null
        if (ogg.channels != 2) return@runCatching null
        val packetFrames = ogg.frames
        val pcm = ByteBuffer.allocateDirect((packetFrames + AtmosMixer.RATE / 4) * 4).order(ByteOrder.nativeOrder())
        if (!run(ogg, pcm)) return@runCatching null
        val decoded = pcm.position() / 4
        val (first, count) = OggOpusInfo.keep(decoded, packetFrames, info.preSkip, info.endGranule)
        if (count <= 0) return@runCatching null
        pcm.position(first * 4).limit((first + count) * 4)
        AtmosPcm(pcm.slice().order(ByteOrder.nativeOrder()).asShortBuffer(), count)
    }.onFailure { Log.w(TAG, "$path did not decode", it) }.getOrNull()

    private fun run(ogg: OggOpusPackets, pcm: ByteBuffer): Boolean {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, AtmosMixer.RATE, ogg.channels)
        ogg.setup.take(3).forEachIndexed { index, bytes -> format.setByteBuffer("csd-$index", ByteBuffer.wrap(bytes)) }
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + LIMIT_MS
            var next = 0
            var timeUs = 0L
            var fed = false
            while (SystemClock.elapsedRealtime() < deadline) {
                if (!fed) {
                    val slot = codec.dequeueInputBuffer(STEP_US)
                    if (slot >= 0) {
                        if (next < ogg.packets.size) {
                            val packet = ogg.packets[next++]
                            val buffer = codec.getInputBuffer(slot) ?: return false
                            buffer.clear()
                            buffer.put(packet)
                            codec.queueInputBuffer(slot, 0, packet.size, timeUs, 0)
                            timeUs += OpusUtil.getPacketDurationUs(packet)
                        } else {
                            codec.queueInputBuffer(slot, 0, 0, timeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        }
                    }
                }
                val out = codec.dequeueOutputBuffer(info, STEP_US)
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val made = codec.outputFormat
                    if (made.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != 2 || made.getInteger(MediaFormat.KEY_SAMPLE_RATE) != AtmosMixer.RATE) return false
                    if (made.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        made.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
                    ) return false
                } else if (out >= 0) {
                    val buffer = codec.getOutputBuffer(out)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset).limit(info.offset + info.size)
                        if (buffer.remaining() > pcm.remaining()) buffer.limit(buffer.position() + pcm.remaining())
                        pcm.put(buffer)
                    }
                    codec.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                }
            }
            return false
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
    }
}

/** An [AudioTrack] that is only ever written to without waiting. */
internal class AtmosTrackLine(private val track: AudioTrack) : AtmosLine {
    private var closed = false

    override fun start() = track.play()

    override fun write(data: ShortArray, offset: Int, count: Int): Int =
        runCatching { track.write(data, offset, count, AudioTrack.WRITE_NON_BLOCKING) }.getOrDefault(-1)

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching {
            track.pause()
            track.flush()
        }
        runCatching { track.release() }
    }

    companion object {
        fun open(blockFrames: Int): AtmosLine {
            val smallest = AudioTrack.getMinBufferSize(AtmosMixer.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(AtmosMixer.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(smallest, blockFrames * 4 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            return AtmosTrackLine(track)
        }
    }
}

private const val ENGINE_BLOCK_FRAMES = 960

private fun assetDecoder(context: Context): (String, (Long) -> Unit) -> AtmosPcm? {
    val assets = context.applicationContext.assets
    return { file, makeRoom -> AtmosSoundDecoder.decode(assets, "${AtmosSoundCatalog.ROOT}/$file", makeRoom) }
}

/** Something else is already playing on the media stream: another app, a cast, the tail of the intro. */
private fun musicPlaying(context: Context): () -> Boolean {
    val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    return { runCatching { audio?.isMusicActive == true }.getOrDefault(false) }
}

/** How long the engine waits on an output that misbehaves. */
class AtmosSoundPatience(
    /** An output that takes no data for this long is given up. */
    val stallMs: Long = 1_000L,
    /** Nothing is opened for this long after an output was given up. */
    val stallRestMs: Long = 10_000L,
    /** A close the sound thread was asked for is done from another thread after this long. */
    val forceMs: Long = 100L
)

/**
 * Plays the director's choices through one stereo output on the media stream. It asks for no audio focus and
 * never touches the volume; while there is nothing to hear it holds no output at all. It never waits inside the
 * output: an output that stops taking data is given up, and one that holds the sound thread is closed from outside.
 */
class AtmosSoundEngine internal constructor(
    private val decodeFile: (String, (Long) -> Unit) -> AtmosPcm?,
    opener: () -> AtmosLine?,
    private val otherSound: () -> Boolean,
    private val now: () -> Long,
    private val patience: AtmosSoundPatience = AtmosSoundPatience(),
    private val log: (String) -> Unit = { Log.i(TAG, it) }
) : AtmosSoundOutput {
    constructor(context: Context) : this(
        decodeFile = assetDecoder(context),
        opener = { AtmosTrackLine.open(ENGINE_BLOCK_FRAMES) },
        otherSound = musicPlaying(context),
        now = { SystemClock.elapsedRealtime() }
    )

    internal val store = AtmosSoundStore(CLIP_CACHE_BYTES, CLIP_CACHE_WITH_LAYERS_BYTES)
    internal val output = AtmosOutput(opener, log)
    private val playerTook: (Boolean) -> Unit = { mainThread ->
        store.yieldToPlayer()
        output.closeWithin(patience.forceMs, wait = !mainThread)
    }
    private val commands = LinkedBlockingQueue<Runnable>()
    private val wave = AtomicInteger(0)
    @Volatile private var released = false
    @Volatile private var deepAsked = false
    private var thread: Thread? = null
    private var decoder: ExecutorService? = null

    // Only touched on the sound thread.
    private val mixer = AtmosMixer()
    private val decoding = HashSet<String>()
    private var wanted: List<AtmosBed> = emptyList()
    private var wantedFade = 0f

    init {
        AtmosSoundGate.watch(playerTook)
    }

    override fun wake() {
        if (released) return
        deepAsked = false
        store.open()
        start()
        commands += Runnable { mixer.setMaster(1f, WAKE_SECONDS) }
    }

    override fun beds(beds: List<AtmosBed>, fadeSeconds: Float) {
        if (released) return
        val turn = wave.get()
        commands += Runnable {
            if (turn != wave.get()) return@Runnable
            wanted = beds
            store.layersWanted(beds.isNotEmpty())
            wantedFade = fadeSeconds
            val keep = beds.mapTo(HashSet()) { it.file }
            mixer.keepLayers(keep, fadeSeconds)
            store.keepLayers { it in keep || mixer.hasLayer(it) }
            for (bed in beds) bring(bed, fadeSeconds)
        }
    }

    private fun bring(bed: AtmosBed, fadeSeconds: Float) {
        val ready = store.layer(bed.file)
        if (ready != null) {
            mixer.layer(bed.file, ready, AtmosMixer.level(bed.gainDb), fadeSeconds, startFrame(ready))
        } else if (decoding.add(bed.file)) {
            decode(bed.file, cached = false) { pcm ->
                decoding -= bed.file
                val still = wanted.firstOrNull { it.file == bed.file }
                if (pcm != null && still != null && store.putLayer(bed.file, pcm)) {
                    mixer.layer(bed.file, pcm, AtmosMixer.level(still.gainDb), wantedFade, startFrame(pcm))
                }
            }
        }
    }

    override fun play(file: String, gainDb: Float, delayMs: Long) {
        if (released) return
        val turn = wave.get()
        val at = now() + delayMs
        decode(file, cached = true) { pcm ->
            if (pcm == null || turn != wave.get()) {
                val why = when {
                    turn != wave.get() -> "silenced before it could start"
                    AtmosSoundGate.busy -> "the gate is held (${AtmosSoundGate.holders})"
                    !store.taking -> "deep silence"
                    else -> "it did not decode"
                }
                log("$file not played, $why")
                return@decode
            }
            val wait = (at - now()).coerceAtLeast(0L)
            mixer.play(pcm, AtmosMixer.level(gainDb), (wait * AtmosMixer.RATE / 1000L).toInt())
        }
    }

    /**
     * A deep silence gives every decoded sound back at once, and the output is closed from here if the sound
     * thread has not closed it in a moment.
     */
    override fun silence(deep: Boolean) {
        wave.incrementAndGet()
        if (deep) {
            deepAsked = true
            store.close()
        }
        commands += Runnable {
            wanted = emptyList()
            store.layersWanted(false)
            mixer.setMaster(0f, if (deep) 0f else SILENCE_SECONDS)
        }
        if (deep) output.closeWithin(patience.forceMs, wait = !AtmosSoundGate.onMainThread())
    }

    /** Lets go of everything; the engine is of no use afterwards. */
    fun release() {
        if (released) return
        released = true
        silence(deep = true)
        AtmosSoundGate.unwatch(playerTook)
        decoder?.shutdown()
        commands += Runnable { }
    }

    @Synchronized
    private fun start() {
        if (thread != null) return
        decoder = Executors.newSingleThreadExecutor { work ->
            Thread(work, "AtmosphereSoundDecode").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
        thread = Thread({ runCatching { loop() }.onFailure { Log.w(TAG, "sound stopped", it) } }, "AtmosphereSound").apply {
            isDaemon = true
            start()
        }
    }

    private fun decode(file: String, cached: Boolean, then: (AtmosPcm?) -> Unit) {
        val worker = decoder ?: return
        runCatching {
            worker.execute {
                val pcm = when {
                    released || !store.taking -> null
                    !cached -> runCatching { decodeFile(file) {} }.getOrNull()
                    else -> store.clip(file)
                        ?: runCatching { decodeFile(file, store::makeRoomForClip) }.getOrNull()?.also { store.putClip(file, it) }
                }
                commands += Runnable { then(pcm) }
            }
        }
    }

    /** After a player let go: the layers were given back, so they are decoded again. */
    private fun restoreLayers() {
        for (bed in wanted) bring(bed, RESTORE_SECONDS)
    }

    private fun startFrame(pcm: AtmosPcm): Int = ((System.nanoTime() ushr 8) % pcm.frames).toInt()

    private enum class Wrote { ALL, CUT_SHORT, GONE, FAILED, STALLED }

    /** Hands one block to the output a piece at a time, looking up between pieces, and never for longer than the patience. */
    private fun hand(line: AtmosLine, block: ShortArray): Wrote {
        var at = 0
        var movedAt = now()
        while (at < block.size) {
            if (output.line !== line) return Wrote.GONE
            val took = line.write(block, at, block.size - at)
            if (took < 0) return if (output.line === line) Wrote.FAILED else Wrote.GONE
            if (took > 0) {
                at += took
                movedAt = now()
                continue
            }
            if (released || deepAsked || AtmosSoundGate.busy) return Wrote.CUT_SHORT
            if (now() - movedAt >= patience.stallMs) return Wrote.STALLED
            LockSupport.parkNanos(WAIT_NANOS)
        }
        return Wrote.ALL
    }

    private fun loop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        val block = ShortArray(BLOCK_FRAMES * 2)
        var idleBlocks = 0
        var failures = 0
        var barredUntil = 0L
        var barred = false
        var barredWhy = ""
        try {
            while (true) {
                while (true) (commands.poll() ?: break).run()
                val gated = AtmosSoundGate.busy
                if (gated || now() < barredUntil) {
                    output.close()
                    val dropped = mixer.oneShotCount
                    if (dropped > 0) {
                        log("$dropped not played, ${if (gated) "the gate is held (${AtmosSoundGate.holders})" else barredWhy}")
                    }
                    mixer.clear()
                    if (gated) store.yieldToPlayer()
                    barred = true
                    if (released) return
                    commands.poll(if (gated) GATE_MS else PARK_MS, TimeUnit.MILLISECONDS)?.run()
                    continue
                }
                if (barred) {
                    barred = false
                    restoreLayers()
                }
                val quiet = mixer.silent || (mixer.empty && idleBlocks >= IDLE_BLOCKS)
                if (quiet) {
                    output.close()
                    if (mixer.silent) mixer.clear()
                    if (released) return
                    commands.poll(PARK_MS, TimeUnit.MILLISECONDS)?.run()
                    if (!mixer.empty) idleBlocks = 0
                    continue
                }
                if (output.line == null && mixer.empty) {
                    commands.poll(PARK_MS, TimeUnit.MILLISECONDS)?.run()
                    continue
                }
                idleBlocks = if (mixer.empty) idleBlocks + 1 else 0
                if (output.line == null && otherSound()) {
                    barredUntil = now() + OTHER_SOUND_MS
                    barredWhy = "another app is playing"
                    continue
                }
                val line = output.open()
                if (line == null && AtmosSoundGate.busy) continue
                if (line == null || failures >= MAX_FAILURES) {
                    failures = 0
                    output.close()
                    mixer.clear()
                    mixer.setMaster(0f, 0f)
                    continue
                }
                mixer.mix(block, BLOCK_FRAMES)
                when (hand(line, block)) {
                    Wrote.ALL -> failures = 0
                    Wrote.CUT_SHORT, Wrote.GONE -> Unit
                    Wrote.FAILED -> {
                        output.close()
                        failures++
                    }
                    Wrote.STALLED -> {
                        output.close()
                        mixer.clear()
                        barredUntil = now() + patience.stallRestMs
                        barredWhy = "resting after an output that took no data"
                        log("the output took no data for ${patience.stallMs} ms, track given up, resting ${patience.stallRestMs} ms")
                    }
                }
            }
        } finally {
            output.close()
            store.close()
        }
    }

    private companion object {
        const val TAG = "AtmosphereSound"
        const val BLOCK_FRAMES = ENGINE_BLOCK_FRAMES
        const val IDLE_BLOCKS = 100
        const val MAX_FAILURES = 3
        const val PARK_MS = 500L
        const val GATE_MS = 50L
        const val WAIT_NANOS = 4_000_000L
        const val OTHER_SOUND_MS = 2_000L
        const val RESTORE_SECONDS = 2f
        const val CLIP_CACHE_BYTES = 10L * 1024L * 1024L
        const val CLIP_CACHE_WITH_LAYERS_BYTES = 4L * 1024L * 1024L
        const val WAKE_SECONDS = 1.2f
        const val SILENCE_SECONDS = 0.25f
    }
}
