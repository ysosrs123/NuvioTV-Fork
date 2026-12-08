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
         * A server fault (5xx) names its cause but keeps Send: Arc should have moved on by itself. A 428 keeps it
         * too: the server asks for something in the request, which Arc cannot rule out as its own. So does a 400,
         * which only has a card for a link that ran out in a pause: Arc could have asked for a fresh link.
         */
        fun blocksSend(cause: PlayerErrorCause, httpStatus: Int? = null): Boolean = when (cause) {
            PlayerErrorCause.ProviderNotice,
            PlayerErrorCause.Limit,
            PlayerErrorCause.ServerUnreachable,
            PlayerErrorCause.DebridUncached,
            PlayerErrorCause.NotVideoFile -> true
            PlayerErrorCause.ServerRefused ->
                httpStatus == null || (httpStatus !in 500..599 && httpStatus != 428 && httpStatus != 400)
            else -> false
        }

        fun sourceKey(addonName: String?, link: String?): String {
            val addon = addonName?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return if (addon.isNotEmpty()) "addon:$addon" else "link:${link.orEmpty()}"
        }
    }
}

internal fun PlayerErrorCard.blocksSend(): Boolean = OutsideFailureStreak.blocksSend(cause, httpStatus)

internal fun PlayerErrorCard.applySendRule(
    sourceKey: String?,
    streak: OutsideFailureStreak,
    title: String? = null,
    link: String? = sourceKey,
): PlayerErrorCard {
    if (!blocksSend()) return this
    val counted = streak.count(cause, sourceKey, title, link)
    return copy(sendAllowed = counted.sendBack, counted = counted.forReport)
}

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
            if (card.blocksSend()) streak.record(card.cause, streakKey, title, link = sourceKey)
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
        429 -> PlayerErrorCause.Limit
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
    /**
     * A start that received the film but stalled going for the index, on a server proven to send every file only from
     * its beginning. A start that already left the index out is judged by the slow and silent checks instead.
     */
    fun sourceCannotJump(indexJumpTriedOnNoRangeLink: Boolean, bytesLoaded: Long): Boolean =
        indexJumpTriedOnNoRangeLink && bytesLoaded > SILENT_MAX_BYTES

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
    fun formatSummary(width: Int, height: Int, sampleMimeType: String?, frameRate: Float): String? {
        val parts = buildList {
            if (width > 0 && height > 0) add("$width × $height")
            codecName(sampleMimeType)?.let(::add)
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
): PlayerErrorCard? {
    val cause = PlayerErrorCauses.forHttpStatus(code, evidence) ?: return null
    val (title, message) = when (httpCardText(code, evidence)) {
        HttpCardText.Limit -> R.string.player_error_card_limit_title to context.getString(R.string.player_error_card_limit)
        HttpCardText.Expired -> R.string.player_error_card_expired_title to context.getString(R.string.player_error_card_expired, code)
        HttpCardText.Gone -> R.string.player_error_card_gone_title to context.getString(R.string.player_error_card_gone, code)
        HttpCardText.Fault -> R.string.player_error_card_fault_title to context.getString(R.string.player_error_card_fault, code)
        HttpCardText.Blocked -> R.string.player_error_card_blocked_title to context.getString(R.string.player_error_card_blocked, code)
        HttpCardText.Incomplete -> R.string.player_error_card_incomplete_title to
            context.getString(R.string.player_error_card_incomplete, incompleteFileHeld(evidence).orEmpty())
    }
    return PlayerErrorCard(
        cause, context.getString(title), message, PlayerErrorCauses.factsLine(source, "HTTP $code"), fromWatchdog,
        httpStatus = code
    )
}

/** "7.1 GB": how much of the file the provider holds, at most its length and never past the start it refused. */
internal fun incompleteFileHeld(evidence: RefusalEvidence): String? =
    evidence.serverLength?.takeIf { evidence.pastEnd416 }
        ?.let { length -> evidence.requestedStart?.let { minOf(it, length) } ?: length }
        ?.let(PlayerErrorCauses::sizeText)

internal enum class HttpCardText { Limit, Expired, Gone, Fault, Blocked, Incomplete }

internal fun httpCardText(code: Int, evidence: RefusalEvidence = RefusalEvidence.NONE): HttpCardText = when {
    code == 416 && evidence.pastEnd416 && evidence.serverLength != null -> HttpCardText.Incomplete
    code == 429 -> HttpCardText.Limit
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
): PlayerErrorCard {
    val seconds = (elapsedMs / 1_000L).toInt()
    val got = PlayerErrorCauses.rateText(PlayerErrorCauses.bitsPerSecond(bytesLoaded, elapsedMs))
    val needs = PlayerErrorCauses.rateText(filmBitsPerSecond)
    return PlayerErrorCard(
        PlayerErrorCause.SourceSlow,
        context.getString(R.string.player_error_card_slow_title),
        context.getString(R.string.player_error_card_slow, PlayerErrorCauses.sizeText(bytesLoaded), seconds, got, needs),
        PlayerErrorCauses.factsLine(source, got, context.getString(R.string.player_error_facts_seconds, seconds)),
        fromWatchdog = true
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

internal fun boxCannotDecodeCard(context: Context, format: Format?, source: String?, fromWatchdog: Boolean): PlayerErrorCard {
    val summary = format?.let { PlayerErrorCauses.formatSummary(it.width, it.height, it.sampleMimeType, it.frameRate) }
    return PlayerErrorCard(
        PlayerErrorCause.BoxCannotDecode,
        context.getString(R.string.player_error_card_box_title),
        if (summary != null) context.getString(R.string.player_error_card_box, summary)
        else context.getString(R.string.player_error_card_box_no_detail),
        PlayerErrorCauses.factsLine(source, summary),
        fromWatchdog
    )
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
): PlayerErrorCard? {
    findInvalidResponseCodeException()?.let { return httpErrorCard(context, it.responseCode, source, evidence = evidence) }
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
        (videoRenderer && renderer?.rendererFormatSupport != C.FORMAT_HANDLED)
    if (boxSaidNo && (videoRenderer || renderer?.rendererFormat == null)) {
        return boxCannotDecodeCard(context, renderer?.rendererFormat?.takeIf { videoRenderer }, source, fromWatchdog = false)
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
