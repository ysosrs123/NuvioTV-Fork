package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.net.TrafficStats
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Bytes and time measured while the player was asking for more, so the rate is what the source delivered.
 * [arcBytes] is everything Arc received over the same stretch, when Android counts it.
 */
internal data class Delivery(val bytes: Long, val ms: Long, val arcBytes: Long? = null) {
    val bitsPerSecond: Long get() = PlayerErrorCauses.bitsPerSecond(bytes, ms)
}

/**
 * What arrived while the film stood still to buffer. The player loads without a pause then, so the rate is the
 * source's (or the connection's), never Arc holding back. Many short stops add up; the total needs [MIN_MEASURED_MS].
 */
internal class RebufferDelivery {
    private var openAtMs = -1L
    private var openBytes = 0L
    private var openArc: Long? = null
    private var doneMs = 0L
    private var doneBytes = 0L
    private var doneArc: Long? = 0L
    private var startAtMs = -1L
    private var startArc: Long? = null

    /** A new stream: also where the start's own stretch begins, with Arc's received total then. */
    @Synchronized
    fun reset(nowMs: Long = -1L, arcRx: Long? = null) {
        openAtMs = -1L
        doneMs = 0L
        doneBytes = 0L
        doneArc = 0L
        startAtMs = nowMs
        startArc = arcRx
    }

    @Synchronized
    fun started(nowMs: Long, bytes: Long?, arcRx: Long? = null) {
        if (bytes == null) {
            openAtMs = -1L
            return
        }
        openAtMs = nowMs
        openBytes = bytes
        openArc = arcRx
    }

    @Synchronized
    fun ended(nowMs: Long, bytes: Long?, arcRx: Long? = null) {
        val atMs = openAtMs
        openAtMs = -1L
        if (atMs < 0L || bytes == null || bytes < openBytes) return
        val ms = nowMs - atMs
        if (ms <= 0L) return
        doneMs += ms
        doneBytes += bytes - openBytes
        doneArc = arcPart(openArc, arcRx)?.let { part -> doneArc?.plus(part) }
    }

    @Synchronized
    fun measured(nowMs: Long, bytesNow: Long?, arcRxNow: Long? = null): Delivery? {
        var ms = doneMs
        var bytes = doneBytes
        var arc = doneArc
        if (openAtMs >= 0L && bytesNow != null && bytesNow >= openBytes) {
            ms += nowMs - openAtMs
            bytes += bytesNow - openBytes
            arc = arcPart(openArc, arcRxNow)?.let { part -> arc?.plus(part) }
        }
        return Delivery(bytes, ms, arc).takeIf { ms >= MIN_MEASURED_MS }
    }

    /** The start's stretch: the player's bytes so far and Arc's whole intake since [reset]. */
    @Synchronized
    fun sinceStart(nowMs: Long, playerBytes: Long, arcRxNow: Long?): Delivery? {
        if (startAtMs < 0L || nowMs <= startAtMs) return null
        return Delivery(playerBytes, nowMs - startAtMs, arcPart(startArc, arcRxNow))
    }

    private fun arcPart(from: Long?, to: Long?): Long? =
        if (from == null || to == null || from < 0L || to < from) null else to - from

    companion object {
        const val MIN_MEASURED_MS = 5_000L
    }
}

internal object SlowDeliveryCheck {
    const val MIN_REBUFFERS = 2

    /**
     * Playback that keeps stopping (two stops, or one going on now) while the film arrived at half of what it needs
     * or less. A source that sent next to nothing is a silent one, not a slow one.
     */
    fun slow(delivery: Delivery?, filmBitsPerSecond: Long?, rebuffers: Int, bufferingNow: Boolean): Boolean {
        if (delivery == null || (rebuffers < MIN_REBUFFERS && !bufferingNow)) return false
        if (delivery.bytes <= PlayerErrorCauses.SILENT_MAX_BYTES) return false
        return PlayerErrorCauses.provenSlow(delivery.bitsPerSecond, filmBitsPerSecond)
    }
}

internal data class SlowEverywhere(val sources: Int, val fastestBitsPerSecond: Long, val hosts: List<String>)

/**
 * Proven slow sources from different servers in the last minutes. When [SERVERS] different servers were all this
 * slow, the limit is the line they share: the box's connection. One server's links, however many, count once.
 */
internal class SlowSourcesSeen(private val windowMs: Long = WINDOW_MS) {
    private data class Seen(val server: String, val atMs: Long, val bitsPerSecond: Long)

    private val seen = ArrayList<Seen>()

    /** [lineWasPlayers]: see [lineWasPlayers]; a stretch where Arc itself fetched much else proves nothing. */
    @Synchronized
    fun record(host: String?, bitsPerSecond: Long, nowMs: Long, lineWasPlayers: Boolean = true) {
        if (!lineWasPlayers) return
        val server = serverKey(host) ?: return
        seen.removeAll { it.server == server || nowMs - it.atMs > windowMs }
        seen.add(Seen(server, nowMs, bitsPerSecond))
    }

    @Synchronized
    fun everywhere(nowMs: Long): SlowEverywhere? {
        val recent = seen.filter { nowMs - it.atMs in 0..windowMs }
        if (recent.size < SERVERS) return null
        return SlowEverywhere(recent.size, recent.maxOf { it.bitsPerSecond }, recent.map { it.server })
    }

    @Synchronized
    fun clear() = seen.clear()

    companion object {
        const val SERVERS = 3
        const val WINDOW_MS = 20L * 60L * 1_000L
        val shared = SlowSourcesSeen()
        private val SECOND_LEVEL = setOf("co", "com", "net", "org", "gov", "edu", "ac")

        const val IP = "IP"
        private const val ARC_SLACK_BYTES = 1_000_000L

        /**
         * The player's bytes were nearly all Arc fetched over the stretch (at most half as much again, plus a little),
         * so Arc's own other downloads (artwork, thumbnails, extra connections) did not share the line. Unknown counts as no.
         */
        fun lineWasPlayers(playerBytes: Long, arcBytes: Long?): Boolean =
            arcBytes != null && arcBytes >= 0L && playerBytes >= 0L && arcBytes <= playerBytes * 3L / 2L + ARC_SLACK_BYTES

        /**
         * "cdn3.example.com" and "dl.example.com" are one server: the last two labels (three under co.uk and the like).
         * Bare IP addresses are all one: they are often the same proxy or service behind many links.
         */
        fun serverKey(host: String?): String? {
            val raw = host?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
            if (raw.startsWith("[") || raw.count { it == ':' } > 1) return IP
            val name = raw.substringBefore(':').trimEnd('.').takeIf { it.isNotEmpty() } ?: return null
            if (name.all { it.isDigit() || it == '.' }) return IP
            val labels = name.split('.').filter { it.isNotEmpty() }
            if (labels.size <= 2) return labels.joinToString(".")
            val keep = if (labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVEL) 3 else 2
            return labels.takeLast(keep).joinToString(".")
        }
    }
}

internal data class DeadSwarm(val seeds: Int, val peers: Int, val coveredMs: Long, val nothingSent: Boolean)

/** A video profile that box decoders seldom have, with the decoder-list profile that would show one, if Android has it. */
internal data class RareProfile(val label: String, val androidProfile: Int?)

internal object VideoProfiles {
    private const val AVC_HIGH_10 = 0x10
    private const val AVC_HIGH_422 = 0x20
    private const val AVC_HIGH_444 = 0x40

    /**
     * From the track's codecs string: HEVC Range Extensions (profile 4, for 4:2:2 and 4:4:4 picture), H.264 High 10,
     * High 4:2:2 and High 4:4:4. Android names no Range Extensions profile, so no decoder list can show one.
     */
    fun rare(codecs: String?): RareProfile? {
        val parts = codecs?.trim()?.lowercase(Locale.ROOT)?.split('.') ?: return null
        if (parts.size < 2) return null
        return when (parts[0]) {
            "hvc1", "hev1" -> parts[1].trimStart('a', 'b', 'c').toIntOrNull()
                ?.takeIf { it == 4 }?.let { RareProfile("4:2:2 / 4:4:4", null) }
            "avc1", "avc3" -> when (parts[1].take(2).toIntOrNull(16)) {
                110 -> RareProfile("10-bit", AVC_HIGH_10)
                122 -> RareProfile("4:2:2", AVC_HIGH_422)
                244 -> RareProfile("4:4:4", AVC_HIGH_444)
                else -> null
            }
            else -> null
        }
    }

    fun rareProfile(codecs: String?): String? = rare(codecs)?.label
}

internal object SoftwareDecodeCheck {
    const val MIN_FRAMES = 300
    const val DROPPED_PERCENT = 20

    fun isSoftware(decoderName: String?): Boolean {
        val name = decoderName?.lowercase(Locale.ROOT) ?: return false
        return name.startsWith("omx.google.") || name.startsWith("c2.android.") || "ffmpeg" in name ||
            "dav1d" in name || "libgav1" in name || name.startsWith("sw ")
    }

    fun droppedPercent(rendered: Int, dropped: Int): Int? {
        val total = rendered + dropped
        if (total < MIN_FRAMES || dropped < 0) return null
        return dropped * 100 / total
    }

    /** Decoding in software because the box has no chip for this video, and dropping a fifth of the frames or more. */
    fun tooSlow(software: Boolean, hardwareDecoderExists: Boolean, droppedPercent: Int?): Boolean =
        software && !hardwareDecoderExists && droppedPercent != null && droppedPercent >= DROPPED_PERCENT

    /** A decoder that stopped answering while decoding in software a video the box's own decoder list refused. */
    fun unresponsiveInSoftware(software: Boolean, trackSupport: Int?): Boolean =
        software && trackSupport != null && trackSupport in DECODER_LIST_SAYS_NO

    /** No picture at all: the same software case, or a rare profile none of the box's decoders lists. */
    fun neverDecoded(software: Boolean, hardwareDecoderExists: Boolean, rare: RareProfile?, profileListed: Boolean): NeverDecoded? =
        when {
            software && !hardwareDecoderExists -> NeverDecoded.Software
            rare != null && !profileListed -> NeverDecoded.Profile
            else -> null
        }

    enum class NeverDecoded { Software, Profile }
}

/**
 * Answers from the box's decoder list, looked up once each on a background thread and kept for the process. A
 * question not answered yet gets the answer that proves nothing, and its lookup starts, so no check ever waits.
 */
internal class DecoderAnswers(
    private val lookup: (Query) -> Boolean,
    private val runInBackground: (() -> Unit) -> Unit,
) {
    enum class Kind { Any, Hardware, Profile }

    data class Query(val kind: Kind, val mime: String, val profile: Int = 0)

    private val answers = java.util.concurrent.ConcurrentHashMap<Query, Boolean>()
    private val asked = java.util.concurrent.ConcurrentHashMap.newKeySet<Query>()

    /** The cached answer, else [provesNothing] while the lookup runs. */
    fun answer(query: Query, provesNothing: Boolean): Boolean = answers[query] ?: provesNothing.also { warm(query, it) }

    fun warm(query: Query, provesNothing: Boolean) {
        if (!asked.add(query)) return
        runInBackground { answers[query] = runCatching { lookup(query) }.getOrDefault(provesNothing) }
    }
}

/** The box's own decoder list. Anything it can't answer counts as "has one", so nothing is proven by a failed query. */
@OptIn(UnstableApi::class)
internal object BoxDecoders {
    private val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)

    private val answers = DecoderAnswers(
        lookup = { query ->
            val infos = MediaCodecUtil.getDecoderInfos(query.mime, false, false)
            when (query.kind) {
                DecoderAnswers.Kind.Any -> infos.isNotEmpty()
                DecoderAnswers.Kind.Hardware -> infos.any { it.hardwareAccelerated && !it.softwareOnly }
                DecoderAnswers.Kind.Profile ->
                    infos.any { info -> info.capabilities?.profileLevels?.any { it.profile == query.profile } == true }
            }
        },
        runInBackground = { task -> background.launch { task() } }
    )

    fun hasAny(mime: String): Boolean = answers.answer(DecoderAnswers.Query(DecoderAnswers.Kind.Any, mime), true)

    fun hasHardware(mime: String?): Boolean {
        if (mime == null) return true
        return answers.answer(DecoderAnswers.Query(DecoderAnswers.Kind.Hardware, mime), true)
    }

    fun listsProfile(mime: String?, profile: Int?): Boolean {
        if (mime == null) return true
        if (profile == null) return false
        return answers.answer(DecoderAnswers.Query(DecoderAnswers.Kind.Profile, mime, profile), true)
    }

    /** Starts the lookups a film's video may need, when its tracks become known, long before any check asks. */
    fun warmFor(format: Format?) {
        val mime = format?.sampleMimeType?.takeIf { MimeTypes.isVideo(it) } ?: return
        answers.warm(DecoderAnswers.Query(DecoderAnswers.Kind.Hardware, mime), true)
        VideoProfiles.rare(format.codecs)?.androidProfile?.let {
            answers.warm(DecoderAnswers.Query(DecoderAnswers.Kind.Profile, mime, it), true)
        }
        runCatching { MediaCodecUtil.getAlternativeCodecMimeType(format) }.getOrNull()
            ?.let { answers.warm(DecoderAnswers.Query(DecoderAnswers.Kind.Any, it), true) }
    }
}

/** Everything Arc has received since the box started, or null where Android does not count it. */
internal object ArcTraffic {
    fun rxBytes(): Long? = runCatching { TrafficStats.getUidRxBytes(android.os.Process.myUid()) }
        .getOrNull()?.takeIf { it >= 0L && it != TrafficStats.UNSUPPORTED.toLong() }
}

/**
 * A report opened while a film plays may be about something else entirely (subtitles, sound), so a check found then
 * only keeps Send away when playback has stopped: no picture yet, an error on screen, or waiting on data now.
 */
internal object ReportOpenCheck {
    fun playbackStopped(firstFrameShown: Boolean, errorShown: Boolean, bufferingNow: Boolean): Boolean =
        !firstFrameShown || errorShown || bufferingNow
}

/**
 * The box's storage is full by the box's own doing only when Arc holds little of what is used: under
 * [ARC_MAX_BYTES] and under a tenth of the used space, with next to nothing left. Arc's torrent cache, downloads and
 * images are otherwise the likelier filler, and that is Arc's to fix.
 */
internal object StorageFullCheck {
    const val NEAR_ZERO_BYTES = 200L * 1024L * 1024L
    const val ARC_MAX_BYTES = 500L * 1024L * 1024L

    fun boxFull(usableBytes: Long, totalBytes: Long, arcBytes: Long?): Boolean {
        if (arcBytes == null || arcBytes < 0L || totalBytes <= 0L || usableBytes !in 0L..NEAR_ZERO_BYTES) return false
        val used = totalBytes - usableBytes
        return arcBytes < ARC_MAX_BYTES && arcBytes * 10L < used
    }

    /** Arc's own share of its storage volume: the app, its data and its caches (the torrent cache lives there). */
    fun measure(context: Context): Triple<Long, Long, Long?> {
        val dir = context.filesDir
        val usable = runCatching { dir.usableSpace }.getOrDefault(-1L)
        val total = runCatching { dir.totalSpace }.getOrDefault(0L)
        val arc = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) null else runCatching {
            val storage = context.getSystemService(android.os.storage.StorageManager::class.java)
            val stats = context.getSystemService(android.app.usage.StorageStatsManager::class.java)
            val s = stats.queryStatsForPackage(storage.getUuidForPath(dir), context.packageName, android.os.Process.myUserHandle())
            s.appBytes + s.dataBytes
        }.getOrNull()
        return Triple(usable, total, arc)
    }
}

/**
 * Whether a "can't decode" answer from the box's decoder list is the box's: never for Dolby Vision or a stream Arc
 * converts itself (those are Arc's choices of decoder and format), and never when the box can decode the format's
 * alternative type (Dolby Vision's HEVC base, for example).
 */
@OptIn(UnstableApi::class)
internal object DecodeProof {
    fun allowed(dolbyVision: Boolean, arcConverted: Boolean, alternativeMime: String?, alternativeDecodable: Boolean): Boolean =
        !dolbyVision && !arcConverted && (alternativeMime == null || !alternativeDecodable)

    fun isDolbyVision(format: Format?): Boolean {
        if (format == null) return false
        if (format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) return true
        val codecs = format.codecs?.lowercase(Locale.ROOT) ?: return false
        return DV_CODECS.any { codecs.startsWith(it) || ",$it" in codecs }
    }

    fun forFormat(format: Format?, arcConverted: Boolean): Boolean {
        val alternative = format?.let { runCatching { MediaCodecUtil.getAlternativeCodecMimeType(it) }.getOrNull() }
        return allowed(isDolbyVision(format), arcConverted, alternative, alternative != null && BoxDecoders.hasAny(alternative))
    }

    private val DV_CODECS = listOf("dvhe", "dvh1", "dva1", "dvav", "dav1")
}
