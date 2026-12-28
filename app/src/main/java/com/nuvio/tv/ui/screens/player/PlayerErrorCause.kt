package com.nuvio.tv.ui.screens.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import com.nuvio.tv.R
import com.nuvio.tv.core.util.findCause
import java.util.Locale

/** Problems that Arc can show come from outside Arc, with the key the report and the inbox use. */
enum class PlayerErrorCause(val key: String) {
    ServerSilent("server_silent"),
    ServerRefused("server_refused"),
    Limit("limit"),
    ServerUnreachable("server_unreachable"),
    DebridUncached("debrid_uncached"),
    NotVideoFile("not_video_file"),
    ProviderNotice("provider_notice"),
    NotVideo("not_video"),
    BoxCannotDecode("box_cannot_decode"),
    PictureUnreadable("picture_unreadable"),
    SourceSlow("source_slow"),
    NoRanges("no_ranges"),
    TorrentFewSeeds("torrent_few_seeds"),
    ScreenRate("no_suitable_rate"),
    SlowDelivery("slow_delivery"),
    SlowEverywhere("slow_everywhere"),
    TorrentDead("torrent_dead"),
    TorrentSlow("torrent_slow"),
    EmptyPlaylist("empty_playlist"),
    StorageFull("storage_full"),
    BoxTooSlow("box_software_slow"),
    ProxyFailed("proxy_failed"),
    Certificate("certificate"),
    BoxClock("box_clock"),
}

/**
 * What the error card shows for a known cause. [message] is also the player's error text, so the card and the
 * report check only trust a card whose message still matches the error on screen.
 */
data class PlayerErrorCard(
    val cause: PlayerErrorCause,
    val title: String,
    val message: String,
    val facts: String?,
    val fromWatchdog: Boolean = false,
    val sendAllowed: Boolean = true,
    val httpStatus: Int? = null,
    /** What the Send rule had counted when it decided, for the report. */
    val counted: String? = null,
    val videoSettingsHelp: Boolean = false,
    /** A slow source or a file the box can't decode, with the measurement that proves it, see [OutsideFailureStreak.blocksSend]. */
    val proven: Boolean = false,
)

/**
 * Failures Arc has proven come from the source get no report: a report can't fix them. Once the same failure has
 * followed the viewer across [SEND_AFTER_SOURCES] different sources in a row on one title, sending is allowed again.
 * A source is an add-on, however many of its links fail; a link with no add-on behind it counts on its own.
 * [SEND_AFTER_LINKS] different links on one title bring it back too, for a viewer whose links all come from one add-on.
 */
internal class OutsideFailureStreak {
    private var cause: PlayerErrorCause? = null
    private var title: String? = null
    private val sources = LinkedHashSet<String>()
    private val links = LinkedHashSet<String>()

    @Synchronized
    fun record(cause: PlayerErrorCause, sourceKey: String?, title: String? = null, link: String? = sourceKey): Boolean =
        count(cause, sourceKey, title, link).sendBack

    @Synchronized
    fun count(cause: PlayerErrorCause, sourceKey: String?, title: String? = null, link: String? = sourceKey): Counted {
        if (cause != this.cause || title != this.title) {
            this.cause = cause
            this.title = title
            sources.clear()
            links.clear()
        }
        sources.add(sourceKey.orEmpty())
        links.add(link.orEmpty())
        return Counted(links = links.size, sources = sources.size)
    }

    @Synchronized
    fun reset() {
        cause = null
        title = null
        sources.clear()
        links.clear()
    }

    /** How many different links and sources the same failure has hit in a row. [sendBack] is the one place that decides. */
    data class Counted(val links: Int, val sources: Int) {
        val sendBack: Boolean get() = sources >= SEND_AFTER_SOURCES || links >= SEND_AFTER_LINKS
        val forReport: String get() = "links=$links sources=$sources"
    }

    companion object {
        const val SEND_AFTER_SOURCES = 3
        const val SEND_AFTER_LINKS = 5
        val shared = OutsideFailureStreak()

        /**
         * A notice video keeps Send: it is read from the file's shape, which can misfire, and the report is the only
         * way to tell a wrong verdict from a right one. A silent or unreachable server comes back to Send through the
         * streak, so a box that reaches no server at all can still report once a few sources failed the same way.
         * A server fault (5xx) names its cause but keeps Send: Arc should have moved on by itself. A 428 keeps it
         * too: the server asks for something in the request, which Arc cannot rule out as its own. So does a 400,
         * which only has a card for a link that ran out in a pause: Arc could have asked for a fresh link.
         * A slow source keeps Send unless it sent less than half of what the film needs ([proven]).
         */
        fun blocksSend(cause: PlayerErrorCause, httpStatus: Int? = null, proven: Boolean = false): Boolean = when (cause) {
            PlayerErrorCause.Limit,
            PlayerErrorCause.DebridUncached,
            PlayerErrorCause.NotVideoFile,
            PlayerErrorCause.NoRanges,
            PlayerErrorCause.EmptyPlaylist,
            PlayerErrorCause.TorrentFewSeeds,
            PlayerErrorCause.TorrentDead,
            PlayerErrorCause.TorrentSlow,
            PlayerErrorCause.SlowDelivery,
            PlayerErrorCause.SlowEverywhere,
            PlayerErrorCause.Certificate -> true
            PlayerErrorCause.SourceSlow -> proven
            PlayerErrorCause.ServerSilent,
            PlayerErrorCause.ServerUnreachable -> true
            PlayerErrorCause.ServerRefused ->
                httpStatus == null || (httpStatus !in 500..599 && httpStatus != 428 && httpStatus != 400)
            else -> viewerSide(cause, proven)
        }

        /**
         * Causes on the viewer's side: the same box or storage fails with every source, so trying more sources never
         * brings Send back. Every source being slow may still be Arc's own networking, so it keeps the streak.
         */
        fun viewerSide(cause: PlayerErrorCause, proven: Boolean = false): Boolean = when (cause) {
            PlayerErrorCause.BoxTooSlow,
            PlayerErrorCause.BoxClock,
            PlayerErrorCause.ProxyFailed -> true
            PlayerErrorCause.StorageFull,
            PlayerErrorCause.BoxCannotDecode -> proven
            else -> false
        }

        fun sourceKey(addonName: String?, link: String?): String {
            val addon = addonName?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return if (addon.isNotEmpty()) "addon:$addon" else "link:${link.orEmpty()}"
        }
    }
}

internal fun PlayerErrorCard.blocksSend(): Boolean = OutsideFailureStreak.blocksSend(cause, httpStatus, proven)

internal fun PlayerErrorCard.viewerSide(): Boolean = OutsideFailureStreak.viewerSide(cause, proven)

internal fun PlayerErrorCard.applySendRule(
    sourceKey: String?,
    streak: OutsideFailureStreak,
    title: String? = null,
    link: String? = sourceKey,
): PlayerErrorCard {
    if (!blocksSend()) return this
    if (viewerSide()) return copy(sendAllowed = false, counted = VIEWER_SIDE_COUNTED)
    val counted = streak.count(cause, sourceKey, title, link)
    return copy(sendAllowed = counted.sendBack, counted = counted.forReport)
}

internal const val VIEWER_SIDE_COUNTED = "viewer side"

/**
 * Who a failed link counts against. Links Arc gets or makes itself (media server, live channel, its own Debrid
 * links) have no add-on behind them, so each counts on its own.
 */
internal fun sendStreakKey(addonName: String?, link: String?, serverStream: Boolean, live: Boolean): String {
    val noAddon = serverStream || live || com.nuvio.tv.core.debrid.DebridProviders.isInstantName(addonName)
    return OutsideFailureStreak.sourceKey(addonName.takeUnless { noAddon }, link)
}

/**
 * The card a player error would have shown, held while Arc looks for another source. The error screen that search
 * ends on shows it only when it is still about the same link and the same error.
 */
internal data class HeldFailoverCard(
    val sourceKey: String,
    val detail: String,
    val card: PlayerErrorCard,
    val streakKey: String = sourceKey,
    val title: String? = null,
) {
    fun forEnd(sourceKey: String, detail: String, streak: OutsideFailureStreak): PlayerErrorCard? =
        if (sourceKey != this.sourceKey || detail != this.detail) null
        else card.applySendRule(streakKey, streak, title, link = sourceKey)

    /** The same card under the text the screen will show instead, as long as it is still about [from]. */
    fun shownAs(from: String, to: String): HeldFailoverCard? =
        takeIf { it.detail == from }?.copy(detail = to, card = card.copy(message = to))

    companion object {
        /** Each source that fails on the way counts towards bringing Send back, not only the last one. */
        fun hold(
            sourceKey: String,
            detail: String,
            card: PlayerErrorCard,
            streak: OutsideFailureStreak,
            streakKey: String = sourceKey,
            title: String? = null,
        ): HeldFailoverCard {
            if (card.blocksSend() && !card.viewerSide()) streak.record(card.cause, streakKey, title, link = sourceKey)
            return HeldFailoverCard(sourceKey, detail, card, streakKey, title)
        }
    }
}

internal fun PlayerErrorCard?.matching(error: String?): PlayerErrorCard? = this?.takeIf { error != null && it.message == error }

internal object PlayerErrorCauses {
    /**
     * Only answers that are the server's own decision. A 400 or 416 can come from Arc's own request, so each needs
     * its proof in [evidence]: a 416 to a request that asked for no range or for a start past the length the same
     * server gave for the file, a 400 from a link that ran out in a pause.
     */
    fun forHttpStatus(code: Int, evidence: RefusalEvidence = RefusalEvidence.NONE): PlayerErrorCause? = when (code) {
        429, 509 -> PlayerErrorCause.Limit
        401, 403, 404, 410, 451 -> PlayerErrorCause.ServerRefused
        in 500..599 -> PlayerErrorCause.ServerRefused
        428 -> PlayerErrorCause.ServerRefused.takeIf { !evidence.ownAddress }
        416 -> PlayerErrorCause.ServerRefused.takeIf { evidence.rangeless416 || evidence.pastEnd416 }
        400 -> PlayerErrorCause.ServerRefused.takeIf { evidence.quietLongPause }
        else -> null
    }

    /** A link that played, sat paused for a long time and is refused at the next request has run out. */
    fun ranOutInPause(code: Int, evidence: RefusalEvidence): Boolean =
        evidence.quietLongPause && (code == 400 || code == 401 || code == 403 || code == 410)

    /** The same refusals from a link that had been sending the film: Debrid and proxy links can end mid-film. */
    fun ranOutWhilePlaying(code: Int, evidence: RefusalEvidence): Boolean =
        evidence.answeredBefore && (code == 400 || code == 401 || code == 403 || code == 410)

    /**
     * A name the box's own resolver cannot find is the source's, whatever loaded before, only at the start and while
     * the box is online: an offline box answers every lookup the same way. With Arc's DNS service on the lookup is
     * Arc's. In every other case the card waits for [forLoadFailure].
     */
    fun nameLookupIsTheSources(
        customDns: Boolean,
        networkUp: Boolean,
        firstPictureShown: Boolean,
        ownAddress: Boolean,
    ): Boolean = !customDns && networkUp && !firstPictureShown && !ownAddress

    fun isNameNotFound(exceptionClasses: List<String>, lookupIsTheSources: Boolean): Boolean =
        lookupIsTheSources && exceptionClasses.any { it == UNKNOWN_HOST }

    /**
     * Unreachable only when not a single byte came from the source, so the server cannot have been half working.
     * Silent also after a little: a server that sends the start of an answer and then stops still sent no video.
     * A time-out while connecting means the server never took the connection, so it is unreachable, not silent.
     */
    fun forLoadFailure(exceptionClasses: List<String>, bytesLoaded: Long, connectFailed: Boolean = false): PlayerErrorCause? {
        val timedOut = exceptionClasses.any { it == "java.net.SocketTimeoutException" }
        if (bytesLoaded > 0L) return PlayerErrorCause.ServerSilent.takeIf { timedOut && bytesLoaded <= SILENT_MAX_BYTES }
        return when {
            exceptionClasses.any { it in UNREACHABLE } -> PlayerErrorCause.ServerUnreachable
            connectFailed -> PlayerErrorCause.ServerUnreachable
            timedOut -> PlayerErrorCause.ServerSilent
            else -> null
        }
    }

    /** The connection itself failed: refused, no route, or timed out before it opened or before its TLS handshake ended. */
    fun isConnectFailure(error: Throwable): Boolean =
        generateSequence(error) { it.cause.takeIf { cause -> cause !== it } }.take(8)
            .any { isConnectFailure(it.javaClass.name, it.message) }

    fun isConnectFailure(exceptionClass: String, message: String?): Boolean {
        if (exceptionClass in UNREACHABLE && exceptionClass != UNKNOWN_HOST) return true
        if (exceptionClass != "java.net.SocketTimeoutException") return false
        val text = message?.lowercase(Locale.ROOT) ?: return false
        return CONNECT_TIMEOUT_TEXT.any { it in text }
    }

    /** Add-ons mark a debrid item the service has not fetched yet as "Uncached" in the stream's name or description. */
    fun isUncachedStream(name: String?, description: String?): Boolean =
        listOfNotNull(name, description).any { UNCACHED.containsMatchIn(it) }

    /** A file name that ends in an archive or a program, which no player can play. */
    fun isNotVideoFileName(fileName: String?): Boolean {
        val name = fileName?.trim()?.substringBefore('?')?.lowercase(Locale.ROOT) ?: return false
        val dot = name.lastIndexOf('.')
        return dot >= 0 && name.substring(dot + 1) in NOT_VIDEO_EXTENSIONS
    }

    /**
     * A sharper cause than the card Arc found, when the stream itself proves it: a silent or failing server on an
     * "Uncached" item, or a file that is an archive rather than a video.
     */
    fun sharperCause(cause: PlayerErrorCause?, httpStatus: Int?, uncached: Boolean, notVideoFile: Boolean): PlayerErrorCause? =
        when {
            notVideoFile && (cause == null || cause == PlayerErrorCause.NotVideo) -> PlayerErrorCause.NotVideoFile
            uncached && (cause == PlayerErrorCause.ServerSilent ||
                (cause == PlayerErrorCause.ServerRefused && httpStatus != null && httpStatus in 500..599)) ->
                PlayerErrorCause.DebridUncached
            else -> null
        }

    /** The player has waited at least [STALL_CHECK_MS] since [sinceMs] while a server refused every connection. */
    fun stallIsUnreachable(waiting: Boolean, sinceMs: Long, nowMs: Long, unreachableSince: Boolean): Boolean =
        waiting && sinceMs > 0L && nowMs - sinceMs >= STALL_CHECK_MS && unreachableSince

    /** The same wait while the servers kept answering with a server error. */
    fun stallIsServerError(waiting: Boolean, sinceMs: Long, nowMs: Long, serverError: Int?): Boolean =
        waiting && sinceMs > 0L && nowMs - sinceMs >= STALL_CHECK_MS && serverError != null && serverError >= 500

    /**
     * A start that received the film but stalled going for the index, on a server proven to send every file only from
     * its beginning. A start that already left the index out is judged by the slow and silent checks instead.
     */
    fun sourceCannotJump(indexJumpTriedOnNoRangeLink: Boolean, bytesLoaded: Long): Boolean =
        indexJumpTriedOnNoRangeLink && bytesLoaded > SILENT_MAX_BYTES

    /** Half of what the film needs or less: no source with a short burst of bad luck delivers that little. */
    fun provenSlow(bitsPerSecond: Long, filmBitsPerSecond: Long?): Boolean =
        filmBitsPerSecond != null && filmBitsPerSecond > 0L && bitsPerSecond >= 0L && bitsPerSecond * 2L < filmBitsPerSecond

    /**
     * Seconds a 429 or 503 asks Arc to wait, from its Retry-After header: whole seconds or an HTTP date. Null when
     * the header is missing, unreadable or in the past.
     */
    fun retryAfterSeconds(value: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        text.toLongOrNull()?.let { return it.takeIf { s -> s > 0L } }
        val atMs = runCatching {
            java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(text)?.time
        }.getOrNull() ?: return null
        return ((atMs - nowMs) / 1_000L).takeIf { it > 0L }
    }

    /** "40 s", "31 min", "2 h": numbers and units only. */
    fun waitText(seconds: Long): String = when {
        seconds < 90L -> "$seconds s"
        seconds < 90L * 60L -> "${(seconds + 30L) / 60L} min"
        else -> "${(seconds + 1_800L) / 3_600L} h"
    }

    /** A playlist the server answered with no bytes at all: nothing Arc asked for could make it empty. */
    fun isEmptyPlaylist(manifestMalformed: Boolean, lastFailedLoadWasManifest: Boolean, manifestBytes: Long?): Boolean =
        manifestMalformed && lastFailedLoadWasManifest && manifestBytes == 0L

    /** More than a stalled start, but over the whole start-up wait less than the film itself needs to keep playing. */
    fun isSlowSource(bytesLoaded: Long, elapsedMs: Long, filmBitsPerSecond: Long?): Boolean {
        if (filmBitsPerSecond == null || filmBitsPerSecond <= 0L) return false
        if (elapsedMs < SLOW_MIN_ELAPSED_MS || bytesLoaded <= SILENT_MAX_BYTES) return false
        return bitsPerSecond(bytesLoaded, elapsedMs) < filmBitsPerSecond
    }

    fun bitsPerSecond(bytes: Long, elapsedMs: Long): Long = if (elapsedMs <= 0L) 0L else bytes * 8L * 1_000L / elapsedMs

    /** A file's average rate from its size and the title's running time; null when either is missing or too short. */
    fun filmBitsPerSecond(sizeBytes: Long?, runtimeMinutes: Int?): Long? {
        if (sizeBytes == null || sizeBytes <= 0L || runtimeMinutes == null || runtimeMinutes < MIN_RUNTIME_MINUTES) return null
        return sizeBytes * 8L / (runtimeMinutes * 60L)
    }

    /** An MPV start that failed on the connection itself, read from its log: the server refused, closed or can't be found. */
    fun forMpvLoadFailure(logLine: String?): PlayerErrorCause? {
        val log = logLine?.lowercase() ?: return null
        return PlayerErrorCause.ServerUnreachable.takeIf { MPV_CONNECTION_FAILURE.containsMatchIn(log) }
    }

    /** "25 KB", "8 MB", "1.2 GB": numbers and units only, so it needs no translation. */
    fun sizeText(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> String.format(Locale.ROOT, "%.1f GB", bytes / 1_000_000_000.0)
        bytes >= 1_000_000L -> "${(bytes + 500_000L) / 1_000_000L} MB"
        else -> "${((bytes + 999L) / 1_000L).coerceAtLeast(1L)} KB"
    }

    /** "6 Mbit/s", "0.8 Mbit/s". */
    fun rateText(bitsPerSecond: Long): String {
        val mbit = bitsPerSecond / 1_000_000.0
        return if (mbit >= 10.0) "${Math.round(mbit)} Mbit/s" else String.format(Locale.ROOT, "%.1f Mbit/s", mbit)
    }

    const val SILENT_MAX_BYTES = 256L * 1024L
    const val STALL_CHECK_MS = 10_000L
    private const val SLOW_MIN_ELAPSED_MS = 5_000L
    private const val MIN_RUNTIME_MINUTES = 20

    private val MPV_CONNECTION_FAILURE = Regex(
        "connection refused|connection reset|connection closed|broken pipe|failed to resolve|name or service not known|" +
            "no address associated|network is unreachable|tls: |ssl: |handshake"
    )

    /** "3840 × 2160 · HEVC · 59.94 fps": only numbers and codec names, so it needs no translation. */
    fun formatSummary(width: Int, height: Int, sampleMimeType: String?, frameRate: Float, profile: String? = null, codecLabel: String? = null): String? {
        val parts = buildList {
            if (width > 0 && height > 0) add("$width × $height")
            (codecLabel ?: codecName(sampleMimeType)?.let { if (profile != null) "$it $profile" else it })?.let { add(it) }
            if (frameRate > 0f) {
                val rounded = Math.round(frameRate * 100f) / 100f
                val text = if (rounded % 1f == 0f) rounded.toInt().toString() else String.format(Locale.ROOT, "%.2f", rounded).trimEnd('0')
                add("$text fps")
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun codecName(sampleMimeType: String?): String? = when (sampleMimeType?.lowercase(Locale.ROOT)) {
        null -> null
        "video/hevc" -> "HEVC"
        "video/avc" -> "H.264"
        "video/av01" -> "AV1"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/dolby-vision" -> "Dolby Vision"
        "video/mpeg2" -> "MPEG-2"
        "video/wvc1", "video/vc1" -> "VC-1"
        "video/mp4v-es" -> "MPEG-4"
        "video/divx" -> "DivX"
        else -> null
    }

    fun factsLine(vararg parts: String?): String? =
        parts.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.takeIf { it.isNotEmpty() }?.joinToString(" · ")

    fun causeClasses(error: Throwable): List<String> =
        generateSequence(error) { it.cause.takeIf { cause -> cause !== it } }.take(8).map { it.javaClass.name }.toList()

    private const val UNKNOWN_HOST = "java.net.UnknownHostException"

    private val CONNECT_TIMEOUT_TEXT = listOf("failed to connect", "connect timed out", "handshake timed out")
    private val UNCACHED = Regex("\\buncached\\b",RegexOption.IGNORE_CASE)
    private val NOT_VIDEO_EXTENSIONS = setOf("zip", "zipx", "rar", "7z", "exe", "lnk", "scr")

    private val UNREACHABLE = setOf(
        "java.net.ConnectException",
        UNKNOWN_HOST,
        "java.net.NoRouteToHostException",
    )
}

internal fun httpErrorCard(
    context: Context,
    code: Int,
    source: String?,
    fromWatchdog: Boolean = false,
    evidence: RefusalEvidence = RefusalEvidence.NONE,
    retryAfterSeconds: Long? = null,
): PlayerErrorCard? {
    val cause = PlayerErrorCauses.forHttpStatus(code, evidence) ?: return null
    val wait = retryAfterSeconds?.takeIf { code == 429 }?.let(PlayerErrorCauses::waitText)
    val (title, message) = when (httpCardText(code, evidence)) {
        HttpCardText.Limit -> R.string.player_error_card_limit_title to
            (wait?.let { context.getString(R.string.player_error_card_limit_wait, it) } ?: context.getString(R.string.player_error_card_limit))
        HttpCardText.Bandwidth -> R.string.player_error_card_limit_title to context.getString(R.string.player_error_card_bandwidth, code)
        HttpCardText.Expired -> R.string.player_error_card_expired_title to context.getString(R.string.player_error_card_expired, code)
        HttpCardText.Gone -> R.string.player_error_card_gone_title to context.getString(R.string.player_error_card_gone, code)
        HttpCardText.Fault -> R.string.player_error_card_fault_title to context.getString(R.string.player_error_card_fault, code)
        HttpCardText.Blocked -> R.string.player_error_card_blocked_title to context.getString(R.string.player_error_card_blocked, code)
        HttpCardText.Incomplete -> R.string.player_error_card_incomplete_title to
            context.getString(R.string.player_error_card_incomplete, incompleteFileHeld(evidence).orEmpty())
    }
    return PlayerErrorCard(
        cause, context.getString(title), message,
        PlayerErrorCauses.factsLine(source, "HTTP $code", wait?.let { "Retry-After $it" }), fromWatchdog,
        httpStatus = code
    )
}

/** "7.1 GB": how much of the file the provider holds, at most its length and never past the start it refused. */
internal fun incompleteFileHeld(evidence: RefusalEvidence): String? =
    evidence.serverLength?.takeIf { evidence.pastEnd416 }
        ?.let { length -> evidence.requestedStart?.let { minOf(it, length) } ?: length }
        ?.let(PlayerErrorCauses::sizeText)

internal enum class HttpCardText { Limit, Bandwidth, Expired, Gone, Fault, Blocked, Incomplete }

internal fun httpCardText(code: Int, evidence: RefusalEvidence = RefusalEvidence.NONE): HttpCardText = when {
    code == 416 && evidence.pastEnd416 && evidence.serverLength != null -> HttpCardText.Incomplete
    code == 429 -> HttpCardText.Limit
    code == 509 -> HttpCardText.Bandwidth
    code == 401 || PlayerErrorCauses.ranOutInPause(code, evidence) -> HttpCardText.Expired
    code == 404 || code == 410 -> HttpCardText.Gone
    code >= 500 || code == 416 -> HttpCardText.Fault
    else -> HttpCardText.Blocked
}

internal fun silentServerCard(
    context: Context,
    seconds: Int,
    source: String?,
    fromWatchdog: Boolean,
    bytesLoaded: Long = 0L,
): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.ServerSilent,
        context.getString(R.string.player_error_card_silent_title),
        context.getString(R.string.player_error_card_silent, seconds),
        PlayerErrorCauses.factsLine(
            source,
            bytesLoaded.takeIf { it > 0L }?.let(PlayerErrorCauses::sizeText),
            context.getString(R.string.player_error_facts_no_answer),
            context.getString(R.string.player_error_facts_seconds, seconds)
        ),
        fromWatchdog
    )

internal fun slowSourceCard(
    context: Context,
    bytesLoaded: Long,
    elapsedMs: Long,
    filmBitsPerSecond: Long,
    source: String?,
    ownEngine: Boolean = false,
): PlayerErrorCard {
    val seconds = (elapsedMs / 1_000L).toInt()
    val rate = PlayerErrorCauses.bitsPerSecond(bytesLoaded, elapsedMs)
    val got = PlayerErrorCauses.rateText(rate)
    val needs = PlayerErrorCauses.rateText(filmBitsPerSecond)
    val proven = !ownEngine && PlayerErrorCauses.provenSlow(rate, filmBitsPerSecond)
    return PlayerErrorCard(
        PlayerErrorCause.SourceSlow,
        context.getString(if (proven) R.string.player_check_slow_title else R.string.player_error_card_slow_title),
        if (proven) context.getString(R.string.player_check_slow, got, needs)
        else context.getString(R.string.player_error_card_slow, PlayerErrorCauses.sizeText(bytesLoaded), seconds, got, needs),
        PlayerErrorCauses.factsLine(source, got, context.getString(R.string.player_error_facts_seconds, seconds)),
        fromWatchdog = true,
        proven = proven
    )
}

/** Measured while the film stopped to buffer, when the player keeps asking for more. */
internal fun slowDeliveryCard(context: Context, bitsPerSecond: Long, filmBitsPerSecond: Long, source: String?, seconds: Int): PlayerErrorCard {
    val got = PlayerErrorCauses.rateText(bitsPerSecond)
    return PlayerErrorCard(
        PlayerErrorCause.SlowDelivery,
        context.getString(R.string.player_check_slow_title),
        context.getString(R.string.player_check_slow, got, PlayerErrorCauses.rateText(filmBitsPerSecond)),
        PlayerErrorCauses.factsLine(source, got, context.getString(R.string.player_error_facts_seconds, seconds)),
        proven = true
    )
}

internal fun slowEverywhereCard(context: Context, everywhere: SlowEverywhere, filmBitsPerSecond: Long, fromWatchdog: Boolean): PlayerErrorCard {
    val fastest = PlayerErrorCauses.rateText(everywhere.fastestBitsPerSecond)
    return PlayerErrorCard(
        PlayerErrorCause.SlowEverywhere,
        context.getString(R.string.player_check_slow_everywhere_title),
        context.getString(
            R.string.player_check_slow_everywhere, everywhere.sources, fastest, PlayerErrorCauses.rateText(filmBitsPerSecond)
        ),
        PlayerErrorCauses.factsLine(everywhere.hosts.joinToString(", "), fastest),
        fromWatchdog = fromWatchdog,
        proven = true
    )
}

internal fun torrentDeadCard(context: Context, dead: DeadSwarm, fromWatchdog: Boolean = false): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.TorrentDead,
        context.getString(R.string.player_check_torrent_dead_title),
        context.getString(R.string.player_check_torrent_dead, (dead.coveredMs / 1_000L).toInt()),
        PlayerErrorCauses.factsLine(
            "Torrent",
            context.getString(R.string.player_torrent_peer_info, dead.seeds, dead.peers),
            "0 B/s".takeIf { dead.nothingSent }
        ),
        fromWatchdog = fromWatchdog
    )

internal fun torrentSlowCard(context: Context, swarm: ThinSwarm, filmBitsPerSecond: Long, fromWatchdog: Boolean = false): PlayerErrorCard {
    val got = PlayerErrorCauses.rateText(swarm.bitsPerSecond)
    return PlayerErrorCard(
        PlayerErrorCause.TorrentSlow,
        context.getString(R.string.player_check_slow_title),
        context.getString(R.string.player_check_slow, got, PlayerErrorCauses.rateText(filmBitsPerSecond)),
        PlayerErrorCauses.factsLine("Torrent", context.getString(R.string.player_torrent_peer_info, swarm.seeds, swarm.peers), got),
        fromWatchdog = fromWatchdog,
        proven = true
    )
}

internal fun emptyPlaylistCard(context: Context, source: String?, fromWatchdog: Boolean = false): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.EmptyPlaylist,
        context.getString(R.string.player_error_card_empty_playlist_title),
        context.getString(R.string.player_error_card_empty_playlist),
        PlayerErrorCauses.factsLine(source, "HTTP 200", "0 KB"),
        fromWatchdog
    )

internal fun storageFullCard(context: Context, boxFull: Boolean): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.StorageFull,
        context.getString(R.string.player_error_card_storage_title),
        context.getString(R.string.player_error_torrent_no_space),
        PlayerErrorCauses.factsLine("Torrent", "No space left on device"),
        proven = boxFull
    )

/** The box has no hardware decoder for the film's video, and its software decoding fell behind or never showed a picture. */
internal fun boxSoftwareCard(context: Context, format: Format?, droppedPercent: Int?, source: String?, fromWatchdog: Boolean): PlayerErrorCard {
    val codec = PlayerErrorCauses.codecName(format?.sampleMimeType) ?: format?.sampleMimeType.orEmpty()
    val unusual = UnusualVideoProfile.of(format?.codecs)
    val summary = format?.let {
        PlayerErrorCauses.formatSummary(it.width, it.height, it.sampleMimeType, it.frameRate, codecLabel = unusual?.label)
    }
    return PlayerErrorCard(
        PlayerErrorCause.BoxTooSlow,
        context.getString(R.string.player_error_card_box_title),
        when (unusual) {
            UnusualVideoProfile.HevcRangeExtensions -> context.getString(R.string.player_error_card_box_rext_slow)
            UnusualVideoProfile.H264TenBit -> context.getString(R.string.player_error_card_box_hi10p)
            null -> context.getString(R.string.player_error_card_box_software, codec)
        },
        PlayerErrorCauses.factsLine(source, summary, droppedPercent?.let { "$it% dropped" }),
        fromWatchdog,
        proven = true
    )
}

internal fun noRangesCard(context: Context, source: String?, bytesLoaded: Long): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.NoRanges,
        context.getString(R.string.player_error_card_no_ranges_title),
        context.getString(R.string.player_error_card_no_ranges),
        PlayerErrorCauses.factsLine(source, PlayerErrorCauses.sizeText(bytesLoaded)),
        fromWatchdog = true
    )

internal fun unreachableServerCard(context: Context, source: String?, fromWatchdog: Boolean): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.ServerUnreachable,
        context.getString(R.string.player_error_card_unreachable_title),
        context.getString(R.string.player_error_card_unreachable),
        PlayerErrorCauses.factsLine(source, context.getString(R.string.player_error_facts_no_connection)),
        fromWatchdog
    )

internal fun uncachedItemCard(context: Context, card: PlayerErrorCard): PlayerErrorCard =
    card.copy(
        cause = PlayerErrorCause.DebridUncached,
        title = context.getString(R.string.player_error_card_uncached_title),
        message = context.getString(R.string.player_error_card_uncached),
    )

internal fun notVideoFileCard(context: Context, fileName: String, source: String?, fromWatchdog: Boolean): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.NotVideoFile,
        context.getString(R.string.player_error_card_not_video_title),
        context.getString(R.string.player_error_card_not_video),
        PlayerErrorCauses.factsLine(source, fileName),
        fromWatchdog
    )

internal fun boxCannotDecodeCard(
    context: Context,
    format: Format?,
    source: String?,
    fromWatchdog: Boolean,
    proven: Boolean = false,
): PlayerErrorCard {
    val unusual = UnusualVideoProfile.of(format?.codecs)
    val summary = format?.let {
        PlayerErrorCauses.formatSummary(it.width, it.height, it.sampleMimeType, it.frameRate, if (unusual == null) VideoProfiles.rareProfile(it.codecs) else null, unusual?.label)
    }
    val softwareTooSlow = unusual == UnusualVideoProfile.HevcRangeExtensions &&
        !com.nuvio.tv.core.player.SoftwareDecodeSpeed.boxKeepsUp
    val text = BoxCardText.choose(unusual, summary != null, format?.width ?: 0, format?.height ?: 0, softwareTooSlow)
    val message = when (text) {
        BoxCardText.RangeExtensionsTooSlow -> context.getString(R.string.player_error_card_box_rext_slow)
        BoxCardText.RangeExtensions -> context.getString(R.string.player_error_card_box_rext)
        BoxCardText.TenBitH264 -> context.getString(R.string.player_error_card_box_hi10p)
        BoxCardText.NoDetail -> context.getString(R.string.player_error_card_box_no_detail)
        BoxCardText.AskFor1080p -> context.getString(R.string.player_error_card_box_large, summary)
        BoxCardText.AnotherCopy -> context.getString(R.string.player_error_card_box, summary)
    }
    return PlayerErrorCard(
        PlayerErrorCause.BoxCannotDecode,
        context.getString(R.string.player_error_card_box_title),
        message,
        PlayerErrorCauses.factsLine(source, summary),
        fromWatchdog,
        proven = proven
    )
}

/** Video profiles few TV boxes decode, read from the codecs string (RFC 6381), so the card can name them. */
internal enum class UnusualVideoProfile(val label: String) {
    HevcRangeExtensions("HEVC Range Extensions"),
    H264TenBit("H.264 10-bit");

    companion object {
        fun of(codecs: String?): UnusualVideoProfile? {
            for (entry in codecs.orEmpty().split(',')) {
                val parts = entry.trim().lowercase(java.util.Locale.ROOT).split('.')
                if (parts.size < 2) continue
                when (parts[0]) {
                    // hvc1.<profile space A-C, optional><profile idc>...: profile 4 is Range Extensions.
                    "hvc1", "hev1" -> if (parts[1].trimStart('a', 'b', 'c') == "4") return HevcRangeExtensions
                    // avc1.PPCCLL in hex: profile 110 (0x6E) is High 10.
                    "avc1", "avc3" -> if (parts[1].length >= 2 && parts[1].substring(0, 2) == "6e") return H264TenBit
                }
            }
            return null
        }

        /** Either edge past 1080p's, so a portrait 1080 x 1920 file is not taken for one bigger than 1080p. */
        fun isAbove1080p(width: Int, height: Int): Boolean =
            maxOf(width, height) > 1920 || minOf(width, height) > 1088
    }
}

/** Which text the box card shows: a named profile first, then the size advice. */
internal enum class BoxCardText {
    RangeExtensionsTooSlow, RangeExtensions, TenBitH264, NoDetail, AskFor1080p, AnotherCopy;

    companion object {
        fun choose(
            unusual: UnusualVideoProfile?,
            hasSummary: Boolean,
            width: Int,
            height: Int,
            softwareTooSlow: Boolean = false
        ): BoxCardText = when {
            unusual == UnusualVideoProfile.HevcRangeExtensions && softwareTooSlow -> RangeExtensionsTooSlow
            unusual == UnusualVideoProfile.HevcRangeExtensions -> RangeExtensions
            unusual == UnusualVideoProfile.H264TenBit -> TenBitH264
            !hasSummary -> NoDetail
            UnusualVideoProfile.isAbove1080p(width, height) -> AskFor1080p
            else -> AnotherCopy
        }
    }
}

internal fun pictureUnreadableCard(context: Context, source: String?): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.PictureUnreadable,
        context.getString(R.string.player_error_card_unreadable_title),
        context.getString(R.string.player_error_startup_video_track_unreadable),
        PlayerErrorCauses.factsLine(source),
        fromWatchdog = true
    )

internal fun providerNoticeCard(context: Context, source: String?): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.ProviderNotice,
        context.getString(R.string.player_error_card_notice_title),
        context.getString(R.string.player_error_card_notice),
        PlayerErrorCauses.factsLine(source)
    )

/** An episode that plays a file far longer than the episode: the source likely sent another title. */
internal fun wrongLengthCard(context: Context, fileMinutes: Long, episodeMinutes: Long, source: String?): PlayerErrorCard =
    PlayerErrorCard(
        PlayerErrorCause.ProviderNotice,
        context.getString(R.string.player_check_wrong_length_title),
        context.getString(R.string.player_check_wrong_length, fileMinutes, episodeMinutes),
        PlayerErrorCauses.factsLine(source, "$fileMinutes min", "$episodeMinutes min expected")
    )

/** The card for a fatal player error, or null when Arc cannot prove where the problem comes from. */
@OptIn(UnstableApi::class)
internal fun PlaybackException.errorCard(
    context: Context,
    source: String?,
    lastLoadErrorClasses: List<String>,
    lastLoadErrorMs: Long?,
    bytesLoaded: Long,
    evidence: RefusalEvidence = RefusalEvidence.NONE,
    nameLookupIsTheSources: Boolean = false,
    lastLoadConnectFailed: Boolean = false,
    failedManifestBytes: Long? = null,
    decodeProof: (Format?) -> Boolean = { true },
): PlayerErrorCard? {
    findInvalidResponseCodeException()?.let {
        val retryAfter = PlayerErrorCauses.retryAfterSeconds(it.headerFields.retryAfterHeader())
        return httpErrorCard(context, it.responseCode, source, evidence = evidence, retryAfterSeconds = retryAfter)
    }
    val malformed = errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
    if (PlayerErrorCauses.isEmptyPlaylist(malformed, failedManifestBytes != null, failedManifestBytes)) {
        return emptyPlaylistCard(context, source)
    }
    if (findCause<androidx.media3.exoplayer.source.UnrecognizedInputFormatException>() != null) {
        return PlayerErrorCard(
            PlayerErrorCause.NotVideo,
            context.getString(R.string.player_error_card_not_video_title),
            context.getString(R.string.player_error_card_not_video),
            PlayerErrorCauses.factsLine(source)
        )
    }
    val renderer = this as? ExoPlaybackException
    val videoRenderer = renderer?.type == ExoPlaybackException.TYPE_RENDERER &&
        MimeTypes.isVideo(renderer.rendererFormat?.sampleMimeType)
    val boxSaidNo = errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
        errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
        (videoRenderer && renderer?.rendererFormatSupport != C.FORMAT_HANDLED) ||
        failedOnUnusualProfile(errorCode, videoRenderer, renderer?.rendererFormat?.codecs)
    if (boxSaidNo && (videoRenderer || renderer?.rendererFormat == null)) {
        val listSaysNo = errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
            errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            (videoRenderer && renderer?.rendererFormatSupport?.let { it in DECODER_LIST_SAYS_NO } == true)
        val format = renderer?.rendererFormat?.takeIf { videoRenderer }
        return boxCannotDecodeCard(context, format, source, fromWatchdog = false, proven = listSaysNo && decodeProof(format))
    }
    val ownClasses = PlayerErrorCauses.causeClasses(this)
    if (PlayerErrorCauses.isNameNotFound(ownClasses, nameLookupIsTheSources)) {
        return unreachableServerCard(context, source, fromWatchdog = false)
    }
    val classes = ownClasses + lastLoadErrorClasses
    val connectFailed = lastLoadConnectFailed || PlayerErrorCauses.isConnectFailure(this)
    return when (PlayerErrorCauses.forLoadFailure(classes, bytesLoaded, connectFailed)) {
        PlayerErrorCause.ServerUnreachable -> unreachableServerCard(context, source, fromWatchdog = false)
        PlayerErrorCause.ServerSilent -> lastLoadErrorMs?.takeIf { it >= 1_000L }
            ?.let { silentServerCard(context, (it / 1_000L).toInt(), source, fromWatchdog = false, bytesLoaded = bytesLoaded) }
        else -> null
    }
}

/** A decoder the box offered for a profile few TV chips handle, which then failed on it: still the box, not the source. */
internal fun failedOnUnusualProfile(errorCode: Int, videoRenderer: Boolean, codecs: String?): Boolean =
    videoRenderer && errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && UnusualVideoProfile.of(codecs) != null

/** What the box's own decoder list answered for the film's video: no decoder, or none for its size, profile or rate. */
internal val DECODER_LIST_SAYS_NO = setOf(
    C.FORMAT_EXCEEDS_CAPABILITIES,
    C.FORMAT_UNSUPPORTED_SUBTYPE,
    C.FORMAT_UNSUPPORTED_TYPE,
)

internal fun Map<String, List<String>>?.retryAfterHeader(): String? =
    this?.entries?.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value?.firstOrNull()
