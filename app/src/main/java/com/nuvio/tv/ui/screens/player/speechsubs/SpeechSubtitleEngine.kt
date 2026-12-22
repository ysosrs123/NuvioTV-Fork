@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player.speechsubs

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import androidx.media3.common.Format
import com.nuvio.tv.ui.screens.player.audiosync.AudioSyncTaps
import com.nuvio.tv.ui.screens.player.audiosync.AudioSubtitleSyncController
import com.nuvio.tv.ui.screens.player.audiosync.AudioSyncDecoder
import com.nuvio.tv.ui.screens.player.audiosync.SileroVad
import com.nuvio.tv.ui.screens.player.audiosync.SpeechAnalyzer
import com.nuvio.tv.ui.screens.player.audiosync.SpeechTimeline
import com.nuvio.tv.ui.screens.player.audiosync.SyncLog
import com.nuvio.tv.ui.screens.player.audiosync.asr.SpeechSegmenter
import java.io.File
import java.security.MessageDigest

internal sealed interface SpeechSubsStatus {
    data object Starting : SpeechSubsStatus
    data class Listening(val readyAheadMs: Long, val lines: Int) : SpeechSubsStatus
    data object LowMemory : SpeechSubsStatus
    data object TooSlow : SpeechSubsStatus
    data class Failed(val reason: String) : SpeechSubsStatus
}

/**
 * Makes English subtitles from the film's sound on the box. Audio comes from the same copy AutoSync uses
 * (look-ahead, as the player downloads it) or, where that can't be decoded, from the player's own output.
 * Silero speech detection cuts it into pieces at pauses, so silence and music never reach the model.
 * One piece is recognised at a time on a background thread; the words become subtitles at once.
 */
internal class SpeechSubtitleEngine(
    private val context: Context,
    cacheKey: String,
    private val onUpdate: (cues: List<SpeechCue>, status: SpeechSubsStatus) -> Unit,
) : AudioSyncTaps.SpeechListener {
    private class Piece(val startMs: Long, val samples: FloatArray) {
        val endMs: Long get() = startMs + samples.size * 1000L / ParakeetRecognizer.SAMPLE_RATE
    }

    /** Where the player is, set by the player while it plays. */
    @Volatile
    var playheadMs: Long = 0L

    /** The audio track the player plays; samples of other tracks are ignored. */
    @Volatile
    var audioFormat: Format? = null

    @Volatile
    private var released = false

    private val lock = Object()
    private val pieces = ArrayList<Piece>()
    private val words = ArrayList<SpokenWord>()
    private var savedCues: List<SpeechCue> = emptyList()
    private var cues: List<SpeechCue> = emptyList()
    private var piecesSinceSave = 0
    private var decodeMsTotal = 0L
    private var audioMsTotal = 0L
    private var measured = 0
    private var status: SpeechSubsStatus = SpeechSubsStatus.Starting

    private val cacheFile = File(context.cacheDir, "speechsubs/${hash(cacheKey)}.srt")
    private val timeline = SpeechTimeline()
    private val decoder: AudioSyncDecoder
    private val worker: Thread

    init {
        val weights = AudioSubtitleSyncController.loadWeights(context)
        val analyzer = SpeechAnalyzer(SileroVad(weights), timeline)
        val liveAnalyzer = SpeechAnalyzer(SileroVad(weights), timeline)
        analyzer.chunkListener = SpeechSegmenter(::offerPiece)
        liveAnalyzer.chunkListener = SpeechSegmenter(::offerPiece)
        decoder = AudioSyncDecoder(analyzer, liveAnalyzer, allowVendorDecoders = false) { mime ->
            SyncLog.i("speech subtitles: no second decoder for $mime, listening to playback instead")
        }
        savedCues = runCatching { if (cacheFile.isFile) SpeechSrt.read(cacheFile.readText()) else emptyList() }
            .getOrDefault(emptyList())
        cues = savedCues
        worker = Thread(::run, "NuvioSpeechSubtitles").apply {
            isDaemon = true
            start()
        }
        publish()
    }

    // Look-ahead copy, called on the player's loading thread.
    override fun wantsSamples(format: Format): Boolean {
        if (released) return false
        val playing = audioFormat ?: return true
        return sameTrack(format, playing)
    }

    override fun onSample(format: Format, timeUs: Long, data: ByteArray, offset: Int, size: Int) {
        if (!released) decoder.offer(format, timeUs, data, offset, size)
    }

    override fun onDiscontinuity() {
        decoder.discontinuity()
    }

    // The player's own decoded audio fills what the look-ahead copy left unknown.
    override fun wantsPlaybackPcm(mediaTimeUs: Long, durationUs: Long): Boolean =
        !released && mediaTimeUs >= 0 && timeline.needsAnalysis(mediaTimeUs, durationUs)

    override fun onPlaybackPcm(mono: FloatArray, frames: Int, sampleRate: Int, mediaTimeUs: Long) {
        decoder.offerPlaybackPcm(mono, frames, sampleRate, mediaTimeUs)
    }

    fun currentCues(): List<SpeechCue> = synchronized(lock) { cues }

    fun release() {
        if (released) return
        released = true
        decoder.release()
        synchronized(lock) {
            pieces.clear()
            lock.notifyAll()
        }
        worker.interrupt()
    }

    private fun offerPiece(startFrame: Int, samples: FloatArray) {
        if (released) return
        val piece = Piece((startFrame * SpeechTimeline.FRAME_DURATION_MS).toLong(), samples)
        synchronized(lock) {
            if (coveredBySaved(piece)) return
            pieces += piece
            while (pieces.size > MAX_QUEUED_PIECES) pieces.removeAt(0)
            lock.notifyAll()
        }
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        var recognizer: ParakeetRecognizer? = null
        try {
            while (!released) {
                val piece = nextPiece() ?: continue
                if (lowOnMemory(modelLoaded = recognizer != null)) {
                    setStatus(SpeechSubsStatus.LowMemory)
                    synchronized(lock) { pieces.add(0, piece) }
                    Thread.sleep(LOW_MEMORY_WAIT_MS)
                    continue
                }
                val model = recognizer ?: ParakeetRecognizer(ParakeetModel.directory(context), THREADS).also {
                    recognizer = it
                }
                val started = SystemClock.elapsedRealtime()
                val heard = model.transcribe(piece.samples, piece.startMs)
                val took = SystemClock.elapsedRealtime() - started
                if (checkTooSlow(took, piece.endMs - piece.startMs)) return
                merge(piece, heard)
            }
        } catch (_: InterruptedException) {
        } catch (failure: Throwable) {
            SyncLog.w("speech subtitles stopped: ${failure.message}")
            setStatus(SpeechSubsStatus.Failed(failure.message ?: failure.javaClass.simpleName))
        } finally {
            runCatching { recognizer?.close() }
            save()
        }
    }

    /** The first piece at or after the playhead; pieces the film has already passed are dropped. */
    private fun nextPiece(): Piece? = synchronized(lock) {
        while (!released) {
            val behind = playheadMs - BEHIND_PLAYHEAD_MS
            pieces.removeAll { it.endMs < behind }
            val next = pieces.minByOrNull { it.startMs }
            if (next != null) {
                pieces.remove(next)
                return next
            }
            lock.wait(IDLE_WAIT_MS)
        }
        null
    }

    private fun merge(piece: Piece, heard: List<SpokenWord>) {
        val built = synchronized(lock) {
            words.removeAll { it.startMs >= piece.startMs && it.startMs < piece.endMs }
            val at = words.indexOfFirst { it.startMs >= piece.startMs }.let { if (it < 0) words.size else it }
            words.addAll(at, heard)
            val fresh = SpeechSubtitleLines.build(words)
            cues = (savedCues.filter { saved -> fresh.none { it.startMs < saved.endMs && saved.startMs < it.endMs } } + fresh)
                .sortedBy { it.startMs }
            piecesSinceSave++
            cues
        }
        if (piecesSinceSave >= SAVE_EVERY_PIECES) save()
        val ahead = (built.lastOrNull()?.endMs ?: 0L) - playheadMs
        setStatus(SpeechSubsStatus.Listening(ahead.coerceAtLeast(0L), built.size))
    }

    /** After a few pieces, a box that can't keep well ahead of the film is marked too slow and stops. */
    private fun checkTooSlow(decodeMs: Long, audioMs: Long): Boolean {
        decodeMsTotal += decodeMs
        audioMsTotal += audioMs
        measured++
        if (measured < SPEED_SAMPLE_PIECES || audioMsTotal <= 0L) return false
        val share = decodeMsTotal.toDouble() / audioMsTotal
        if (share <= MAX_DECODE_SHARE) return false
        SyncLog.w("speech subtitles: decoding takes ${"%.2f".format(share)} of real time, too slow for this box")
        ParakeetModel.markTooSlow(context)
        setStatus(SpeechSubsStatus.TooSlow)
        return true
    }

    private fun coveredBySaved(piece: Piece): Boolean {
        val length = piece.endMs - piece.startMs
        if (length <= 0) return true
        val covered = savedCues.sumOf { cue ->
            (minOf(cue.endMs, piece.endMs) - maxOf(cue.startMs, piece.startMs)).coerceAtLeast(0L)
        }
        return covered * 2 > length
    }

    private fun lowOnMemory(modelLoaded: Boolean): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return info.lowMemory || !enoughFreeMemory(info.availMem, modelLoaded)
    }

    private fun save() {
        val snapshot = synchronized(lock) {
            piecesSinceSave = 0
            cues
        }
        if (snapshot.isEmpty()) return
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val temp = File(cacheFile.path + ".tmp")
            temp.writeText(SpeechSrt.write(snapshot))
            temp.renameTo(cacheFile)
        }
    }

    private fun setStatus(next: SpeechSubsStatus) {
        status = next
        publish()
    }

    private fun publish() {
        val snapshot = synchronized(lock) { cues }
        runCatching { onUpdate(snapshot, status) }
    }

    companion object {
        private const val THREADS = 2
        private const val MAX_QUEUED_PIECES = 60
        private const val BEHIND_PLAYHEAD_MS = 2_000L
        private const val IDLE_WAIT_MS = 500L
        private const val LOW_MEMORY_WAIT_MS = 2_000L
        private const val MIN_FREE_MEMORY_BYTES = 300L * 1024 * 1024
        private const val SAVE_EVERY_PIECES = 20
        private const val SPEED_SAMPLE_PIECES = 8
        /** The AM9 decoded at about 0.3 of real time with a 4K film playing; above this there is no room to read ahead. */
        private const val MAX_DECODE_SHARE = 0.6

        private val periodPrefix = Regex("^(\\d+:)+")

        /** Until the model is loaded, its own peak has to fit as well. */
        fun enoughFreeMemory(
            freeBytes: Long,
            modelLoaded: Boolean,
            modelPeakBytes: Long = ParakeetModel.PEAK_MEMORY_BYTES,
        ): Boolean = freeBytes >= MIN_FREE_MEMORY_BYTES + if (modelLoaded) 0L else modelPeakBytes

        fun sameTrack(a: Format, b: Format): Boolean {
            if (a == b) return true
            if (a.sampleMimeType != b.sampleMimeType) return false
            val aId = a.id?.replace(periodPrefix, "")
            val bId = b.id?.replace(periodPrefix, "")
            if (!aId.isNullOrEmpty() && !bId.isNullOrEmpty()) return aId == bId
            return a.language == b.language && a.channelCount == b.channelCount && a.sampleRate == b.sampleRate
        }

        private fun hash(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }
}
