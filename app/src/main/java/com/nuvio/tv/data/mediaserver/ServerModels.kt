package com.nuvio.tv.data.mediaserver

import com.nuvio.tv.core.player.FrameRateUtils
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.Subtitle
import java.text.Collator
import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.serialization.Serializable

@Serializable
enum class ServerMediaKind(val contentType: String) {
    MOVIE("movie"),
    SERIES("series"),
    COLLECTION("collection"),
    MIXED("mixed");

    companion object {
        fun fromContentType(type: String?): ServerMediaKind? = when (type?.trim()?.lowercase()) {
            "movie", "film" -> MOVIE
            "series", "show", "tv" -> SERIES
            else -> null
        }
    }
}

fun ServerMediaKind.domainType(): ContentType = when (this) {
    ServerMediaKind.MOVIE -> ContentType.MOVIE
    ServerMediaKind.SERIES -> ContentType.SERIES
    ServerMediaKind.COLLECTION,
    ServerMediaKind.MIXED -> ContentType.UNKNOWN
}

@Serializable
data class ServerLibrary(
    val id: String,
    val name: String,
    val kind: ServerMediaKind,
    val selected: Boolean = true
) {
    fun holds(kind: ServerMediaKind): Boolean =
        this.kind == kind || (this.kind == ServerMediaKind.MIXED && (kind == ServerMediaKind.MOVIE || kind == ServerMediaKind.SERIES))
}

/** A row from the server's own home page, shown on Nuvio Home next to the libraries. */
@Serializable
data class ServerHomeRow(
    val id: String,
    val title: String,
    val kind: ServerMediaKind,
    /** Shown in the app's own words after [title]; null for a row the server names itself. */
    val label: ServerHomeRowLabel? = null,
    /** The library the row draws from; the row stays off Home while that library is unticked. */
    val libraryId: String? = null,
    /** A row of next episodes, which leaves out the shows Continue watching already shows. */
    val skipsContinueWatching: Boolean = false
)

@Serializable
enum class ServerHomeRowLabel { RECENTLY_ADDED, NEXT_UP }

const val SERVER_NEXT_UP_ROW = "nextup"

data class ServerAddresses(val address: String, val alternateAddress: String?)

@Serializable
data class ServerConnection(
    val id: String,
    val providerId: String,
    val name: String,
    val address: String,
    val remoteServerId: String,
    val remoteUserId: String,
    val userName: String,
    val credentialRef: String,
    val libraries: List<ServerLibrary> = emptyList(),
    val enabled: Boolean = true,
    val useCatalogMetadata: Boolean = false,
    /** Auto-play plays from this server first when it has the title. This device only. */
    val autoPlayFirst: Boolean = false,
    val importContinueWatching: Boolean = true,
    val alternateAddress: String? = null,
    val lastGoodAddress: String? = null,
    val tlsPins: Map<String, String> = emptyMap(),
    /** Null: never renamed. Empty: renamed and reset, so other devices drop their name too. */
    val displayName: String? = null,
    val homeRows: List<ServerHomeRow> = emptyList(),
    val showHomeRows: Boolean = true,
    /** False for a server with no Home rows of its own; null until checked. */
    val offersHomeRows: Boolean? = null,
    /** The account's import_watch_state for this server as other apps set it, sent back unchanged. */
    val syncedImportWatchState: Boolean? = null,
    /** Unticked libraries the user in use cannot see, so they are still off for one who can. This device only. */
    val untickedUnseen: Set<String> = emptySet()
) {
    val shownName: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: name

    val isRenamed: Boolean
        get() = shownName != name

    val selectedLibraries: List<ServerLibrary>
        get() = libraries.filter { it.selected }

    /**
     * Every library that holds [kind], ticked or not, for search and stream matching; the ticks only
     * choose Home rows. A library of movies and shows comes back narrowed to [kind].
     */
    fun librariesHolding(kind: ServerMediaKind): List<ServerLibrary> =
        libraries.filter { it.holds(kind) }.map { if (it.kind == kind) it else it.copy(kind = kind) }
}

const val SERVER_DISPLAY_NAME_MAX_LENGTH = 30

private val WHITESPACE = Regex("\\s+")

/** Cleans a typed server name; null means the server's own name is used. */
fun serverDisplayName(input: String?, serverName: String): String? {
    val cleaned = input.orEmpty()
        .replace(WHITESPACE, " ")
        .trim()
        .take(SERVER_DISPLAY_NAME_MAX_LENGTH)
        .let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        .trim()
    return cleaned.takeIf { it.isNotEmpty() && it != serverName }
}

class ServerSession(
    val connection: ServerConnection,
    val token: String,
    val address: String = connection.address
) {
    override fun toString(): String = "ServerSession(connection=${connection.id})"
}

class ServerSignIn(
    val address: String,
    val serverName: String,
    val serverId: String,
    val userId: String,
    val userName: String,
    val token: String
) {
    override fun toString(): String = "ServerSignIn(serverId=$serverId)"
}

class ServerQuickConnect(
    val address: String,
    val serverName: String,
    val serverId: String?,
    val code: String,
    internal val secret: String,
    val expiresAtMs: Long
) {
    override fun toString(): String = "ServerQuickConnect(serverId=$serverId)"
}

data class ServerItemRef(
    val connectionId: String,
    val itemId: String
) {
    fun encode(): String = "$PREFIX$connectionId:${itemId.escapeSegment()}"

    companion object {
        private const val PREFIX = "srv1:"

        fun isServerId(id: String?): Boolean = id?.startsWith(PREFIX) == true

        fun parse(id: String?): ServerItemRef? {
            if (id == null || !id.startsWith(PREFIX)) return null
            val body = id.removePrefix(PREFIX)
            val separator = body.indexOf(':')
            if (separator <= 0 || separator == body.lastIndex) return null
            val itemId = body.substring(separator + 1).unescapeSegment() ?: return null
            return ServerItemRef(connectionId = body.substring(0, separator), itemId = itemId)
        }
    }
}

private fun String.escapeSegment(): String = replace("%", "%25").replace(":", "%3A")

private fun String.unescapeSegment(): String? {
    if (':' in this) return null
    return replace("%3A", ":", ignoreCase = true).replace("%25", "%")
}

data class ServerPlaybackTarget(
    val item: ServerItemRef,
    val mediaSourceId: String?
) {
    fun key(): String = "${item.encode()}:${mediaSourceId.orEmpty()}"
}

data class ServerPage<T>(
    val items: List<T>,
    val totalCount: Int?
)

data class ServerTitle(
    val preview: MetaPreview,
    val externalIds: TrackingExternalIds = TrackingExternalIds()
)

data class ServerItemDetails(
    val meta: Meta,
    val externalIds: TrackingExternalIds,
    val userStates: List<ServerUserState> = emptyList()
)

data class ServerUserState(
    val videoId: String,
    val positionMs: Long,
    val durationMs: Long,
    val played: Boolean,
    val lastPlayedEpochMs: Long?,
    val season: Int? = null,
    val episode: Int? = null,
    val title: String? = null
)

data class ServerResumeEntry(
    val title: ServerTitle,
    val state: ServerUserState
)

data class ServerCandidate(
    val target: ServerPlaybackTarget,
    val title: String,
    val filename: String?,
    val sizeBytes: Long?,
    val bitrateBps: Long? = null,
    val video: String? = null,
    val audio: String? = null,
    val container: String? = null,
    val versionName: String? = null,
    val durationMs: Long? = null,
    /** The default audio track's channel layout, such as "5.1", when the server reports it. */
    val audioChannels: String? = null,
    val media: ServerMediaFacts = ServerMediaFacts(),
    /** Frames per second of the picture as the server's own scan has it; null when it does not say. */
    val frameRate: Float? = null
)

/**
 * What a server knows of a version's streams, for the stream formatter. [labels] are the server's own standard words
 * for the video and audio ("4K DoVi/HDR10 (HEVC Main 10)", "English - Dolby TrueHD + Dolby Atmos - 7.1", "eng"), read
 * the way a release name's tags are, so a renamed file still shows its formats; the titles a server's owner gives the
 * tracks are left out ([withoutTitle]). [resolution] is in lines, 2160 for 4K.
 */
data class ServerMediaFacts(
    val resolution: Int? = null,
    val videoCodec: String? = null,
    val labels: List<String> = emptyList(),
    val bitrateKbps: Long? = null
) {
    companion object {
        private val STANDARD_LINES = listOf(4320, 2160, 1440, 1080, 720, 576, 480)
        private val LINES = Regex("(?<![0-9])([0-9]{3,4})p?(?![0-9])", RegexOption.IGNORE_CASE)
        private val FOUR_K = Regex("(?<![0-9a-z])(?:4k|uhd)(?![0-9a-z])", RegexOption.IGNORE_CASE)

        /** The standard height of a picture, letterboxing aside: 3840×1600 is 2160, 1920×800 is 1080. */
        fun lines(width: Int?, height: Int?): Int? {
            val lines = maxOf(height ?: 0, (width ?: 0) * 9 / 16)
            if (lines <= 0) return null
            return STANDARD_LINES.firstOrNull { lines >= it * 9 / 10 } ?: lines
        }

        /** Lines from a server's resolution label: "4k", "1080", "720p", "sd". */
        fun lines(label: String?): Int? = when {
            label.isNullOrBlank() -> null
            FOUR_K.containsMatchIn(label) -> 2160
            label.equals("sd", ignoreCase = true) -> 480
            else -> LINES.find(label)?.groupValues?.get(1)?.toInt()
        }

        /**
         * A server's description of a stream without the stream's own title. The title is free text its owner sets
         * ("Commentary with Stan Lee", "Extended commentary"), which servers put in front of their standard words:
         * "Commentary with Stan Lee - English - AC3", "Commentary (English AC3 Stereo)". Read as tags, it would name a
         * service or an edition the file does not have. Null when nothing else is left.
         */
        fun withoutTitle(display: String?, title: String?): String? {
            val text = display?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val own = title?.trim()?.takeIf { it.isNotEmpty() } ?: return text
            val wholeWord = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(own)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            return text.replace(wholeWord, " ").replace(SPACES, " ")
                .trim(' ', '-', '(', ')', ',', '·', '•').takeIf { it.isNotEmpty() }
        }

        private val SPACES = Regex("\\s+")

        /** A video codec under the labels release names give: hevc and h265 are HEVC, h264 is AVC. */
        fun codecLabel(codec: String?): String? = when (codec?.trim()?.lowercase()) {
            null, "" -> null
            "hevc", "h265", "x265" -> "HEVC"
            "h264", "avc", "x264" -> "AVC"
            "av1" -> "AV1"
            else -> codec.trim().uppercase()
        }
    }
}

data class ServerPlaybackRequest(
    val target: ServerPlaybackTarget,
    val capabilities: ServerPlayerCapabilities,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null
)

data class ServerPlayerCapabilities(
    val allowDirectPlay: Boolean = true
)

enum class ServerPlayMethod(val wireName: String) {
    DIRECT_PLAY("DirectPlay"),
    DIRECT_STREAM("DirectStream"),
    TRANSCODE("Transcode")
}

class ServerPlaybackSession(
    val target: ServerPlaybackTarget,
    val mediaSourceId: String,
    val url: String,
    val headers: Map<String, String>,
    val subtitles: List<Subtitle>,
    val playSessionId: String?,
    val playMethod: ServerPlayMethod,
    val audioTracks: List<ServerTrack> = emptyList(),
    val burnInSubtitles: List<ServerTrack> = emptyList(),
    val transcodeReasons: List<String> = emptyList(),
    val transcodeOffered: Boolean = false,
    /** Frames per second of the file the server chose, by its own scan; null when it does not say. */
    val frameRate: Float? = null,
    val videoWidth: Int? = null,
    val videoHeight: Int? = null,
    /** The kind of picture in that file; null when the server does not say, unknown when it only knows it is HDR. */
    val dynamicRange: FrameRateUtils.FilmDynamicRange? = null
) {
    override fun toString(): String = "ServerPlaybackSession(item=${target.item.itemId}, method=$playMethod)"
}

/** Why the server closed a playback session by itself. */
enum class ServerSessionEnd {
    PAUSED_TOO_LONG,
    /** The server no longer knows the session: it idled out, or the server restarted. */
    FORGOTTEN,
    BY_ADMIN,
    OTHER;

    /** The viewer pressing play may open a new session; the other ends are the server's decision to stop. */
    val startsOver: Boolean
        get() = this == PAUSED_TOO_LONG || this == FORGOTTEN
}

enum class ServerSegmentKind {
    INTRO,
    RECAP,
    OUTRO,
    PREVIEW
}

data class ServerSegment(
    val kind: ServerSegmentKind,
    val startMs: Long,
    val endMs: Long
)

/** A named chapter the server knows for the file; [name] is null when it has none. */
data class ServerChapter(
    val startMs: Long,
    val name: String?
)

data class ServerTrack(
    val index: Int,
    val label: String,
    val language: String?,
    val selected: Boolean
)

enum class ServerPlaybackEventType {
    START,
    PROGRESS,
    PAUSE,
    RESUME,
    STOP
}

data class ServerPlaybackEvent(
    val type: ServerPlaybackEventType,
    val positionMs: Long,
    val isPaused: Boolean
)

enum class ServerFailure {
    AUTH_REQUIRED,
    FORBIDDEN,
    UNREACHABLE,
    UNSUPPORTED,
    STREAM_LIMIT,
    NOT_FOUND,
    INCOMPLETE,
    CERTIFICATE,
    FAILED
}

enum class ServerSignInIssue {
    WEBSITE,
    PROFILE_NEEDED,
    PROFILE_NOT_FOUND,
    PROFILE_PIN,
    PROFILE_AND_PIN,
    PIN_WRONG,
    TEMPORARY_PASSWORD,
    PASSWORD_SIGN_IN_OFF,
    TOO_MANY_TRIES,
    SILO_NOT_NATIVE,
    PLEX_REMOTE_PASS,
    SERVER_MESSAGE
}

class ServerException(
    val failure: ServerFailure,
    message: String? = null,
    val network: Boolean = false,
    val issue: ServerSignInIssue? = null,
    val detail: String? = null,
    val httpStatus: Int? = null,
    val address: String? = null,
    val code: String? = null,
    /** Silo's word for who ended a playback session, such as "admin". */
    val reason: String? = null
) : Exception(message ?: failure.name)

/** A failure for a log line: its kind, HTTP status, Silo's problem code and whether the network failed. */
internal fun Throwable.forLog(): String = when (this) {
    is ServerException -> listOfNotNull(
        failure.name,
        httpStatus?.let { "http $it" },
        code,
        "network".takeIf { network }
    ).joinToString(" ")
    else -> javaClass.simpleName
}

data class ServerLocation(
    val address: String,
    val serverId: String?
)

fun Throwable.serverFailure(): ServerFailure = (this as? ServerException)?.failure ?: ServerFailure.FAILED

/** A shorter connect limit for server requests that have another address to fall back to. */
class ServerConnectTimeout(val millis: Long) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ServerConnectTimeout>
}

/** A server audio track's channel layout as release names write it ("5.1", "7.1"), or null when the server gives none. */
internal fun serverChannelLayout(layout: String?, channels: Int?): String? {
    val name = layout?.trim()?.lowercase().orEmpty()
    SERVER_CHANNEL_LAYOUT.find(name)?.let { return it.value }
    if (name.startsWith("stereo")) return "2.0"
    if (name == "mono") return "1.0"
    return when (val count = channels ?: 0) {
        0 -> null
        1 -> "1.0"
        2 -> "2.0"
        3 -> "2.1"
        6 -> "5.1"
        7 -> "6.1"
        8 -> "7.1"
        else -> if (count > 0) "$count.0" else null
    }
}

private val SERVER_CHANNEL_LAYOUT = Regex("""^\d+\.\d""")

/** The order the server list is shown in: grouped by server type, then by name. */
fun List<ServerConnection>.sortedByTypeThenName(
    locale: Locale = Locale.getDefault(),
    typeName: (ServerConnection) -> String
): List<ServerConnection> {
    val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
    return sortedWith(
        compareBy<ServerConnection, String>(collator) { typeName(it).trim() }
            .thenBy(collator) { it.shownName.trim() }
            .thenBy { it.id }
    )
}
