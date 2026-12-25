package com.nuvio.tv.core.report

import android.media.MediaCodec
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.nuvio.tv.core.player.VideoCodecReleaseGate

/**
 * Video decoders Arc holds right now, and the reason a decoder would not start, so a report on a refused decoder
 * says what else in Arc had one and what Android answered.
 */
object ArcVideoDecoders {
    private const val PLAYER = "player"
    private const val CLOSED_KEPT = 4
    private const val HELD_KEPT = 12
    private const val CLOSED_WINDOW_MS = 30_000L
    private const val FALLBACKS_READ = 6
    private const val CODEC_LINES = 25
    private val CODEC_TAG_STARTS = listOf("MediaCodec", "ACodec", "CCodec", "Codec2", "C2", "OMX", "VideoCodecRelease")
    private val LOG_TAG = Regex("""^\S+ \S+ [VDIWEF]/([^(:]+)""")

    private class Held(val owner: String, val name: String, val sinceMs: Long, val alive: () -> Boolean)
    private class Gone(val owner: String, val name: String, val atMs: Long?)

    private val held = HashMap<Any, Held>()
    private val gone = ArrayDeque<Gone>()

    fun opened(
        key: Any,
        owner: String,
        name: String,
        alive: () -> Boolean = { true },
        nowMs: Long = SystemClock.elapsedRealtime()
    ) {
        synchronized(this) {
            dropEnded()
            while (held.size >= HELD_KEPT) {
                val oldest = held.entries.minByOrNull { it.value.sinceMs } ?: break
                held.remove(oldest.key)
            }
            held[key] = Held(owner, name, nowMs, alive)
        }
        trail(owner, "decoder $name started")
    }

    /** A native crash in a decoder leaves only the log, so the film's own decoder is named there. */
    private fun trail(owner: String, text: String) {
        if (owner == PLAYER) com.nuvio.tv.data.repository.ArcBreadcrumbs.note(text)
    }

    internal fun heldCount(): Int = synchronized(this) { held.size }

    fun closed(key: Any, nowMs: Long = SystemClock.elapsedRealtime()) {
        val h = synchronized(this) {
            (held.remove(key) ?: return).also { remember(Gone(it.owner, it.name, nowMs)) }
        }
        trail(h.owner, "decoder ${h.name} closed")
    }

    @OptIn(UnstableApi::class)
    fun watch(player: ExoPlayer, owner: String): AnalyticsListener {
        val ref = java.lang.ref.WeakReference(player)
        return watching(owner) { ref.get() != null }
    }

    /**
     * A released player's last decoder event can be dropped with its listeners: the release itself, or [alive] once
     * the player is gone, lets the entry go anyway. No player method is called, so any thread may ask.
     */
    internal fun watching(owner: String, alive: () -> Boolean): AnalyticsListener = object : AnalyticsListener {
        @Volatile
        private var released = false

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            opened(this, owner, decoderName, alive = { !released && alive() })
        }

        override fun onPlayerReleased(eventTime: AnalyticsListener.EventTime) {
            released = true
            closed(this)
        }

        override fun onVideoDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            closed(this)
        }
    }

    /** "player OMX.x open 12.0 s; trailer c2.y closed 0.8 s ago; 1 still being released", or "none". */
    fun describe(
        nowMs: Long = SystemClock.elapsedRealtime(),
        releasing: Int = VideoCodecReleaseGate.shared.pendingCount()
    ): String {
        val parts = ArrayList<String>()
        synchronized(this) {
            dropEnded()
            held.values.sortedBy { it.sinceMs }.forEach {
                parts += "${it.owner} ${it.name} open ${seconds(nowMs - it.sinceMs)}"
            }
            gone.filter { it.atMs == null || nowMs - it.atMs <= CLOSED_WINDOW_MS }.forEach {
                parts += if (it.atMs == null) "${it.owner} ${it.name} closed" else
                    "${it.owner} ${it.name} closed ${seconds(nowMs - it.atMs)} ago"
            }
        }
        if (releasing > 0) parts += "$releasing still being released"
        return if (parts.isEmpty()) "none" else parts.joinToString("; ")
    }

    internal fun clear() = synchronized(this) {
        held.clear()
        gone.clear()
    }

    /** What each decoder Media3 tried answered, under ExoPlayer's own "decoder init failed". */
    @OptIn(UnstableApi::class)
    fun refusalDetails(error: Throwable): Map<String, String> {
        val init = initFailure(error) ?: return emptyMap()
        val tried = generateSequence(init) { it.fallbackDecoderInitializationException }.take(FALLBACKS_READ).toList()
        val out = LinkedHashMap<String, String>()
        out["decodersTried"] = tried.joinToString(" > ") { it.codecInfo?.name ?: "none found" }
        init.mimeType?.let { out["decoderMime"] = it }
        if (init.secureDecoderRequired) out["secureDecoder"] = "true"
        tried.forEachIndexed { index, failure -> reasonOf(failure)?.let { out["reason${index + 1}"] = it } }
        return out
    }

    @OptIn(UnstableApi::class)
    internal fun reasonOf(failure: MediaCodecRenderer.DecoderInitializationException): String? {
        val chain = generateSequence(failure.cause) { it.cause }.take(6).toList()
        val codec = chain.firstOrNull { it is MediaCodec.CodecException } as? MediaCodec.CodecException
        val root = chain.lastOrNull()
        return reasonText(
            causeClass = chain.firstOrNull()?.javaClass?.simpleName,
            causeMessage = chain.firstOrNull()?.message,
            rootClass = root?.takeIf { it !== chain.firstOrNull() }?.javaClass?.simpleName,
            rootMessage = root?.takeIf { it !== chain.firstOrNull() }?.message,
            codecError = codec?.let { runCatching { it.errorCode }.getOrNull() },
            transient = codec?.let { runCatching { it.isTransient }.getOrNull() },
            recoverable = codec?.let { runCatching { it.isRecoverable }.getOrNull() },
            diagnostic = codec?.diagnosticInfo ?: failure.diagnosticInfo
        )
    }

    internal fun reasonText(
        causeClass: String?,
        causeMessage: String?,
        rootClass: String?,
        rootMessage: String?,
        codecError: Int?,
        transient: Boolean?,
        recoverable: Boolean?,
        diagnostic: String?
    ): String? {
        val parts = ArrayList<String>()
        causeClass?.let { parts += listOfNotNull(it, causeMessage?.trim()?.takeIf(String::isNotEmpty)).joinToString(": ") }
        rootClass?.let { parts += "from " + listOfNotNull(it, rootMessage?.trim()?.takeIf(String::isNotEmpty)).joinToString(": ") }
        codecError?.let { parts += "android error $it (${codecErrorName(it)})" }
        if (transient == true) parts += "Android says it may pass"
        if (recoverable == true) parts += "Android says it can recover"
        diagnostic?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += "diag $it" }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    internal fun codecErrorName(code: Int): String = when (code) {
        1100 -> "insufficient resources"
        1101 -> "codec reclaimed by Android"
        else -> "other"
    }

    /** Every decoder the box offers for the refused format, which are software, and how many the refused one allows. */
    @OptIn(UnstableApi::class)
    fun limits(error: Throwable): String? = runCatching {
        val init = initFailure(error) ?: return null
        val mime = init.mimeType ?: return null
        val infos = MediaCodecUtil.getDecoderInfos(mime, init.secureDecoderRequired, false)
        val refused = init.codecInfo?.name
        val allowed = infos.firstOrNull { it.name == refused }?.maxSupportedInstances
        limitsText(
            mime = mime,
            decoders = infos.map { it.name to it.softwareOnly },
            refused = refused,
            allowedAtOnce = allowed
        )
    }.getOrNull()

    internal fun limitsText(
        mime: String,
        decoders: List<Pair<String, Boolean>>,
        refused: String?,
        allowedAtOnce: Int?
    ): String {
        val list = if (decoders.isEmpty()) "none" else
            decoders.joinToString(", ") { (name, software) -> if (software) "$name (software)" else name }
        val instances = if (refused != null && allowedAtOnce != null) {
            "; $refused allows " + if (allowedAtOnce > 0) "$allowedAtOnce at once" else "an unknown number at once"
        } else ""
        return "$mime decoders: $list$instances"
    }

    /** Android's own codec lines from Arc's process (the codec is set up inside it), newest last. */
    fun codecLines(lines: List<String>, max: Int = CODEC_LINES): List<String> =
        lines.filter { line ->
            val tag = LOG_TAG.find(line)?.groupValues?.get(1)?.trim() ?: return@filter false
            CODEC_TAG_STARTS.any { tag.startsWith(it) }
        }.takeLast(max)

    @OptIn(UnstableApi::class)
    internal fun initFailure(error: Throwable): MediaCodecRenderer.DecoderInitializationException? =
        generateSequence(error) { it.cause }.take(8)
            .filterIsInstance<MediaCodecRenderer.DecoderInitializationException>()
            .firstOrNull()

    private fun dropEnded() {
        val ended = held.entries.filter { !runCatching { it.value.alive() }.getOrDefault(true) }
        ended.forEach {
            held.remove(it.key)
            remember(Gone(it.value.owner, it.value.name, null))
        }
    }

    private fun remember(entry: Gone) {
        if (gone.size == CLOSED_KEPT) gone.removeFirst()
        gone.addLast(entry)
    }

    private fun seconds(ms: Long): String = String.format(java.util.Locale.US, "%.1f s", ms.coerceAtLeast(0L) / 1000.0)
}
